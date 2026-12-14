"""ILCE Quality Lab client. No proxy, redirects, file capture or credential logging."""
import hashlib
import http.client
import ipaddress
import re
import socket
import time
from email.message import Message

PROFILES = {
    # nominal acquisition fps, nominal JPEG budget KiB
    "balanced": (24, 48), "stable": (15, 44),
    "cadence": (20, 48), "motion": (24, 40), "detail": (15, 64),
    "light": (20, 40), "fine": (18, 52), "boost": (20, 56), "high": (20, 64),
    "adaptive": (24, 48), "tight": (20, 48),
    "fw20": (20, 48), "fw25": (20, 48), "d10": (20, 48), "d20": (20, 48),
    "natural": (20, 48), "smaller": (20, 48), "wide": (20, 48),
    "height720": (15, 48), "wide648": (15, 48), "width1280": (15, 48), "hd15": (15, 48),
}
CHECK_ONLY = {"height720", "wide648", "width1280", "hd15"}
GEOMETRY = {"natural", "smaller", "wide"}
HIGH = {"boost", "high"}
STANDARD = set(PROFILES) - CHECK_ONLY - GEOMETRY
INFO_KEYS = set(("lab mode ready busy pressure_stop stream_class writer_event codec_class update_method "
                 "recorder_buffer frames first_ms last_ms bytes width height empty bad "
                 "sum_grab_ms max_grab_ms sent skipped target sndbuf restore duration_ms "
                 "interrupted unsupported").split())
