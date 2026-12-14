#!/usr/bin/env python3
"""Measure a paired Sony MJPEG stream without saving any images or credentials."""
import argparse
import collections
import getpass
import hashlib
import http.client
import ipaddress
import json
import math
import re
import socket
import time
from email.message import Message

TOKEN_PATH = re.compile(r"/[0-9a-f]{32}/mjpeg\Z")
SOF = frozenset(range(0xC0, 0xD0)) - {0xC4, 0xC8, 0xCC}


def jpeg_info(data):
    """Report SOF dimensions, real JPEG length and Sony's alignment padding."""
    if len(data) < 4 or data[:2] != b"\xff\xd8":
        return None
    eoi = data.rfind(b"\xff\xd9", max(2, len(data) - 513))
    if eoi < 0:
        return None
    i = 2
    while i + 4 < eoi and data[i] == 255:
        while i < eoi and data[i] == 255:
            i += 1
        if i >= eoi:
            return None
        marker = data[i]
        i += 1
        if marker in (0xDA, 0xD9):
            return None
        if marker == 0x01 or 0xD0 <= marker <= 0xD8:
            continue
        if i + 2 > eoi:
            return None
        length = int.from_bytes(data[i:i + 2], "big")
        if length < 2 or i + length > eoi:
            return None
        if marker in SOF and length >= 8:
            h = int.from_bytes(data[i + 3:i + 5], "big")
            w = int.from_bytes(data[i + 5:i + 7], "big")
            return (w, h, eoi + 2, len(data) - eoi - 2) if w and h else None
        i += length
    return None


def read_parts(reader, boundary):
    tag = b"--" + boundary
    while True:
        line = reader.readline(1025)
        if line in (b"\r\n", b"\n"):
            line = reader.readline(1025)
        if not line or line.rstrip(b"\r\n") == tag + b"--":
            return
        if len(line) > 1024 or line.rstrip(b"\r\n") != tag:
            raise ValueError("Invalid multipart boundary.")
        headers = {}
        for _ in range(16):
            line = reader.readline(1025)
            if line in (b"\r\n", b"\n"):
                break
            if len(line) > 1024 or b":" not in line:
                raise ValueError("Malformed multipart header.")
            k, v = line.split(b":", 1)
            k = k.lower()
            if k in headers:
                raise ValueError("Duplicate multipart header.")
            headers[k] = v.strip().lower()
        else:
            raise ValueError("Too many multipart headers.")
        size = headers.get(b"content-length", b"")
        if (headers.get(b"content-type") != b"image/jpeg"
                or not size.isdigit() or not 4 <= int(size) <= 1_048_576):
            raise ValueError("Invalid JPEG Content-Length or Content-Type.")
        n = int(size)
        data = reader.read(n)
        if len(data) != n:
            raise EOFError("Interrupted JPEG body.")
        yield data


def quantile(values, q):
    if not values:
        return None
    ordered = sorted(values)
    return round(ordered[max(0, math.ceil(len(ordered) * q) - 1)], 2)


class Stats:
    def __init__(self, start):
        self.start = start
        self.last = self.prev_unique = None
        self.last_digest = None
        self.gaps = []
        self.unique_gaps = []
        self.sizes = []
        self.pads = []
        self.dims = collections.Counter()
        self.unique = self.invalid = self.payload = 0

    def add(self, data, now):
        self.payload += len(data)
        info = jpeg_info(data)
        if not info:
            self.invalid += 1
            return
        w, h, jpeg_len, pad = info
        digest = hashlib.blake2s(data[:jpeg_len], digest_size=12).digest()
        if self.last is not None:
            self.gaps.append(1000 * (now - self.last))
        self.last = now
        if digest != self.last_digest:
            if self.prev_unique is not None:
                self.unique_gaps.append(1000 * (now - self.prev_unique))
            self.last_digest = digest
            self.prev_unique = now
            self.unique += 1
        self.dims[f"{w}x{h}"] += 1
        self.sizes.append(jpeg_len)
        self.pads.append(pad)

    def report(self, elapsed, termination):
        def stats(v):
            return {"p50": quantile(v, .5), "p95": quantile(v, .95),
                    "p99": quantile(v, .99), "max": quantile(v, 1)}
        return {
            "duration_s": round(elapsed, 2),
            "valid_jpeg_payloads": sum(self.dims.values()),
            "invalid_jpeg_payloads": self.invalid,
            "dimensions": dict(self.dims),
            "jpeg_fps": round(len(self.sizes) / elapsed, 2),
            "nonidentical_to_previous_jpeg_fps": round(self.unique / elapsed, 2),
            "interframe_ms": stats(self.gaps),
            "nonidentical_frame_gap_ms": stats(self.unique_gaps),
            "gaps_over_150ms": sum(x > 150 for x in self.gaps),
            "gaps_over_500ms": sum(x > 500 for x in self.gaps),
            "jpeg_bytes": stats(self.sizes),
            "padding_bytes": stats(self.pads),
            "jpeg_payload_mbps": round(self.payload * 8 / (1_000_000 * elapsed), 3),
            "termination": termination,
        }


