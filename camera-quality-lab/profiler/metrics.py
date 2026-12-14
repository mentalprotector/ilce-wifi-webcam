"""Aggregate-only measurement and deliberately conservative comparison rules."""
import collections
import math
import statistics
from wire import GEOMETRY, PROFILES, HIGH, LabError


def percentile(values, q):
    if not values:
        return None
    data = sorted(values)
    return round(data[max(0, math.ceil(len(data) * q) - 1)], 3)


def distribution(values):
    return {name: percentile(values, q) for name, q in
            (("p05", .05), ("p50", .50), ("p95", .95), ("p99", .99), ("max", 1))}


def average(values):
    return round(statistics.fmean(values), 3) if values else None


class Window:
    """Hold only timings and small numeric fields. The only digest retained is the previous one."""
    def __init__(self, mode):
        self.mode = mode
        self.n = 0
        self.first = self.last = self.last_changed = None
        self.deltas = collections.defaultdict(list)
        self.changed = 0

    def add(self, frame):
        if self.last is not None:
            wall = frame["arrival"] - self.last["arrival"]
            camera = frame["camera"] - self.last["camera"]
            seq_delta = frame["seq"] - self.last["seq"]
            if (wall < 0 or camera < 0 or seq_delta <= 0 or frame["empty"] < self.last["empty"]
                    or frame["bad"] < self.last["bad"]):
                raise LabError("NON_MONOTONIC_CAPTURE")
            if frame["shape"] != self.first["shape"] or frame["sampling"] != self.first["sampling"]:
                raise LabError("FORMAT_CHANGED")
            self.deltas["arrival"].append(wall)
            self.deltas["capture_delivery_pair"].append(camera)
            # If seq_delta > 1, missing capture times are not interpolated into p95.
            if seq_delta == 1:
                self.deltas["camera_consecutive"].append(camera)
            self.deltas["abs_jitter"].append(abs(wall - camera))
            self.deltas["bytes"].append(frame["size"])
            self.deltas["write"].append(frame["write"])
            self.deltas["clock_offset"].append((frame["arrival"] - self.first["arrival"]) -
                                               (frame["camera"] - self.first["camera"]))
            if frame["digest"] != self.last["digest"]:
                self.changed += 1
                self.deltas["changed_gap"].append(frame["arrival"] - self.last_changed)
                self.last_changed = frame["arrival"]
        else:
            self.first = {k: v for k, v in frame.items() if k != "digest"}
            self.last_changed = frame["arrival"]
        self.n += 1
        self.last = frame
        for key in ("grab", "age", "fps", "pad", "size"):
            self.deltas[key].append(frame[key])
        if frame["dqt"] is not None:
            self.deltas["dqt"].append(frame["dqt"])

    def report(self, reason, requested_s):
        result = {"mode": self.mode, "termination": reason, "frames": self.n,
                  "requested_s": requested_s}
        if self.n < 2:
            result["status"] = "INSUFFICIENT"
            return result
        data = self.deltas
        wall = (self.last["arrival"] - self.first["arrival"]) / 1000
        cam = (self.last["camera"] - self.first["camera"]) / 1000
        acquired = self.last["seq"] - self.first["seq"]
        dropped = acquired - (self.n - 1)
        if wall <= 0 or cam <= 0 or acquired <= 0:
            result["status"] = "INVALID_TIME"
            return result
        w, h = self.first["shape"]
        result.update(
            status="COMPLETE" if reason == "window_complete" and wall + 1e-6 >= requested_s else "PARTIAL",
            seconds=round(wall, 3), dimensions=f"{w}x{h}", sampling=self.first["sampling"],
            passes_windows_size_check=(w, h) == (1024, 768),
            target_fps_range=[min(data["fps"]), max(data["fps"])],
            nominal_fps=PROFILES[self.mode][0], nominal_kib=PROFILES[self.mode][1],
            jpeg_fps=round((self.n - 1) / wall, 3),
            changed_jpeg_fps=round(self.changed / wall, 3),
            camera_published_fps=round(acquired / cam, 3),
            payload_mbps=round(8 * sum(data["bytes"]) / wall / 1e6, 3),
            repeat_ratio=round(1 - self.changed / (self.n - 1), 5),
            skipped_published_frames=dropped, skipped_share=round(dropped / acquired, 5),
            rejected_source_delta=self.last["bad"] - self.first["bad"],
            empty_polls_delta=self.last["empty"] - self.first["empty"],
            arrival_gap_ms=distribution(data["arrival"]),
            changed_gap_ms=distribution(data["changed_gap"]),
            gaps_over_150ms=sum(x > 150 for x in data["arrival"]),
            gaps_over_500ms=sum(x > 500 for x in data["arrival"]),
            camera_consecutive_pairs=len(data["camera_consecutive"]),
            camera_consecutive_gap_ms=distribution(data["camera_consecutive"]),
            # Different clocks: these are differences, not absolute one-way latency.
            differential_jitter_ms=distribution(data["abs_jitter"]),
            relative_queue_spread_ms=round(percentile(data["clock_offset"], .95) -
                                           percentile(data["clock_offset"], .05), 3),
            camera_read_ms=distribution(data["grab"]),
            wait_before_write_ms=distribution(data["age"]),
            previous_socket_write_ms=distribution(data["write"]),
            socket_buffer_bytes=self.first["sndbuf"],
            jpeg_bytes=distribution(data["size"]), avg_jpeg_bytes=average(data["size"]),
            avg_padding_removed=average(data["pad"]),
            first_component_quantization_mean=distribution(data["dqt"]),
            quantized_samples=len(data["dqt"]),
        )
        return result