TOKEN_PATH = re.compile(rb"/[0-9a-f]{32}/mjpeg\Z")
LAN = tuple(ipaddress.IPv4Network(n) for n in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"))
JPEG_SOF = set(range(192, 208)) - {196, 200, 204}


class LabError(Exception):
    """Fixed diagnostic codes only; never interpolate a URL, exception or reply body."""


def lan_address(value):
    try:
        addr = ipaddress.IPv4Address(value)
    except ValueError:
        raise LabError("PRIVATE_IPV4_ONLY") from None
    if str(addr) != value or not any(addr in subnet for subnet in LAN):
        raise LabError("PRIVATE_IPV4_ONLY")
    return str(addr)


def metadata(data):
    """Parse only known numeric fields and mode names. Do not retain arbitrary text."""
    result = {}
    try:
        for field in data.decode("ascii").strip().split():
            key, value = field.split("=", 1)
            if key not in INFO_KEYS or key in result:
                raise ValueError()
            if key == "mode" and value in PROFILES:
                result[key] = value
            elif key != "mode" and re.fullmatch(r"-?[0-9]{1,14}", value):
                result[key] = int(value)
            else:
                raise ValueError()
        if result.get("lab") != 1 or "mode" not in result:
            raise ValueError()
    except (ValueError, UnicodeError):
        raise LabError("WRONG_APP_OR_METADATA") from None
    return result


def scalar(headers, name, minimum=0, maximum=2**63 - 1):
    raw = headers.get(b"x-ilce-" + name, b"")
    if len(raw) > 19 or not raw.isdigit() or not minimum <= int(raw) <= maximum:
        raise LabError("BAD_FRAME_TELEMETRY")
    return int(raw)


def jpeg_header(data):
    """Validate SOF/SOS/EOI and inspect the first component's DQT; not a decoder."""
    if len(data) < 15 or data[:2] != b"\xff\xd8" or data[-2:] != b"\xff\xd9":
        raise LabError("BAD_JPEG_EDGES")
    pos = 2
    quant = {}
    shape = None
    sampling = ""
    qref = None
    while pos + 4 <= len(data):
        if data[pos] != 255:
            raise LabError("BAD_JPEG_MARKER")
        while pos < len(data) and data[pos] == 255:
            pos += 1
        if pos + 3 > len(data):
            raise LabError("SHORT_JPEG_HEADER")
        marker = data[pos]
        pos += 1
        if marker in (0, 216, 217):
            raise LabError("UNEXPECTED_JPEG_MARKER")
        if marker == 1 or 208 <= marker <= 215:
            continue
        n = int.from_bytes(data[pos:pos + 2], "big")
        if n < 2 or pos + n > len(data):
            raise LabError("BAD_JPEG_SEGMENT")
        payload = data[pos + 2:pos + n]
        pos += n
        if marker == 219:
            i = 0
            while i < len(payload):
                bits, number = divmod(payload[i], 16)
                i += 1
                width = bits + 1
                if bits > 1 or number > 3 or i + 64 * width > len(payload):
                    raise LabError("BAD_DQT")
                if width == 1:
                    values = payload[i:i + 64]
                else:
                    values = [int.from_bytes(payload[j:j+2], "big") for j in range(i, i + 128, 2)]
                if min(values) == 0:
                    raise LabError("BAD_DQT")
                quant[number] = sum(values) / 64
                i += width * 64
        elif marker in JPEG_SOF:
            if (shape is not None or len(payload) < 9 or not 1 <= payload[5] <= 4 or
                    6 + 3 * payload[5] != len(payload) or payload[0] != 8):
                raise LabError("BAD_SOF")
            h = int.from_bytes(payload[1:3], "big")
            w = int.from_bytes(payload[3:5], "big")
            if not (1 <= w <= 2048 and 1 <= h <= 1536):
                raise LabError("BAD_DIMENSIONS")
            shape = (w, h)
            qref = payload[8]
            sampling = ",".join("%dx%d" % divmod(byte, 16) for byte in payload[7::3])
        elif marker == 218:
            if shape is None or n < 8 or pos >= len(data) - 2:
                raise LabError("BAD_SCAN")
            return shape, quant.get(qref), sampling
    raise LabError("NO_JPEG_SCAN")


def frame_parts(reader, boundary, expected_mode):
    """Bound Java and Python parsers to the same part count/line/size limits."""
    tag = b"--" + boundary
    while True:
        line = reader.readline(1025)
        if line in (b"\r\n", b"\n"):
            line = reader.readline(1025)
        if not line or line.rstrip(b"\r\n") == tag + b"--":
            return
        if len(line) > 1024 or line.rstrip(b"\r\n") != tag:
            raise LabError("BAD_MULTIPART_BOUNDARY")
        fields = {}
        for _ in range(16):
            line = reader.readline(1025)
            if line in (b"\r\n", b"\n"):
                break
            if len(line) > 1024 or b":" not in line:
                raise LabError("BAD_PART_HEADER")
            key, value = line.split(b":", 1)
            key = key.strip().lower()
            if key in fields:
                raise LabError("DUPLICATE_HEADER")
            fields[key] = value.strip()
        else:
            raise LabError("EXCESS_PART_HEADERS")
        size = fields.get(b"content-length", b"")
        if (fields.get(b"content-type", b"").lower() != b"image/jpeg" or not size.isdigit()
                or len(size) > 7 or not 4 <= int(size) <= 192 * 1024):
            raise LabError("BAD_PART_SIZE")
        if fields.get(b"x-ilce-mode") != expected_mode.encode("ascii"):
            raise LabError("MISSING_OR_WRONG_LAB_MODE")
        packet = reader.read(int(size))
        arrival = time.monotonic_ns() / 1e6
        if len(packet) != int(size):
            raise LabError("TRUNCATED_FRAME")
        shape, q, sample = jpeg_header(packet)
        metrics = {
            "seq": scalar(fields, b"seq", 1),
            "camera": scalar(fields, b"capture-ms"),
            "grab": scalar(fields, b"grab-ms"),
            "age": scalar(fields, b"age-ms"),
            "write": scalar(fields, b"prev-write-ms"),
            "empty": scalar(fields, b"empty"),
            "bad": scalar(fields, b"bad"),
            "fps": scalar(fields, b"target-fps", 1, 60),
            "pad": scalar(fields, b"pad", 0, 510),
            "sndbuf": scalar(fields, b"sndbuf", 0, 2**31 - 1),
            "size": len(packet), "shape": shape, "dqt": q, "sampling": sample,
            "arrival": arrival,
            # In memory only. A changed JPEG is not proof of distinct optical content.
            "digest": hashlib.blake2s(packet, digest_size=12).digest(),
        }
        yield metrics, packet


def status_error(code):
    return LabError({403: "PAIR_EXPIRED_OR_INCORRECT", 404: "WRONG_APP_OR_PAIR",
                     409: "STOP_OTHER_VIEWER", 429: "OPEN_NEW_CODE",
                     503: "NO_PREVIEW_OR_UNSUPPORTED_MODE"}.get(code, "HTTP_ERROR"))


class Camera:
    PORT = 8080

    def __init__(self, address):
        self.address = lan_address(address)
        self._root = None

    def _send(self, method, path, body=None, timeout=9):
        # http.client dials this literal address only; no redirects or environment proxy.
        conn = http.client.HTTPConnection(self.address, self.PORT, timeout=timeout)
        try:
            headers = {"Connection": "close"}
            if body is not None:
                headers["Content-Type"] = "application/x-www-form-urlencoded"
            conn.request(method, path, body=body, headers=headers)
            res = conn.getresponse()
            if res.status != 200:
                raise status_error(res.status)
            length = res.getheader("Content-Length", "")
            if (res.getheader("Content-Type", "").split(";")[0].strip().lower() != "text/plain"
                    or res.getheader("Transfer-Encoding") is not None
                    or not length.isdigit() or len(length) > 4 or not 1 <= int(length) <= 2048):
                raise LabError("BAD_TEXT_RESPONSE")
            data = res.read(int(length))
            if len(data) != int(length):
                raise LabError("SHORT_TEXT_RESPONSE")
            return data
        except (socket.timeout, OSError, http.client.HTTPException):
            raise LabError("NETWORK_OR_TIMEOUT") from None
        finally:
            conn.close()

    def pair(self, code):
        if not re.fullmatch(r"[0-9]{6}", code):
            raise LabError("EXPECTED_SIX_DIGITS")
        path = self._send("POST", "/pair", ("code=" + code).encode("ascii"), timeout=6)
        if not TOKEN_PATH.fullmatch(path):
            raise LabError("INVALID_STREAM_PATH")
        self._root = path[:-6].decode("ascii")

    def info(self):
        return metadata(self._send("GET", self._root + "/lab/info"))

    def _change(self, mode, action):
        if mode not in PROFILES or (action == "profile" and mode in CHECK_ONLY):
            raise LabError("UNSUPPORTED_PROFILE")
        path = self._root + "/lab/" + action + "/" + mode
        for attempt in range(12):
            try:
                reply = metadata(self._send("POST", path, b"", timeout=22 if action == "check" else 16))
                if reply["mode"] != mode:
                    raise LabError("MODE_MISMATCH")
                return reply
            except LabError as exc:
                # After the consumer disconnects, one more write may be in flight.
                # A conflict has *not* performed an operation; never retry an uncertain POST.
                if exc.args[0] != "STOP_OTHER_VIEWER" or attempt == 11:
                    raise
                time.sleep(0.20)
        raise LabError("BUSY")

    def select(self, mode):
        return self._change(mode, "profile")

    def source(self, mode):
        return self._change(mode, "check")

    def stream(self, mode):
        conn = http.client.HTTPConnection(self.address, self.PORT, timeout=7)
        try:
            conn.request("GET", self._root + "/mjpeg", headers={"Connection": "close"})
            res = conn.getresponse()
            if res.status != 200:
                raise status_error(res.status)
            media = Message()
            media["Content-Type"] = res.getheader("Content-Type", "")
            boundary = media.get_param("boundary")
            if (media.get_content_type() != "multipart/x-mixed-replace" or not isinstance(boundary, str)
                    or not re.fullmatch(r"[A-Za-z0-9_.-]{1,60}", boundary)):
                raise LabError("NOT_MJPEG")
            yield from frame_parts(res, boundary.encode("ascii"), mode)
        except (socket.timeout, OSError, http.client.HTTPException):
            raise LabError("TRANSPORT_INTERRUPTED") from None
        finally:
            conn.close()
