#!/usr/bin/env python3
"""Dependency-free malformed stream, statistics and promotion-gate tests."""
import io
import json
import math
from pathlib import Path
import re
import sys
import unittest
from unittest.mock import patch
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "profiler"))
from wire import *
from metrics import *
from run import planned_modes, measure, run_suite, source_check


def segment(tag, body):
    return bytes([255, tag]) + (len(body) + 2).to_bytes(2, "big") + body


def jpeg(q=7):
    return (b"\xff\xd8" + segment(225, b"APP includes \xff\xd9 internally") +
            segment(219, bytes([0] + [q] * 64 + [17] + [0, 9] * 64)) +
            segment(192, bytes([8, 3, 0, 4, 0, 3, 1, 34, 0, 2, 17, 1, 3, 17, 1])) +
            segment(218, bytes([1, 1, 0, 0, 63, 0])) + b"\x44\x55\xff\xd9")


def multipart(frame, extra=b""):
    fields = {
        "Seq": 10, "Capture-Ms": 540, "Grab-Ms": 7, "Age-Ms": 2, "Prev-Write-Ms": 9,
        "Empty": 2, "Bad": 0, "Mode": "cadence", "Target-Fps": 20, "Pad": 127, "Sndbuf": 16384,
    }
    prefix = b"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: " + str(len(frame)).encode() + b"\r\n"
    for name,value in fields.items():
        prefix += ("X-ILCE-%s: %s\r\n" % (name, value)).encode()
    return prefix + extra + b"\r\n" + frame + b"\r\n--frame--\r\n"


def row(i, gap=50, seq=None, changed=True, q=12):
    return dict(seq=seq or i+1, camera=i*gap, arrival=500000+i*gap, size=40000,
                digest=i if changed else 0, empty=0, bad=0, grab=10, age=2, write=30,
                pad=117, shape=(1024,768), sampling="2x2,1x1,1x1", fps=20, dqt=q, sndbuf=8192)


def complete(mode="cadence", gap=50, q=12, changed=True):
    w = Window(mode)
    for i in range(math.ceil(60000/gap)+1):
        w.add(row(i, gap, changed=changed, q=q))
    return w.report("window_complete", 60)


class FakeCamera:
    def __init__(self):
        self.mode = "balanced"
        self.bad = False
        self.requested = []
    def info(self):
        return {"ready":1, "busy":0, "mode":self.mode}
    def select(self, mode):
        self.mode = mode
        self.requested.append(mode)
    def stream(self, mode):
        for i in range(2100):
            if self.bad and i == 150:
                raise LabError("TRANSPORT_INTERRUPTED")
            yield row(i), b"dummy"