def screen(run):
    """Catch the common failure modes before testing a higher bandwidth ceiling."""
    if run.get("status") != "COMPLETE":
        return False
    return (run["passes_windows_size_check"] and run["jpeg_fps"] >= 15
            and run["gaps_over_500ms"] == 0 and run["arrival_gap_ms"]["p95"] <= 120
            and run["skipped_share"] <= .12 and run["rejected_source_delta"] == 0)


def candidate_flags(run):
    reasons = []
    if not screen(run):
        reasons.append("TRANSPORT_GATE")
    if run.get("changed_jpeg_fps", 0) < 14.5 or run.get("repeat_ratio", 1) > .05:
        reasons.append("TOO_FEW_CHANGED_FRAMES")
    if run.get("arrival_gap_ms", {}).get("p99", 9999) > 200:
        reasons.append("TAIL_STALL")
    if run.get("seconds", 0) < 60:
        reasons.append("SHORT_WINDOW")
    if run.get("decode", {}).get("invalid", 0):
        reasons.append("DECODE_ERROR")
    if not run.get("decode", {}).get("worker_finished", True):
        reasons.append("DECODE_UNFINISHED")
    if run.get("decode", {}).get("dropped", 0):
        reasons.append("DECODER_OVERLOAD")
    return reasons


def classify_pair(base, trial):
    """Assess one A/B comparison. Gains are conditional; DQT is not an optical test."""
    a, b = base["changed_jpeg_fps"], trial["changed_jpeg_fps"]
    p, q = base["arrival_gap_ms"]["p95"], trial["arrival_gap_ms"]["p95"]
    aq = base["first_component_quantization_mean"]["p50"]
    bq = trial["first_component_quantization_mean"]["p50"]
    comparable = (a > 0 and p > 0 and aq and bq and base["sampling"] == trial["sampling"]
                  and base["quantized_samples"] == base["frames"] and trial["quantized_samples"] == trial["frames"])
    if not comparable:
        return set()
    gains = set()
    if b >= 1.10 * a and q <= 1.05 * p and bq <= 1.10 * aq:
        gains.add("MORE_CHANGED_JPEGS")
    if q <= .80 * p and b >= .95 * a and bq <= 1.10 * aq:
        gains.add("SMOOTHER_DELIVERY")
    if bq <= .85 * aq and b >= .92 * a and q <= 1.10 * p:
        gains.add("FINER_QUANTIZATION")
    return gains


def decision(suite, runs):
    """No quick-run winner, no promotion under an unstable baseline or bad second pass."""
    if suite != "confirm":
        return {"result": "SCREEN_ONLY", "eligible_for_confirmation":
                sorted({r["mode"] for r in runs if r["mode"] not in GEOMETRY and
                        r["mode"] != "balanced" and screen(r)})}
    if (len(runs) != 4 or runs[0]["mode"] != "balanced" or runs[-1]["mode"] != "balanced"
            or runs[1]["mode"] != runs[2]["mode"] or runs[1]["mode"] == "balanced"):
        return {"result": "INCOMPLETE_ABBA"}
    a1, b1, b2, a2 = runs
    if any(a.get("status") != "COMPLETE" or a.get("seconds", 0) < 60 or
           not a.get("passes_windows_size_check") or a.get("changed_jpeg_fps", 0) <= 0 or
           a.get("repeat_ratio", 1) > .05 or a.get("decode", {}).get("invalid", 0)
           or a.get("decode", {}).get("dropped", 0) or not a.get("decode", {}).get("worker_finished", True) for a in (a1, a2)):
        return {"result": "BASELINE_INCOMPLETE_OR_REPEATING"}
    if (max(a1["changed_jpeg_fps"], a2["changed_jpeg_fps"]) >
            1.10 * min(a1["changed_jpeg_fps"], a2["changed_jpeg_fps"]) or
            max(a1["arrival_gap_ms"]["p95"], a2["arrival_gap_ms"]["p95"]) >
            1.30 * min(a1["arrival_gap_ms"]["p95"], a2["arrival_gap_ms"]["p95"])):
        return {"result": "BASELINE_DRIFT_REPEAT"}
    reasons = sorted(set(candidate_flags(b1) + candidate_flags(b2)))
    if reasons:
        return {"result": "TRIAL_GATE_FAILED", "reasons": reasons}
    gains = sorted(classify_pair(a1, b1) & classify_pair(a2, b2))
    if not gains:
        return {"result": "NO_REPEATABLE_GAIN"}
    return {"result": "CANDIDATE_ONLY", "mode": b1["mode"], "repeatable_signal": gains,
            "still_required": ["visual_detail", "motion_and_aspect", "call_path", "thermal_soak"]}


def reason_for_stop(mode, rows):
    """Bound the opt-in boost/high screening before the transfer gets unusable."""
    if mode not in HIGH or rows.n < 2:
        return None
    gaps = rows.deltas["arrival"]
    if gaps[-1] > 750:
        return "HIGH_PROFILE_STALL"
    if rows.n >= 30:
        source = rows.last["seq"] - rows.first["seq"]
        if source and 1 - (rows.n - 1) / source > .20:
            return "HIGH_PROFILE_SKIPS"
        if sum(x > 150 for x in gaps[-30:]) >= 5:
            return "HIGH_PROFILE_JITTER"
    return None
