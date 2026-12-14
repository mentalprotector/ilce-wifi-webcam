"""Optional Pillow decoder and a neutral target. Never save a pixel or a frame digest."""
import io
import queue
import statistics
import threading
from metrics import distribution


def median(values):
    return statistics.median(values)


def local_marker(line, center, height, direction, threshold):
    """Find a dark rail bounded by white, outside the central tilted edge."""
    start = int(height * .123)
    stop = int(min(height * .57, center - 3, len(line) - center - 3))
    marker = None
    rails = []
    for i in range(start, stop + 1):
        dark = line[center + direction * i] < threshold
        if dark and marker is None:
            marker = i
        if not dark and marker is not None:
            length = i - marker
            if (marker > start and max(2, height * .006) <= length <= height * .06):
                # Pixel boundary halfway to the first light sample.
                ratio = length / i
                if .032 <= ratio <= .105:
                    rails.append((abs(ratio - .0625), center + direction * (i - .5)))
            marker = None
    return min(rails)[1] if rails else None


def crossing(line, value):
    for i in range(1, len(line)):
        if line[i - 1] <= value < line[i]:
            return i - 1 + (value - line[i - 1]) / (line[i] - line[i - 1])
    return None


def chart_values(image):
    """Relative A/B estimates for the included flat target. Not a calibrated MTF or sensor limit."""
    gray = image.convert("L")
    w, h = gray.size
    if w < 320 or h < 240:
        return None
    midx, midy = w // 2, h // 2
    lo = gray.crop((midx - h // 5, midy - h // 6, midx + h // 5, midy + h // 6))
    sampled = sorted(lo.resize((40, 40)).tobytes())
    dark, light = sampled[int(.05 * len(sampled))], sampled[int(.95 * len(sampled))]
    if light - dark < 65:
        return None
    threshold = (light + dark) / 2
    edges = [[], [], [], []]
    pixels = gray.load()
    for part in (-.06, -.04, -.02, 0, .02, .04, .06):
        dev = round(part * h)
        hor = [pixels[x, midy + dev] for x in range(w)]
        ver = [pixels[midx + dev, y] for y in range(h)]
        for idx, (line, origin, direction) in enumerate(((hor, midx, -1), (hor, midx, 1),
                                                         (ver, midy, -1), (ver, midy, 1))):
            value = local_marker(line, origin, h, direction, threshold)
            if value is not None:
                edges[idx].append(value)
    edges = [[x for x in side if abs(x - median(side)) <= max(3, .009 * h)] for side in edges]
    if any(len(side) < 5 or max(side) - min(side) > max(4, .014 * h) for side in edges):
        return None
    x0, x1, y0, y1 = [median(side) for side in edges]
    sx, sy = x1 - x0, y1 - y0
    if (not .33 * h <= sy <= .88 * h or not .72 <= sx / sy <= 1.35 or
            abs((x0 + x1) / 2 - midx) > .07 * h or abs((y0 + y1) / 2 - midy) > .07 * h):
        return None
    widths = []
    transitions = []
    for y in range(round(y0 + .38 * sy), round(y0 + .62 * sy), 2):
        line = [pixels[x, y] for x in range(round(x0 + sx * .395), round(x0 + sx * .605))]
        flat = max(3, len(line) // 6)
        a, b = median(line[:flat]), median(line[-flat:])
        if b - a < 55:
            continue
        low = crossing(line, a + .1 * (b - a))
        high = crossing(line, a + .9 * (b - a))
        if low is not None and high is not None and .4 <= high - low <= .075 * sx:
            widths.append(high - low)
            transitions.append((high + low) / 2)
    if len(widths) < .06 * sy:
        return None
    slope = (transitions[-1] - transitions[0]) / sx
    if not .007 < slope < .068:  # guards against mistakenly analyzing a non-target edge
        return None
    return {
        "square_width_over_height": sx / sy,
        "outer_height_fraction": sy / h,
        "edge_10_to_90_pixels": median(widths),
        "edge_10_to_90_per_1000_target_width": 1000 * median(widths) / sx,
        "luma_span": light - dark,
    }


class Decoder:
    """Bounded worker: a slow PC decoder never queues an entire movie in RAM."""
    def __init__(self, chart=False):
        from PIL import Image
        self.image = Image
        self.jobs = queue.Queue(2)
        self.chart = chart
        self.decoded = self.dropped = self.invalid = self.chart_tried = 0
        self.rows = []
        self.next_chart = 0
        self.thread = threading.Thread(target=self.process, daemon=True)
        self.thread.start()

    def submit(self, info, packet):
        chart = self.chart and info["arrival"] >= self.next_chart
        if chart:
            self.next_chart = info["arrival"] + 500
        try:
            self.jobs.put_nowait((packet, info["shape"], chart))
        except queue.Full:
            self.dropped += 1

    def process(self):
        while True:
            job = self.jobs.get()
            if job is None:
                return
            packet, shape, chart = job
            try:
                with self.image.open(io.BytesIO(packet), formats=("JPEG",)) as image:
                    if image.size != shape:
                        raise ValueError()
                    image.load()
                    self.decoded += 1
                    if chart:
                        self.chart_tried += 1
                        row = chart_values(image)
                        if row:
                            self.rows.append(row)
            except Exception:
                self.invalid += 1
            finally:
                del packet, job

    def finish(self):
        self.jobs.put(None, timeout=5)
        self.thread.join(timeout=5)
        output = {"decoded": self.decoded, "invalid": self.invalid, "dropped": self.dropped,
                  "worker_finished": not self.thread.is_alive()}
        if self.chart:
            output["chart_attempts"] = self.chart_tried
            output["chart_valid"] = len(self.rows)
            if len(self.rows) >= max(6, self.chart_tried * .75):
                output["chart"] = {key: distribution([row[key] for row in self.rows]) for key in self.rows[0]}
                if output["chart"]["square_width_over_height"]["p95"] - output["chart"]["square_width_over_height"]["p05"] > .03:
                    output["chart_status"] = "UNSTABLE_KEEP_CAMERA_STILL"
                else:
                    output["chart_status"] = "RELATIVE_MEASUREMENT_ONLY"
            else:
                output["chart_status"] = "ALIGN_CENTER_AND_REFILL_FRAME"
        return output
