#!/usr/bin/env python3
"""Measure a paired ILCE Quality Lab camera. Windows: double-click START.cmd."""
import argparse
import datetime
import getpass
import json
import os
from pathlib import Path
import sys
from metrics import Window, reason_for_stop, decision, screen
from wire import Camera, LabError, HIGH, STANDARD, GEOMETRY
import link
from readout import readout

SEQUENCES = {
    # Low-risk first; higher payload and unsupported sizes are separate opt-ins.
    "link": list(link.PLAN),
    "diagnose": ["balanced", "cadence", "motion", "detail", "balanced"],
    "quick": ["balanced", "cadence", "motion", "detail", "balanced"],
    "source": ["balanced", "cadence", "motion", "detail", "balanced"],
    "adaptive": ["balanced", "adaptive", "cadence", "tight", "balanced"],
    "tuning": ["cadence", "fw20", "fw25", "d10", "d20", "cadence"],
    "network": ["light", "stable", "fine", "cadence"],
    "bitrate": ["cadence", "boost", "high", "cadence"],
    "geometry": ["cadence", "natural", "smaller", "wide", "cadence"],
    "ceiling": ["cadence", "height720", "cadence", "wide648", "cadence",
                "width1280", "cadence", "hd15", "cadence"],
}
SIZES = {"height720": (1088, 720), "wide648": (1152, 648),
         "width1280": (1280, 576), "hd15": (1280, 720)}
CAPS = ("stream_class", "writer_event", "codec_class", "update_method", "recorder_buffer")
VERSION = "0.10-lab.1"


def measure(camera, mode, seconds, warmup=3, decode=False, chart=False):
    """Report partial failures honestly. Do not retain a frame beyond current processing."""
    target = Window(mode)
    worker = None
    if decode or chart:
        try:
            from optics import Decoder
            worker = Decoder(chart)
        except ImportError:
            raise LabError("PILLOW_REQUIRED_FOR_OPTIONAL_DECODE") from None
    reason, first = "stream_ended", None
    packets = camera.stream(mode)
    try:
        for info, payload in packets:
            if first is None:
                first = info["arrival"]
            if info["arrival"] - first < warmup * 1000:
                continue
            target.add(info)
            if worker:
                worker.submit(info, payload)
            stop = reason_for_stop(mode, target)
            if stop:
                reason = stop
                break
            if (info["arrival"] - target.first["arrival"]) >= seconds * 1000:
                reason = "window_complete"
                break
    except LabError as exc:
        reason = exc.args[0]
    finally:
        packets.close()
    if mode in HIGH and reason != "window_complete":
        try:
            if camera.info().get("pressure_stop") == 1:
                reason = "CAMERA_HIGH_PROFILE_CUTOFF"
        except LabError:
            pass
    result = target.report(reason, seconds)
    result["warmup_s"] = warmup
    if worker:
        result["decode"] = worker.finish()
    return result


def source_check(camera, mode):
    result = camera.source(mode)
    f = result.get("frames", 0)
    width, height = result.get("width", 0), result.get("height", 0)
    span = result.get("last_ms", 0) - result.get("first_ms", 0)
    result["camera_published_fps"] = round(1000 * (f - 1) / span, 3) if f >= 2 and span > 0 else None
    if result.get("restore") != 1:
        result["status"] = "RESTORE_FAILED"
    elif result.get("unsupported") == 1:
        result["status"] = "UNSUPPORTED"
    elif result.get("interrupted") or result.get("duration_ms", 0) < 3900:
        result["status"] = "INTERRUPTED"
    elif f == 0:
        result["status"] = "NO_FRAMES"
    elif (width, height) != SIZES.get(mode, (1024, 768)):
        result["status"] = "SIZE_CHANGED"
    elif f < 10 or span < 2500 or result.get("bad", 0) > 0:
        result["status"] = "UNSTABLE_SOURCE"
    else:
        # Header and EOI only, not a decoded stream and not evidence of LAN FPS.
        result["status"] = "SOURCE_HEADER_ONLY"
    return result


def outline(run):
    if "jpeg_fps" in run:
        return ("%8s: %s  %s  %.1f camera / %.1f received / %.1f changed fps  "
                "p95 %.0f ms  %.2f Mbps  skips %.1f%%" %
                (run["mode"], run["status"], run["dimensions"], run["camera_published_fps"],
                 run["jpeg_fps"], run["changed_jpeg_fps"], run["arrival_gap_ms"]["p95"],
                 run["payload_mbps"], 100 * run["skipped_share"]))
    return "%8s: %s  %s x %s  fps %s  %s" % (
        run["mode"], run["status"], run.get("width", "-"), run.get("height", "-"),
        run.get("camera_published_fps", "-"), run.get("termination", ""))


