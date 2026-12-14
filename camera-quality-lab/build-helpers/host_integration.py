#!/usr/bin/env python3
"""Exercise the actual Java HTTP/app pipeline with test-only Sony data on localhost."""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from fake_android import generate
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "profiler"))
from wire import Camera, LabError, STANDARD, GEOMETRY
from link import probe
from run import run_suite, measure, save_report, source_check


class LocalFixture(Camera):
    """Test only. Caller cannot select a host; the shipping CLI enforces RFC 1918."""
    def __init__(self, port):
        self.address = "127.0.0.1"
        self.PORT = int(port)


def expect(code, fun):
    try:
        fun()
    except LabError as e:
        assert e.args[0] == code, (code, e.args[0])
        return
    raise AssertionError("Expected fixed error " + code)


def fields(line):
    return {k: int(v) for k, v in (pair.split("=") for pair in line.strip().split())}


def run(args):
    with tempfile.TemporaryDirectory(prefix="ilce-host-") as work:
        temp = Path(work)
        doubles = temp / "input"
        generate(doubles)
        sources = list(doubles.rglob("*.java")) + list((ROOT / "camera/src").rglob("*.java"))
        sources.append(ROOT / "build-helpers/HostProbe.java")
        classes = temp / "classes"
        classes.mkdir()
        subprocess.run(["java", "-jar", args.ecj, "-1.8", "-proc:none", "-warn:none",
                        "-d", str(classes), *map(str, sources)], check=True)
        host = subprocess.Popen(["java", "-Djava.awt.headless=true", "-XX:+UseSerialGC", "-Xlog:all=warning:stderr", "-Xmx32m" if args.extended else "-Xmx96m",
                                 "-cp", str(classes), "ilce.qualitylab.HostProbe"], cwd=ROOT,
                                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        try:
            hello = host.stdout.readline().strip().split()
            # Do not echo a credential if the VM prepends a diagnostic.
            for _ in range(10):
                if not hello or len(hello)==2 and all(x.isdigit() for x in hello):
                    break
                print("Unexpected host process preamble; skipped", len(hello), "fields",flush=True)
                hello = host.stdout.readline().strip().split()
            assert len(hello) == 2 and all(x.isdigit() for x in hello), "Fixture startup failed"
            camera = LocalFixture(hello[0])
            camera.pair(hello[1])
            expect("PAIR_EXPIRED_OR_INCORRECT", lambda: camera.pair(hello[1]))
            del hello
            start = camera.info()
            assert start["lab"] == start["ready"] == 1 and start["busy"] == 0
            assert start["mode"] == "balanced"
            expect("WRONG_APP_OR_PAIR", lambda: camera._send("GET", "/not-a-path"))
            expect("HTTP_ERROR", lambda: camera._send("POST", camera._root + "/lab/profile/hd15", b""))
            expect("HTTP_ERROR", lambda: camera._send("POST", camera._root + "/lab/profile/cadence", b"unexpected"))
            print("PASS: real /pair, replay denied, unknown paths and bodies rejected, check-only mode refused", flush=True)
            expect("WRONG_APP_OR_PAIR", lambda: camera._send("POST", camera._root + "/lab/link/65", b""))
            if args.full:
                outcome = {"synthetic": True}
                run_suite(camera, "link", "cadence", 15, outcome, lambda r: None)
                assert outcome["complete"] is True
            else:
                result = probe(camera, 40)
                assert result["advance"] is True
            host.stdin.write("state\n")
            host.stdin.flush()
            assert fields(host.stdout.readline())["grabs"] == 0
            print("PASS: synthetic transport-only test performed zero mock preview reads", flush=True)
            packets = camera.stream("balanced")
            try:
                first, _ = next(packets)
                assert first["shape"] == (1024, 768) and first["seq"] >= 1
                assert camera.info()["busy"] == 1
                expect("STOP_OTHER_VIEWER", lambda: camera._send("POST", camera._root + "/lab/profile/cadence", b""))
                expect("STOP_OTHER_VIEWER", lambda: next(camera.stream("balanced")))
                host.stdin.write("state\n")
                host.stdin.flush()
                current = fields(host.stdout.readline())
                assert current["live"] == current["awake"] == 1
            finally:
                packets.close()
            camera.select("cadence")
            # Exercising the full client/transport with generated data only.
            run = measure(camera, "cadence", 2, warmup=.3, decode=True)
            assert run["status"] == "COMPLETE" and run["decode"]["decoded"] > 5
            assert run["decode"]["invalid"] == run["decode"]["dropped"] == 0
            print("PASS: one-viewer exclusivity, wake guard and isolated full JPEG decode", flush=True)
            camera.select("balanced")
            for mode in ("cadence", "height720", "cadence"):
                shot = source_check(camera, mode)
                expected = "NO_FRAMES" if mode == "height720" else "SOURCE_HEADER_ONLY"
                assert shot["status"] == expected, shot
                assert camera.info()["mode"] == "balanced"
            print("PASS: real source checks with positive / simulated-empty / positive controls and restore", flush=True)
            profiles = sorted(STANDARD | GEOMETRY)
            for mode in profiles:
                camera.select(mode)
                sample = measure(camera, mode, .45, warmup=.08, decode=True)
                assert sample["status"] == "COMPLETE" and sample["decode"]["invalid"] == 0, mode
                assert sample["dimensions"] == {"natural":"1024x680", "smaller":"960x640", "wide":"1024x576"}.get(mode, "1024x768")
                assert sample["avg_padding_removed"] > 0
            camera.select("balanced")
            print("PASS: switched and decoded all %d stream modes on host doubles" % len(profiles), flush=True)
            if args.extended:
                suites = [("source", "cadence", 10), ("ceiling", "cadence", 10),
                          ("network", "cadence", 10), ("adaptive", "cadence", 10),
                          ("tuning", "cadence", 10)]
            elif args.diagnose:
                suites = [("diagnose", "cadence", 15)]
            elif args.full:
                suites = [("quick", "cadence", 15), ("bitrate", "cadence", 15),
                          ("geometry", "cadence", 15), ("confirm", "cadence", 60)]
            else:
                suites = [("quick", "cadence", .45)]
            for suite, profile, duration in suites:
                report = {"synthetic": True}
                dest = (Path(args.output) if args.output else temp) / ("host-" + suite + ".json")
                run_suite(camera, suite, profile, duration, report,
                          lambda obj:save_report(obj, dest), decode=not args.diagnose)
                assert report["complete"] is True and report["restored"] is True
                encoded = dest.read_text()
                assert camera._root not in encoded and camera.address not in encoded
                assert "digest" not in encoded and "arrival\"" not in encoded
                if suite in ("source", "ceiling"):
                    for r in report["runs"]:
                        if r["mode"] in STANDARD:
                            assert r["status"] == "SOURCE_HEADER_ONLY"
                        else:
                            assert r["status"] == "NO_FRAMES"
                elif args.diagnose:
                    assert "DIRECT_CADENCE_STEADY_IN_THIS_WINDOW" in report["readout"]["signals"]
                else:
                    assert all(x["decode"]["decoded"] == x["frames"] and x["decode"]["invalid"] == 0 for x in report["runs"])
                print("PASS: synthetic suite", suite, "no persisted credentials or pixels", flush=True)
            # Pause while streaming exercises cleanup of the active reader.
            ending = camera.stream("balanced")
            next(ending)
            host.stdin.write("end\n")
            host.stdin.flush()
            final = fields(host.stdout.readline())
            ending.close()
            assert final["ok"] == 1 and final["reopens"] >= 2
            assert host.wait(timeout=12) == 0
            print("PASS: Android lifecycle doubles:", json.dumps(final, sort_keys=True), flush=True)
        finally:
            if host.poll() is None:
                try:
                    host.communicate(input="end\n", timeout=10)
                except subprocess.TimeoutExpired:
                    host.kill()
                    host.wait()
            for pipe in (host.stdin, host.stdout):
                if pipe is not None:
                    pipe.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ecj", required=True, help="Local ECJ compiler JAR path")
    parser.add_argument("--diagnose",action="store_true",help="Run the real diagnostic route with the full default timing")
    parser.add_argument("--extended", action="store_true", help="Additional timed source, frontier, networking, adaptive and JPEG controls under a smaller heap")
    parser.add_argument("--full", action="store_true", help="Run full wall-clock quick, bitrate, geometry and ABBA tests on the fake source")
    parser.add_argument("--output", help="Optional directory for aggregate synthetic JSON reports")
    run(parser.parse_args())
