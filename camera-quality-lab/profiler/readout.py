"""Conservative one-run hints. Cannot verify a physical image or a Windows webcam."""
from metrics import screen


def readout(report):
    pre = report.get("source_before", {})
    post = report.get("source_after", {})
    controls = report.get("link_controls", [])
    runs = report.get("runs", [])
    cadence = next((r for r in runs if r["mode"] == "cadence"), {})
    findings = []
    hints = []
    if pre.get("status") != "SOURCE_HEADER_ONLY":
        findings.append("SOURCE_CONTROL_FAILED")
        hints.append("Exit and reopen Quality Lab; check camera preview before benchmarking the network.")
    if any(not entry.get("advance") for entry in controls):
        findings.append("PACED_TCP_UNSTABLE")
        hints.append("Repeat near the router and try the lighter network profiles before requesting more bytes.")
    if post and post.get("status") != "SOURCE_HEADER_ONLY":
        findings.append("FINAL_SOURCE_CONTROL_FAILED")
    if not report.get("complete") or not cadence or not post:
        findings.append("INCOMPLETE_NO_PROMOTION")
        return {"signals":findings, "next":hints or ["Restore the original profile and repeat the interrupted check."]}
    a, b = pre["camera_published_fps"], post["camera_published_fps"]
    if min(a, b) < 17.0:
        findings.append("CAMERA_ONLY_BELOW_85_PERCENT_OF_20")
        hints.append("Try a brighter scene and the native timing controls. More network bandwidth alone is unlikely to solve this.")
    if max(a, b) > min(a, b) * 1.15:
        findings.append("SOURCE_CONTROL_DRIFT")
        hints.append("Let the body cool and repeat with the same light and motion. Do not rank this run.")
    target = cadence["nominal_fps"]
    if (cadence["camera_published_fps"] < .85 * min(a, b) and min(a, b) >= .9 * target):
        findings.append("CONCURRENT_CAPTURE_SLOWDOWN")
        hints.append("The camera publishes more slowly when sending. Compare 'light' against 'cadence' before raising the budget.")
    pressure = (cadence["skipped_share"] > .05 or
                cadence["previous_socket_write_ms"]["p95"] > 70 or
                cadence["relative_queue_spread_ms"] > 100)
    if pressure:
        findings.append("SENDER_OR_TCP_PRESSURE")
        hints.append("Try the adaptive/queue suite. Socket writes are not network acknowledgements.")
    if cadence["rejected_source_delta"]:
        findings.append("SOURCE_READ_OR_JPEG_REJECTED")
        hints.append("Inspect the camera-side read and JPEG boundary counters; a queue adjustment will not repair an invalid source frame.")
    if cadence["repeat_ratio"] > .05:
        findings.append("IDENTICAL_PAYLOADS")
        hints.append("Repeat with slow hand movement; a changing JPEG is not proof of distinct optical content.")
    if (len(runs) == 5 and runs[0]["mode"] == runs[-1]["mode"] == "balanced"
            and max(runs[0]["changed_jpeg_fps"],runs[-1]["changed_jpeg_fps"]) >
            min(runs[0]["changed_jpeg_fps"],runs[-1]["changed_jpeg_fps"]) * 1.10):
        findings.append("BALANCED_CONTROL_DRIFT")
        hints.append("The two matching controls differ by over 10%. Repeat under stable conditions.")
    if (screen(cadence) and cadence["changed_jpeg_fps"] >= 19 and
            cadence["arrival_gap_ms"]["p95"] <= 90 and not pressure):
        findings.append("DIRECT_CADENCE_STEADY_IN_THIS_WINDOW")
        hints.append("If only a call flickers, check the desktop-to-virtual-camera stage separately.")
    if not findings:
        findings.append("NO_SINGLE_BOTTLENECK_IDENTIFIED")
    if not hints:
        hints.append("Compare the same scene twice with the ABBA confirmation before choosing a profile.")
    return {"signals":findings, "next":hints, "camera_only_fps_before_after":[a,b],
            "cadence_source_fps":cadence["camera_published_fps"],
            "cadence_changed_jpeg_fps":cadence["changed_jpeg_fps"],
            "cadence_arrival_p95_ms":cadence["arrival_gap_ms"]["p95"],
            "isolated_link_tested_mbps":[r["expected_mbps"] for r in controls if r["advance"]]}