class ProbeTests(unittest.TestCase):
    def test_strict_lan(self):
        for addr in ["localhost", "127.0.0.1", "169.254.1.1", "172.32.0.1", "8.8.8.8",
                     "192.168.01.4", "https://10.1.1.1", "192.168.0.2:8080", "::1", "10.1.2.3/4"]:
            with self.assertRaises(LabError):
                Camera(addr)
        for addr in ["172.16.0.1", "172.31.255.254", "192.168.0.1", "10.1.2.3"]:
            self.assertEqual(lan_address(addr), addr)

    def test_metadata(self):
        self.assertEqual(metadata(b"lab=1 mode=cadence ready=1 busy=0 codec_class=-1")["mode"],"cadence")
        for payload in [b"lab=2 mode=balanced",b"lab=1 mode=x",b"lab=1 mode=cadence mode=cadence",
                        b"lab=1 mode=cadence ip=x", b"lab=1 mode=balanced bad=hello", b"lab=1 \xff"]:
            with self.assertRaises(LabError):
                metadata(payload)

    def test_pairs_not_logged(self):
        cam = Camera("10.0.0.1")
        with patch.object(cam, "_send", return_value=b"/"+b"1"*32+b"/mjpeg"):
            cam.pair("000001")
            self.assertEqual(len(cam._root), 33)
        for path in [b"http://outside",b"/"+b"1"*32+b"/mjpeg\n",b"/elsewhere"]:
            with patch.object(cam,"_send",return_value=path),self.assertRaises(LabError):
                cam.pair("000001")
        with self.assertRaises(LabError):
            cam.pair("12345\n")

    def test_markers(self):
        self.assertEqual(jpeg_header(jpeg()), ((1024,768),7,"2x2,1x1,1x1"))
        for payload in [b"", jpeg()[:-1], jpeg()+b"\0", jpeg(0), jpeg().replace(b"\xff\xc0",b"\xff\xc4"),
                        jpeg().replace(b"\xff\xdb",b"\xff\xdb\xff\xff"), jpeg()[:30]+b"\xff\xd9"]:
            with self.assertRaises(LabError):
                jpeg_header(payload)

    def test_wire_valid(self):
        body = multipart(jpeg())
        frames = list(frame_parts(io.BytesIO(body), b"frame", "cadence"))
        self.assertEqual(len(frames),1)
        self.assertEqual(frames[0][0]["seq"],10)
        self.assertEqual(frames[0][0]["pad"],127)
        self.assertEqual(frames[0][1],jpeg())

    def test_wire_fail_closed(self):
        body = multipart(jpeg())
        for data in [body[1:],body.replace(b"image/jpeg",b"text/html"),
                     body.replace(b"Seq: 10", b"Seq: -1"),body.replace(b"cadence",b"balanced"),
                     body.replace(b"Pad: 127",b"Pad: 511"),body.replace(b"Target-Fps: 20",b"Target-Fps: 0"),
                     body[:body.index(b"\xff\xd8")+8],multipart(jpeg(),b"X-ILCE-Seq: 2\r\n"),
                     multipart(jpeg(),b"Content-Length: 9\r\n"),multipart(jpeg(),b"X-T: "+b"a"*1025+b"\r\n"),
                     multipart(jpeg(),b"X-a: a\r\nX-b: b\r\nX-c: c\r\n")]:
            with self.assertRaises(LabError):
                list(frame_parts(io.BytesIO(data),b"frame","cadence"))

    def test_pacing_intervals(self):
        result = complete()
        self.assertEqual(result["camera_published_fps"],20)
        self.assertEqual(result["jpeg_fps"],20)
        self.assertEqual(result["payload_mbps"],6.4)
        self.assertEqual(result["frames"],1201)
        self.assertEqual(result["changed_jpeg_fps"],20)
        self.assertEqual(result["relative_queue_spread_ms"],0)
        self.assertEqual(result["differential_jitter_ms"]["p99"],0)
        self.assertEqual(result["camera_consecutive_pairs"],1200)
        self.assertNotIn("digest", json.dumps(result))

    def test_drop_sequence_not_timing(self):
        w=Window("cadence")
        for i in [0,1,2,6,7]:
            e=row(i)
            if i==6:
                e["arrival"] += 12
            w.add(e)
        result = w.report("window_complete",.3)
        self.assertEqual(result["skipped_published_frames"],3)
        self.assertEqual(result["camera_consecutive_pairs"],3)
        self.assertEqual(result["differential_jitter_ms"]["max"],12)
        self.assertEqual(result["camera_published_fps"],20)
        self.assertLess(result["jpeg_fps"],12)
        self.assertEqual(result["camera_consecutive_gap_ms"]["max"],50)

    def test_nonmonotonic(self):
        w = Window("balanced")
        w.add(row(0))
        with self.assertRaises(LabError):
            w.add(row(0))
        bad = row(1)
        bad["shape"]=(1280,720)
        with self.assertRaises(LabError):
            w.add(bad)

    def test_promotion(self):
        a,b = complete("balanced",60),complete("cadence",50)
        self.assertEqual(decision("quick",[a,b])["result"],"SCREEN_ONLY")
        self.assertEqual(decision("confirm",[a,b])["result"],"INCOMPLETE_ABBA")
        self.assertEqual(decision("confirm",[a,b,b,a])["result"],"CANDIDATE_ONLY")
        self.assertEqual(decision("confirm",[a,b,complete("cadence",60),a])["result"],"NO_REPEATABLE_GAIN")
        self.assertEqual(decision("confirm",[a,b,b,complete("balanced",75)])["result"],"BASELINE_DRIFT_REPEAT")
        self.assertEqual(decision("confirm",[a,b,{**b,"seconds":10},a])["result"],"TRIAL_GATE_FAILED")
        self.assertEqual(decision("confirm",[a,b,{**b,"decode":{"invalid":1}},a])["result"],"TRIAL_GATE_FAILED")
        weak = complete("cadence", 50, q=24)
        self.assertEqual(decision("confirm",[a,weak,weak,a])["result"],"NO_REPEATABLE_GAIN")
        fine = complete("cadence",60,q=8)
        self.assertEqual(decision("confirm",[a,fine,fine,a])["repeatable_signal"],["FINER_QUANTIZATION"])
        frozen = complete("cadence",50,changed=False)
        self.assertEqual(frozen["changed_jpeg_fps"],0)
        self.assertEqual(decision("confirm",[a,b,frozen,a])["result"],"TRIAL_GATE_FAILED")

    def test_thermal_and_bandwidth_gates(self):
        w=Window("high")
        w.add(row(0));w.add(row(1,gap=800))
        self.assertEqual(reason_for_stop("high",w),"HIGH_PROFILE_STALL")
        self.assertIsNone(reason_for_stop("balanced",w))
        w=Window("boost")
        for i in range(30):
            w.add(row(i,seq=2*i+1))
        self.assertEqual(reason_for_stop("boost",w),"HIGH_PROFILE_SKIPS")

    def test_partial(self):
        cam = FakeCamera()
        cam.bad = True
        report = {}
        run_suite(cam, "bitrate", "cadence", 15,report,lambda r:None)
        self.assertFalse(report["complete"])
        self.assertTrue(report["restored"])
        self.assertEqual(cam.requested,["cadence","balanced"])
        self.assertEqual(report["verdict"]["result"],"INCOMPLETE_NO_PROMOTION")
        self.assertEqual(report["runs"][0]["status"],"PARTIAL")

    def test_select_guards(self):
        for name in CHECK_ONLY:
            for suite in ("single","select","confirm"):
                with self.assertRaises(LabError):
                    planned_modes(suite,name)
        for name in GEOMETRY:
            with self.assertRaises(LabError):
                planned_modes("select",name)
        with self.assertRaises(LabError):
            planned_modes("confirm","balanced")
        self.assertEqual(planned_modes("confirm","motion"),["balanced","motion","motion","balanced"])

    def test_profile_drift(self):
        source=(ROOT/"camera/src/ilce/qualitylab/Profiles.java").read_text()
        names=re.findall(r'new Mode\("([a-z0-9]+)"', source)
        self.assertEqual(set(names),set(PROFILES))
        self.assertEqual(len(names),len(PROFILES))

    def test_complete_run(self):
        r={}
        run_suite(FakeCamera(), "confirm", "cadence",60,r,lambda r:None)
        self.assertTrue(r["complete"])
        self.assertEqual(r["verdict"]["result"],"NO_REPEATABLE_GAIN")


if __name__ == "__main__":
    unittest.main(verbosity=2)
