"""Deterministic tests for the read-only device sampler. No phone required."""
import contextlib
import csv
import io
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import measure_14u as probe


def snapshot(at, busy, idle, process, start=22):
    lines = [str(at)]
    for cpu in range(-1, 8):
        scale = 8 if cpu == -1 else 1
        name = "cpu" if cpu == -1 else "cpu%d" % cpu
        lines.append(f"{name} {busy * scale} 0 0 0 {idle * scale} 0 0 0 {busy * scale} 0")
    lines.append(f"{process} 0 {start}")
    return lines


class SamplerTest(unittest.TestCase):
    def test_denominators(self):
        a, b = probe.parse(snapshot(2, 0, 0, 1) + snapshot(2.5, 45, 5, 321))
        # 90% busy across all eight cores, 80% in the app, or 640% of one core.
        self.assertEqual(probe.metrics(a, b, 100), [90, 80, 640] + [90] * 8)
        self.assertEqual(probe.metrics(a, b, 200)[2], 320)

    def test_weighted_result(self):
        data = probe.parse(snapshot(1, 0, 0, 0) + snapshot(1.25, 0, 25, 0)
                           + snapshot(2, 75, 25, 600))
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            target = Path(folder) / "short.csv"
            self.assertEqual(probe.report(data, 100, False, target), "partial")
            with target.open(encoding="utf-8-sig", newline="") as src:
                rows = list(csv.reader(src))
            self.assertEqual(len(rows), 4)
            self.assertEqual(len(rows[-1]), 14)
            self.assertEqual([float(v) for v in rows[-1][3:6]], [75, 75, 600])
            self.assertRaises(FileExistsError, probe.report, data, 100, False, target)

    def test_no_process(self):
        a, b = probe.parse(snapshot(2, 0, 0, 0, 0) + snapshot(2.5, 5, 45, 0, 0))
        self.assertEqual(probe.metrics(a, b, 100)[:3], [10, None, None])

    def test_incomplete_or_restarted(self):
        first = snapshot(1, 0, 0, 0)
        second = snapshot(2, 1, 1, 10, 23)
        self.assertRaises(ValueError, probe.parse, first + second[:-1])
        self.assertRaises(ValueError, probe.metrics, *probe.parse(first + second), 100)
        self.assertRaises(ValueError, probe.metrics, *probe.parse(first + first), 100)
        second[1] = "cpu0 0 0 0 0 0 0 0 0"
        self.assertRaises(ValueError, probe.parse, first + second)

    def test_full_capture(self):
        lines = []
        for i in range(17):
            lines.extend(snapshot(3 + 0.5 * i, 41 * i, 9 * i, 301 * i))
        data = probe.parse(lines)
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            path = Path(folder)
            self.assertEqual(probe.report(data, 100, False, path / "test.csv"), "benchmark-window")
            self.assertEqual(probe.report(data, 100, True, path / "idle.csv"), "baseline")
            self.assertRaises(ValueError, probe.report, data[::3], 100, False, path / "gap.csv")


if __name__ == "__main__":
    unittest.main()
