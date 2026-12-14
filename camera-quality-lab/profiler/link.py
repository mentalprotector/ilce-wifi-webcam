"""Opt-in 5-second transport-only controls. No camera data, no proxy, no upload."""
import http.client
import struct
import time
from metrics import distribution, percentile
from wire import LabError, status_error

COUNT = 100
SIZES = (40, 48, 56, 64)
PLAN = (40, 48, 56, 64, 40)


def read_link(response, kib, now=lambda:time.monotonic_ns()/1e6):
    n = kib * 1024
    if (kib not in SIZES or response.getheader("Content-Type") != "application/octet-stream" or
            response.getheader("Transfer-Encoding") is not None or
            response.getheader("Content-Length") != str(n * COUNT)):
        raise LabError("INVALID_LINK_BODY")
    gaps, starts, writes, drift = [], [], [], []
    origin = last = start_ms = sndbuf = None
    status = "COMPLETE"
    for i in range(COUNT):
        try:
            body = response.read(n)
        except (OSError, http.client.HTTPException):
            status = "READ_FAILED"
            break
        arrival = now()
        if len(body) != n:
            status = "TRUNCATED_OR_GUARD_STOP"
            break
        magic, seq, sender, previous, size, actual = struct.unpack_from(">4sIIIII", body)
        if magic != b"ILC1" or seq != i or n != size or sender > 6500 or (i and sender < start_ms):
            raise LabError("INVALID_CONTROL_MARKER")
        if not i:
            origin = last = arrival
            start_ms = sender
            first_ms = sender
            sndbuf = actual
            continue
        gaps.append(arrival - last)
        starts.append(sender - start_ms)
        writes.append(previous)
        drift.append((arrival - origin) - (sender - first_ms))
        last = arrival
        start_ms = sender
        if gaps[-1] > 750:
            status = "STALL"
            break
    out = {"kib": kib, "status": status, "packets": 1 + len(gaps) if origin is not None else 0,
           "expected_mbps": round(n * 8 * 20 / 1e6, 3), "control": "synthetic_tcp", "advance":False}
    if not gaps or last <= origin:
        return out
    goodput = len(gaps) * n * 8 / (last - origin) / 1000
    out.update(
        jpeg_reads=0, socket_buffer_bytes=sndbuf,
        elapsed_s=round((last - origin) / 1000, 3),
        payload_mbps=round(goodput, 3), arrival_gap_ms=distribution(gaps),
        sender_interval_ms=distribution(starts), previous_write_ms=distribution(writes),
        relative_queue_spread_ms=round(percentile(drift, .95) - percentile(drift, .05), 3),
    )
    out["advance"] = (status == "COMPLETE" and goodput >= .93 * out["expected_mbps"] and
                      max(gaps) <= 350 and percentile(gaps, .95) <= 100 and
                      out["relative_queue_spread_ms"] <= 150)
    return out


def probe(camera, kib):
    if kib not in SIZES:
        raise LabError("UNKNOWN_LINK_BUDGET")
    conn = http.client.HTTPConnection(camera.address, camera.PORT, timeout=4)
    try:
        conn.request("POST", camera._root + "/lab/link/" + str(kib), b"", {"Connection": "close"})
        res = conn.getresponse()
        if res.status != 200:
            raise status_error(res.status)
        return read_link(res, kib)
    except (OSError, http.client.HTTPException):
        raise LabError("TRANSPORT_INTERRUPTED") from None
    finally:
        conn.close()


def run_links(camera, report, save):
    for kib in PLAN:
        print(f"Link only, {kib} KiB x 20/s, 5 s; no camera frames.", flush=True)
        result = probe(camera, kib)
        report["runs"].append(result)
        save(report)
        print("  %s: %s of %s Mbit/s, p95 %s ms" % (
             result["status"], result.get("payload_mbps", "-"), result["expected_mbps"],
             result.get("arrival_gap_ms", {}).get("p95", "-")), flush=True)
        if not result["advance"]:
            report["stopped"] = "DID_NOT_SUSTAIN_CONTROL_RATE"
            break
