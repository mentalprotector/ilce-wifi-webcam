#!/usr/bin/env python3
"""No camera, images, sockets, saved data or Python packages required."""
import contextlib
import io
import json
import struct
import unittest
from unittest.mock import patch
from test_profiler import FakeCamera, complete, LabError, planned_modes, run_suite
import link
from readout import readout
from wire import CHECK_ONLY, GEOMETRY, STANDARD


class Control:
    def __init__(self, kib=40, cut_at=-1, wrong_at=-1, err_at=-1, headers=None):
        self.n=kib*1024
        self.i=0
        self.cut_at=cut_at
        self.wrong_at=wrong_at
        self.err_at=err_at
        self.fields={"Content-Length":str(100*self.n),"Content-Type":"application/octet-stream"}
        self.fields.update(headers or {})
    def getheader(self,k): return self.fields.get(k)
    def read(self,n):
        if self.i==self.err_at:
            raise OSError("test detail must not be forwarded")
        i=self.i
        self.i+=1
        if i==self.cut_at: return bytes(self.n-1)
        return struct.pack(">4sIIIII", b"ILC1", i+int(i==self.wrong_at), 50*i, 1, n, 8192)+bytes(self.n-24)


def control(kib=40, gap=50, **overrides):
    times=iter([10**7 + i*gap for i in range(100)])
    return link.read_link(Control(kib, **overrides), kib, now=lambda:next(times))


def mock_report():
    source={"camera_published_fps":20, "status":"SOURCE_HEADER_ONLY"}
    return dict(complete=True,source_before=dict(source),source_after=dict(source),
                link_controls=[control(),control(48)],runs=[complete(m) for m in
                    ("balanced","cadence","motion","detail","balanced")])


class CameraWithControl(FakeCamera):
    def source(self,name):
        return dict(lab=1, mode=name, frames=80, width=1024, height=768,
                    first_ms=15, last_ms=3965, restore=1, duration_ms=4000)


class DiagnosticTests(unittest.TestCase):
    def test_synthetic_transport(self):
        for size in (40,48,56,64):
            r=control(size)
            self.assertEqual(r["expected_mbps"], round(size*1024*8*20/1000000,3))
            self.assertEqual(r["payload_mbps"], r["expected_mbps"])
            self.assertEqual(r["packets"],100)
            self.assertEqual(r["jpeg_reads"],0)
            self.assertEqual(r["sender_interval_ms"]["p99"],50)
            self.assertEqual(r["arrival_gap_ms"]["p99"],50)
            self.assertEqual(r["relative_queue_spread_ms"],0)
            self.assertTrue(r["advance"])

    def test_bad_controls(self):
        for fields in [{"Content-Length":"1"}, {"Transfer-Encoding":"chunked"}, {"Content-Type":"text/plain"}]:
            with self.assertRaises(LabError):
                control(headers=fields)
        with self.assertRaises(LabError):
            control(40,wrong_at=5)
        for size in (0,1,39,41,90):
            with self.assertRaises(LabError):
                control(size)

    def test_no_advancement_on_stall_or_timeout(self):
        for args,expected in [({"cut_at":0},"TRUNCATED_OR_GUARD_STOP"),
                              ({"cut_at":99},"TRUNCATED_OR_GUARD_STOP"),
                              ({"err_at":42},"READ_FAILED"),
                              ({"gap":800},"STALL"),({"gap":80},"COMPLETE")]:
            r=control(**args)
            self.assertFalse(r["advance"])
            self.assertEqual(r["status"],expected)
            self.assertNotIn("test detail",json.dumps(r))

    def test_no_high_link_on_failure(self):
        r={"runs":[]}
        with patch("link.probe",side_effect=[control(),control(48,gap=80)]) as p:
            with contextlib.redirect_stdout(io.StringIO()):
                link.run_links(None,r,lambda r:None)
            self.assertEqual(p.call_count,2)
            self.assertEqual(r["stopped"],"DID_NOT_SUSTAIN_CONTROL_RATE")
            self.assertEqual([x["kib"] for x in r["runs"]],[40,48])

    def test_diagnose_end_to_end_and_restore(self):
        r={}
        cam=CameraWithControl()
        cam.mode="natural"
        with patch("link.probe",side_effect=[control(),control(48)]):
            with contextlib.redirect_stdout(io.StringIO()):
                run_suite(cam,"diagnose","cadence",15,r,lambda r:None)
        self.assertTrue(r["complete"])
        self.assertEqual(cam.mode,"natural")
        self.assertEqual(r["verdict"]["result"],"SCREEN_ONLY")
        self.assertEqual(r["readout"]["signals"],["DIRECT_CADENCE_STEADY_IN_THIS_WINDOW"])
        self.assertEqual(r["readout"]["isolated_link_tested_mbps"],[6.554,7.864])

    def test_stop_before_stream_and_restore(self):
        r={}
        cam=CameraWithControl()
        with patch("link.probe",return_value=control(gap=800)) as p:
            with contextlib.redirect_stdout(io.StringIO()):
                run_suite(cam,"diagnose","cadence",15,r,lambda r:None)
            self.assertEqual(p.call_count,1)
        self.assertFalse(r["complete"])
        self.assertTrue(r["restored"])
        self.assertEqual(cam.requested,["balanced"])
        self.assertEqual(r["runs"],[])
        self.assertIn("PACED_TCP_UNSTABLE",r["readout"]["signals"])
        self.assertIn("INCOMPLETE_NO_PROMOTION",r["readout"]["signals"])

    def test_camera_drift_and_concurrent_pressure(self):
        report=mock_report()
        report["source_before"]["camera_published_fps"]=15
        report["runs"][1]["skipped_share"]=.1
        report["runs"][-1]["changed_jpeg_fps"]=14
        signals=readout(report)["signals"]
        for code in ("SOURCE_CONTROL_DRIFT","BALANCED_CONTROL_DRIFT","SENDER_OR_TCP_PRESSURE",
                     "CAMERA_ONLY_BELOW_85_PERCENT_OF_20"):
            self.assertIn(code,signals)
        report=mock_report()
        report["runs"][1]["camera_published_fps"]=16
        report["runs"][1]["changed_jpeg_fps"]=15
        self.assertIn("CONCURRENT_CAPTURE_SLOWDOWN",readout(report)["signals"])

    def test_selector_sizes(self):
        for name in STANDARD|CHECK_ONLY:
            with self.assertRaises(LabError):
                planned_modes("select-native",name)
        for name in GEOMETRY:
            self.assertEqual(planned_modes("select-native",name),[name])
            with self.assertRaises(LabError):
                planned_modes("select",name)
        for name in CHECK_ONLY:
            self.assertNotIn(name, planned_modes("diagnose","cadence"))


if __name__=="__main__":
    unittest.main(verbosity=2)
