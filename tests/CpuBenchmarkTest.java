package cn.rq.warmpalm;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** The clock is advanced in the test. No Android device or sensor overrides are used. */
public final class CpuBenchmarkTest {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Benchmark check " + (checks + 1));
        checks++;
    }

    private static void checkWorkersExit() throws InterruptedException {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().startsWith("PalmBench-")) {
                t.join(1000);
                if (t.isAlive()) throw new AssertionError("Worker did not exit");
            }
        }
        check(true);
    }

    private static void guards() {
        check(CpuBenchmark.threadsFor(0) == 1);
        check(CpuBenchmark.threadsFor(4) == 4);
        check(CpuBenchmark.threadsFor(8) == 8);
        check(CpuBenchmark.threadsFor(32) == 8);
        check(CpuBenchmark.blocked(349, 0, true, true, 20) == null);
        for (Integer temp : new Integer[]{null, -1, 99, 350, 500, 1400}) {
            check(CpuBenchmark.blocked(temp, 0, true, true, 80) != null);
        }
        for (Integer thermal : new Integer[]{null, -1, 1, 2, 3, 4, 5, 6, 7}) {
            check(CpuBenchmark.blocked(293, thermal, true, true, 80) != null);
        }
        check(CpuBenchmark.blocked(280, 0, false, true, 80) != null);
        check(CpuBenchmark.blocked(280, 0, true, false, 80) != null);
        check(CpuBenchmark.blocked(280, 0, true, true, 19) != null);
        check(CpuBenchmark.recoveryLeft(1, 60_001) == 60_000);
        check(CpuBenchmark.recoveryLeft(60_000, 60_001) == 1);
        check(CpuBenchmark.recoveryLeft(60_001, 60_001) == 0);
        check(CpuBenchmark.recoveryLeft(0, 100_000_000) == 0);
        check(CpuBenchmark.share(3600, 500, 8) == 90);
        check(CpuBenchmark.share(100, 0, 4) == 0);
    }

    private static void interrupted() throws Exception {
        for (int i = 0; i < 10; i++) {
            AtomicLong clock = new AtomicLong(1000);
            CpuBenchmark b = new CpuBenchmark(2, 310, 100, clock::get);
            b.begin();
            try {
                check(b.running() && !b.completed());
                if (i == 0) b.stop("手动停止");
                else b.update(i == 1 ? 2500 : i == 2 ? 999 : 1200, i == 3 ? 99 : 400,
                        i == 4 ? null : i == 5 ? 320 : 312, i == 6 ? 1 : 0,
                        i != 7, i != 8, i == 9 ? 19 : 80);
                check(!b.running() && !b.completed() && !b.reason().isEmpty());
                if (i == 5) check(b.peak() == 320);
                String reason = b.reason();
                b.stop("不能覆盖停止原因");
                check(b.reason().equals(reason));
                boolean rejected = false;
                try { b.begin(); } catch (IllegalStateException expected) { rejected = true; }
                check(rejected);
            } finally { b.stop("结束"); }
            checkWorkersExit();
        }
    }

    private static void completion() throws Exception {
        AtomicLong clock = new AtomicLong(10_000);
        CpuBenchmark b = new CpuBenchmark(8, 290, 5, clock::get);
        b.begin();
        try {
            for (int i=1; i<=16; i++) {
                TimeUnit.MILLISECONDS.sleep(5);
                long now = clock.addAndGet(500);
                b.update(now, 5 + i * 3600, i == 3 ? 299 : 294, 0, true, true, 85);
                check(b.running() == (i < 16));
                check(b.elapsed() == 500L * i && b.remaining(now) == (16-i)*500L);
                check(b.samples[i-1] == 90.0 && b.processShare() == 90.0);
            }
            check(b.peak() == 299 && b.completed() && b.reason().isEmpty());
            check(b.megapixels() > 0 && Double.isFinite(b.megapixels()));
            double result = b.megapixels();
            b.update(18_100, 50000, 300, 1, false, false, 0);
            check(b.completed() && b.megapixels() == result);
        } finally { b.stop("结束"); }
        checkWorkersExit();
    }

    private static void watchdog() throws Exception {
        AtomicLong now = new AtomicLong();
        CpuBenchmark b = new CpuBenchmark(2, 300, 0, now::get);
        b.begin();
        try {
            now.set(1600);
            checkWorkersExit();
            b.update(1600, 125, 302, 0, true, true, 90);
            check(!b.completed() && !b.running());
        } finally { b.stop("结束"); }
    }

    public static void main(String[] args) throws Exception {
        guards();
        interrupted();
        completion();
        watchdog();
        System.out.println("CpuBenchmark PASS: " + checks + " checks");
    }
}