def planned_modes(suite, mode):
    if suite == "confirm":
        if mode not in STANDARD or mode == "balanced":
            raise LabError("CHOOSE_NON_BASELINE_1024_PROFILE")
        return ["balanced", mode, mode, "balanced"]
    if suite == "select-native":
        if mode not in GEOMETRY:
            raise LabError("CHOOSE_NATURAL_SMALLER_OR_WIDE")
        return [mode]
    if suite in ("single", "select"):
        if mode not in STANDARD | (GEOMETRY if suite == "single" else set()):
            raise LabError("UNSUPPORTED_PROFILE")
        return [mode]
    return SEQUENCES[suite]


def run_suite(camera, suite, mode, seconds, report, save, decode=False, chart=False):
    plan = planned_modes(suite, mode)
    status = camera.info()
    if status.get("ready") != 1 or status.get("busy") != 0:
        raise LabError("CAMERA_NOT_READY_OR_ALREADY_BUSY")
    initial = status["mode"]
    if initial not in STANDARD | GEOMETRY:
        raise LabError("CLOSE_AND_REOPEN_LAB")
    report.update(version=VERSION, suite=suite, plan=plan,
                  preflight={key: status.get(key) for key in CAPS},
                  initial_mode=initial, runs=[], restored=None, complete=False)
    save(report)
    if suite in ("select", "select-native"):
        camera.select(mode)
        report.update(selected=mode, complete=True, verdict={"result": "SELECTED_UNTIL_CAMERA_APP_RESTART"})
        save(report)
        print("Selected " + mode + ". No measurement made. Restart the camera app to reset.")
        return
    try:
        if suite == "diagnose":
            print("Source only: cadence, 4 s.", flush=True)
            report["source_before"] = source_check(camera, "cadence")
            report["link_controls"] = []
            save(report)
            if report["source_before"]["status"] != "SOURCE_HEADER_ONLY":
                raise LabError("FIRST_SOURCE_CONTROL_FAILED")
            for budget in (40, 48):
                print("Synthetic TCP only: %d KiB x 20/s, 5 s." % budget, flush=True)
                probe = link.probe(camera, budget)
                report["link_controls"].append(probe)
                save(report)
                if (probe["status"] != "COMPLETE" or
                        probe.get("payload_mbps", 0) < .80 * probe["expected_mbps"]):
                    raise LabError("LINK_TOO_SLOW_OR_INCOMPLETE")
                if not probe["advance"]:
                    break
        if suite == "link":
            link.run_links(camera, report, save)
        for idx, name in enumerate(plan if suite != "link" else []):
            source_only = suite in ("source", "ceiling")
            print("[%d/%d] %s: %s" % (idx + 1, len(plan), name,
                  "camera only, 4 s" if source_only else f"3 s warm-up + {seconds} s"), flush=True)
            if source_only:
                run = source_check(camera, name)
            else:
                camera.select(name)
                run = measure(camera, name, seconds, decode=decode, chart=chart)
            report["runs"].append(run)
            print(outline(run), flush=True)
            save(report)
            if source_only:
                # Any unknown-size result must be bracketed by positive controls.
                if (run["status"] in ("INTERRUPTED", "RESTORE_FAILED")
                        or (name not in SIZES and run["status"] != "SOURCE_HEADER_ONLY")):
                    report["stopped"] = "UNRELIABLE_POSITIVE_CONTROL_OR_RESTORE"
                    break
            elif run["status"] != "COMPLETE":
                report["stopped"] = run["termination"]
                break
            elif suite == "bitrate" and not screen(run):
                report["stopped"] = "HIGHER_BUDGET_NOT_JUSTIFIED"
                break
            elif name in HIGH and not screen(run):
                report["stopped"] = "HIGH_BUDGET_UNSTABLE"
                break
            elif suite == "confirm" and mode in HIGH and name == "balanced" and not screen(run):
                report["stopped"] = "CONTROL_TOO_UNSTABLE_FOR_HIGH_BUDGET"
                break
        if suite == "diagnose" and "stopped" not in report:
            print("Source control after streaming: cadence, 4 s.", flush=True)
            report["source_after"] = source_check(camera, "cadence")
            if report["source_after"]["status"] != "SOURCE_HEADER_ONLY":
                report["stopped"] = "FINAL_SOURCE_CONTROL_FAILED"
    except KeyboardInterrupt:
        report["stopped"] = "OPERATOR_STOP"
    except LabError as exc:
        report["stopped"] = exc.args[0]
    finally:
        try:
            camera.select(initial)
            report["restored"] = camera.info().get("mode") == initial
        except (KeyboardInterrupt, LabError):
            report["restored"] = False
        report["complete"] = (report["restored"] and "stopped" not in report and
                              len(report["runs"]) == len(plan))
        if suite == "link":
            report["verdict"] = {"result": "PACED_LINK_ONLY_NOT_CODEC_THROUGHPUT"}
        elif suite in ("source", "ceiling"):
            report["verdict"] = {"result": "SOURCE_ONLY_NO_LAN_OR_DECODE_PROOF"}
        elif not report["complete"]:
            report["verdict"] = {"result": "INCOMPLETE_NO_PROMOTION"}
        else:
            report["verdict"] = decision(suite, report["runs"])
        if suite == "diagnose":
            report["readout"] = readout(report)
            for message in report["readout"]["next"]:
                print("  " + message)
        save(report)
    if not report["restored"]:
        print("Could not verify the previous profile. Exit Quality Lab with DEL and reopen.")
    print("Verdict:", report["verdict"]["result"])


