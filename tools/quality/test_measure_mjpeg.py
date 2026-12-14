import io
import unittest
from measure_mjpeg import jpeg_info, read_parts, Stats

def frame(width=1024, height=768, payload=b"pixel", tail=b""):
    return (b"\xff\xd8\xff\xc0\x00\x0b\x08" + height.to_bytes(2, "big")
            + width.to_bytes(2, "big") + b"\x01\x01\x11\x00" + payload + b"\xff\xd9" + tail)

def part(data):
    return b"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: " + str(len(data)).encode() + b"\r\n\r\n" + data + b"\r\n"

class MJPEGTest(unittest.TestCase):
    def test_padding_and_dimensions(self):
        data = frame(tail=bytes(127))
        self.assertEqual(jpeg_info(data), (1024, 768, len(data) - 127, 127))
        self.assertEqual(jpeg_info(frame(width=1280, height=720))[:2], (1280, 720))
        self.assertIsNone(jpeg_info(frame()[:-2]))
        self.assertIsNone(jpeg_info(frame(tail=bytes(600))))

    def test_multipart(self):
        a,b = frame(),frame(payload=b"pixel2")
        body = io.BytesIO(part(a) + part(b) + b"--frame--\r\n")
        self.assertEqual(list(read_parts(body, b"frame")), [a,b])
        with self.assertRaises(EOFError):
            list(read_parts(io.BytesIO(part(a)[:-7]), b"frame"))

    def test_padding_not_counted_as_unique(self):
        s = Stats(0)
        s.add(frame(tail=bytes(127)), 0.1)
        s.add(frame(tail=bytes(3)), 0.2)
        s.add(frame(payload=b"pixel2"), 0.6)
        s.add(frame()[:-2], 0.7)
        r=s.report(1.0, "window_complete")
        self.assertEqual(r["valid_jpeg_payloads"], 3)
        self.assertEqual(r["nonidentical_to_previous_jpeg_fps"], 2)
        self.assertEqual(r["invalid_jpeg_payloads"], 1)
        self.assertEqual(r["interframe_ms"]["max"], 400)
        self.assertEqual(r["gaps_over_150ms"], 1)
        self.assertEqual(r["nonidentical_frame_gap_ms"]["max"], 500)

if __name__ == "__main__":
    unittest.main()