def pairing(ip, port, code):
    if not re.fullmatch(r"[0-9]{6}", code):
        raise ValueError("Invalid pairing code.")
    c = http.client.HTTPConnection(ip, port, timeout=6)
    try:
        c.request("POST", "/pair", ("code=" + code).encode("ascii"),
                  headers={"Content-Type": "application/x-www-form-urlencoded"})
        res = c.getresponse()
        path = res.read(81).decode("ascii", "replace")
        if res.status != 200 or not TOKEN_PATH.fullmatch(path):
            raise ValueError("Pairing failed.")
        return path
    finally:
        c.close()


def measure(ip, port, path, seconds):
    conn = http.client.HTTPConnection(ip, port, timeout=5)
    try:
        conn.request("GET", path, headers={"Accept": "multipart/x-mixed-replace"})
        res = conn.getresponse()
        if res.status != 200:
            raise ValueError(f"Stream returned HTTP {res.status}.")
        typ = Message()
        typ["Content-Type"] = res.getheader("Content-Type", "")
        b = typ.get_param("boundary")
        if typ.get_content_type() != "multipart/x-mixed-replace" or not isinstance(b, str) or not re.fullmatch(r"[a-zA-Z0-9_.-]{1,60}", b):
            raise ValueError("Response is not supported MJPEG.")
        start = time.monotonic()
        result = Stats(start)
        reason = "window_complete"
        try:
            for part in read_parts(res, b.encode("ascii")):
                now = time.monotonic()
                result.add(part, now)
                if now >= start + seconds:
                    break
            else:
                reason = "stream_ended"
        except (socket.timeout, EOFError, http.client.IncompleteRead):
            reason = "timeout_or_interrupted_body"
        except ValueError:
            reason = "unexpected_multipart"
        return result.report(max(time.monotonic() - start, .001), reason)
    finally:
        conn.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ip", required=True, help="Camera's private IPv4 address, no port")
    parser.add_argument("--seconds", type=float, default=30)
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--pair", action="store_true", help="Request a code on Sony instead of entering a stream path")
    args = parser.parse_args()
    try:
        ip = ipaddress.IPv4Address(args.ip)
        if not any(ip in ipaddress.IPv4Network(n) for n in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")):
            parser.error("A private LAN IPv4 is required.")
        if not (1 <= args.port <= 65535 and 2 <= args.seconds <= 1800):
            parser.error("Use a valid port and a duration between 2 and 1800 seconds.")
        path = (pairing(str(ip), args.port, getpass.getpass("Six-digit code from Sony: ").strip())
                if args.pair else getpass.getpass("Paired stream path (hidden; /<token>/mjpeg): ").strip())
        if not TOKEN_PATH.fullmatch(path):
            parser.error("Enter the paired relative stream path, not a URL.")
        result = measure(str(ip), args.port, path, args.seconds)
        print(json.dumps(result, indent=2))
        return 0 if result["valid_jpeg_payloads"] and result["termination"] == "window_complete" else 1
    except (OSError, EOFError, ValueError, http.client.HTTPException):
        print(json.dumps({"error": "Could not read the camera stream. Check the pairing, IP and whether another viewer is open."}))
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
