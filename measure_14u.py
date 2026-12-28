"""Read all eight CPU counters via ADB without starting or changing the app."""
import argparse
import csv
from datetime import datetime
import math
import os
from pathlib import Path
import shutil
import subprocess
import sys
from typing import NamedTuple


# Read all counters on the device so USB or Wi-Fi latency cannot stretch each sample.
# The process name in /proc/PID/stat has no spaces for cn.rq.warmpalm.
CAPTURE = r"""
set -e
[ "$(cat /sys/devices/system/cpu/present)" = 0-7 ] || exit 10
getconf CLK_TCK
p=$(pidof -s cn.rq.warmpalm || true)
tid=
if [ "$mode" = benchmark ]; then
    [ -n "$p" ] || exit 11
    i=0
    while [ "$i" -lt 120 ]; do
        tid=$(ps -T -p "$p" -o TID,COMM | awk '/PalmBench-0/{print $1; exit}')
        [ -n "$tid" ] && break
        [ -r /proc/$p/stat ] || exit 11
        sleep 0.10
        i=$((i + 1))
    done
    [ -n "$tid" ] || exit 12
fi
i=0
while [ "$i" -lt 19 ]; do
    [ -z "$tid" ] || [ -r /proc/$p/task/$tid/stat ] || break
    read stamp unused < /proc/uptime
    counters=$(head -n 9 /proc/stat)
    if [ -n "$p" ]; then
        read a b c d e f g h i9 j k l m user sys n o q r v w start rest < /proc/$p/stat
    else
        user=0 sys=0 start=0
    fi
    [ -z "$tid" ] || [ -r /proc/$p/task/$tid/stat ] || break
    echo "$stamp"
    echo "$counters"
    echo "$user $sys $start"
    i=$((i + 1))
    [ "$i" -ge 19 ] || sleep 0.45
done
"""


class Sample(NamedTuple):
    stamp: float
    # aggregate + cpu0..cpu7, each holds (total, idle + iowait)
    cpus: list
    proc: int
    start: int


def parse(lines):
    if len(lines) < 22 or len(lines) % 11:
        raise ValueError("Incomplete samples or the test stopped too soon.")
    data = []
    for i in range(0, len(lines), 11):
        stamp = float(lines[i].split()[0])
        if not math.isfinite(stamp) or stamp < 0:
            raise ValueError("Invalid clock.")
        cpus = []
        for j in range(9):
            name, *fields = lines[i + j + 1].split()
            if name != ("cpu" if j == 0 else "cpu%d" % (j - 1)) or len(fields) < 8:
                raise ValueError("Expected the aggregate and eight CPU rows.")
            # guest and guest_nice are already included in user and nice.
            values = list(map(int, fields[:8]))
            cpus.append((sum(values), values[3] + values[4]))
        user, kernel, start = map(int, lines[i + 10].split())
        data.append(Sample(stamp, cpus, user + kernel, start))
    return data


def metrics(a, b, hz):
    seconds = b.stamp - a.stamp
    ticks = b.cpus[0][0] - a.cpus[0][0]
    app = b.proc - a.proc
    if a.start != b.start or app < 0 or seconds <= 0 or hz <= 0 or ticks <= 0:
        raise ValueError("Process, clock or counters changed unexpectedly.")
    busy = []
    for (total0, idle0), (total1, idle1) in zip(a.cpus, b.cpus):
        total, idle = total1 - total0, idle1 - idle0
        if total < 0 or not 0 <= idle <= total:
            raise ValueError("Inconsistent CPU counters. Discarding capture.")
        busy.append(100 * (total - idle) / total if total else None)
    normalized = 100 * app / ticks if a.start else None
    single = 100 * app / (seconds * hz) if a.start else None
    return [busy[0], normalized, single, *busy[1:]]


def capture(adb, serial, baseline):
    def run(*args, script=None, timeout=8):
        result = subprocess.run([adb, *args], input=script, capture_output=True, timeout=timeout)
        if result.returncode:
            why = {10: "Expected exactly eight cores.", 11: "Open WarmPalm first.",
                   12: "No PalmBench worker detected. No benchmark was recorded."}
            raise ValueError(why.get(result.returncode, "ADB or counter read failed."))
        return result.stdout.decode("utf-8").splitlines()

    devices = [line.split()[0] for line in run("devices") if line.split()[1:] == ["device"]]
    phones = [s for s in devices if (not serial or serial == s)
              and run("-s", s, "shell", "getprop", "ro.product.device") == ["aurora"]]
    if len(phones) != 1:
        raise ValueError("Select one online authorized Xiaomi 14 Ultra with --serial.")
    mode = "baseline" if baseline else "benchmark"
    print("Sampling current load." if baseline else "Waiting for a manual CPU benchmark...", flush=True)
    script = ("mode=" + mode + "\n" + CAPTURE).encode("ascii")
    lines = run("-s", phones[0], "shell", "-T", "sh", "-s", script=script, timeout=50)
    if not lines:
        raise ValueError("No counter data.")
    return parse(lines[1:]), int(lines[0])


def report(data, hz, baseline, dest):
    duration = data[-1].stamp - data[0].stamp
    intervals = [(a, b, metrics(a, b, hz)) for a, b in zip(data, data[1:])]
    if any(b.stamp - a.stamp > 1 for a, b, _ in intervals):
        raise ValueError("Sampling stalled. No reliable peak.")
    overall = metrics(data[0], data[-1], hz)
    peak = max(row[0] for _, _, row in intervals)
    label = "baseline" if baseline else "benchmark-window"
    if not baseline and (not data[0].start or not 7.3 <= duration <= 8.1):
        label = "partial"
    dest.parent.mkdir(parents=True, exist_ok=True)
    with dest.open("x", encoding="utf-8-sig", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(["区间", "开始秒", "结束秒", "全机忙碌率(%)", "掌温主进程占全机(%)",
                         "掌温主进程按单核计(%)", *["CPU%d忙碌率(%%)" % i for i in range(8)]])
        for a, b, row in intervals + [(data[0], data[-1], overall)]:
            kind = label if a == data[0] and b == data[-1] else "sample"
            writer.writerow([kind, round(a.stamp - data[0].stamp, 2), round(b.stamp - data[0].stamp, 2),
                             *[round(x, 2) if x is not None else "" for x in row]])
    print(f"{label} | {duration:.2f} s | {len(intervals)} intervals")
    print(f"8-core busy: {overall[0]:.2f}% average, {peak:.2f}% interval peak")
    if overall[1] is not None:
        print(f"WarmPalm: {overall[1]:.2f}% of machine, {overall[2]:.2f}% of one core")
    print(dest)
    if not baseline:
        print("Check completion in WarmPalm. A worker window alone cannot confirm a valid score.")
    return label


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial")
    parser.add_argument("--adb", default=shutil.which("adb"))
    parser.add_argument("--baseline", action="store_true", help="Sample current load immediately.")
    args = parser.parse_args()
    sdk = os.getenv("ANDROID_HOME") or os.path.join(os.getenv("LOCALAPPDATA", ""), "Android", "Sdk")
    adb = args.adb or os.path.join(sdk, "platform-tools", "adb.exe")
    data, hz = capture(adb, args.serial, args.baseline)
    name = "14u-" + ("baseline" if args.baseline else "bench") + datetime.now().strftime("-%Y%m%d-%H%M%S.csv")
    dest = Path(__file__).resolve().parent / "output" / name
    return 2 if report(data, hz, args.baseline, dest) == "partial" else 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        sys.exit(str(error))