def save_report(report, path):
    # Avoid partially written JSON during Ctrl+C. No bytes, IP, header text, URL, PIN or token.
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".partial")
    tmp.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ip", help="Private IPv4 literal only; otherwise prompted")
    parser.add_argument("--suite", choices=sorted(SEQUENCES) + ["single", "confirm", "select", "select-native"], default="quick")
    parser.add_argument("--profile", choices=sorted(STANDARD | GEOMETRY), default="cadence",
                        help="Mode for --suite confirm, single or select")
    parser.add_argument("--seconds", type=int, help="Per measured window. Defaults: quick=15; confirm=60.")
    parser.add_argument("--decode", action="store_true", help="Decode every frame in memory (optional Pillow).")
    parser.add_argument("--chart", action="store_true", help="Use target.html; sample relative geometry and edge sharpness. Needs Pillow.")
    args = parser.parse_args()
    seconds = args.seconds if args.seconds is not None else (60 if args.suite == "confirm" else 15)
    if args.suite in ("source", "ceiling", "select", "select-native", "link") and args.seconds is not None:
        parser.error("Source and transport probes have fixed duration; select does not stream.")
    if not (60 if args.suite == "confirm" else 10) <= seconds <= 180:
        parser.error("Use 10-180 seconds, or 60-180 seconds for a confirmation window.")
    if args.suite == "bitrate" and seconds > 30:
        parser.error("High-payload screening is limited to 30 seconds per profile.")
    plan = planned_modes(args.suite, args.profile)
    print("ILCE Quality Lab " + VERSION + " | close the Windows viewer, use a trusted LAN.")
    print("Keep the battery charged. Monitor temperature; press Ctrl+C at a heat warning.")
    if args.chart or args.decode:
        try:
            from PIL import Image  # noqa: F401
        except ImportError:
            raise LabError("PILLOW_REQUIRED_FOR_OPTIONAL_DECODE") from None
    if args.suite == "select-native":
        print("Experimental receiver only: the 0.9 Windows app expects 1024x768.")
    if args.suite == "diagnose":
        print("Includes two short local TCP controls. No video saved.")
    if args.suite == "link":
        print("Synthetic TCP only, about 25 MiB sent from the camera locally if all tiers pass.")
    if set(plan) & HIGH:
        print("Experimental higher bitrate. Stop on repeated stalls or heat. No automatic fallback.")
    if args.suite == "ceiling":
        print("Opt-in source-only sizes. Restart Quality Lab if the firmware rejects a mode.")
    camera = Camera(args.ip or input("Camera IP (no port): ").strip())
    if not sys.stdin.isatty():
        raise LabError("USE_INTERACTIVE_TERMINAL")
    camera.pair(getpass.getpass("Press Center on Quality Lab; six-digit code (hidden): ").strip())
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%d-%H%M%S-%f")
    output = Path(__file__).resolve().parent / "results" / ("lab-" + stamp + "-" + args.suite + ".json")
    report = {}
    run_suite(camera, args.suite, args.profile, seconds, report,
              lambda obj: save_report(obj, output), args.decode, args.chart)
    print("Local summary only: results/" + output.name)
    return 0 if report.get("complete") else 1


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except LabError as exc:
        print("Stopped:", exc.args[0], file=sys.stderr)
        raise SystemExit(2)
    except (OSError, EOFError, KeyboardInterrupt):
        print("Stopped. Check the camera, writable folder and LAN.", file=sys.stderr)
        raise SystemExit(2)
