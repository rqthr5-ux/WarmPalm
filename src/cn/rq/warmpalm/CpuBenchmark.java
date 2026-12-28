package cn.rq.warmpalm;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** One foreground throughput test. No adjustable load, extension or automatic restart. */
final class CpuBenchmark {
    static final int DURATION_MS = 8_000;
    static final int SAMPLE_MS = 500;
    static final int RECOVERY_MS = 60_000;
    static final int LIMIT_C = 35;
    private static final int WATCHDOG_MS = 1_500;
    private static final int WIDTH = 256, HEIGHT = 256, ROWS = 16;

    private final LongSupplier clock;
    private final AtomicLong pixels = new AtomicLong();
    private final Thread[] workers;
    private final long cpuStart;
    private volatile long heartbeat;
    private volatile boolean cancelled, workerFailed;
    private long sampledAt, sampledCpu, sampledPixels;
    private int peak;
    final int cores, initial;
    final long start;
    final double[] samples = new double[DURATION_MS / SAMPLE_MS];
    private boolean started, completed;
    private String reason = "";

    static int threadsFor(int cores) {
        return Math.max(1, Math.min(8, cores));
    }

    static String blocked(Integer temp, Integer thermal, boolean unplugged, boolean healthy, int level) {
        if (temp != null && temp >= LIMIT_C * 10 && temp <= 1200) return "电池温度需低于 " + LIMIT_C + "°C";
        return DisplaySession.blocked(LIMIT_C, temp, thermal, unplugged, healthy, level);
    }

    static long recoveryLeft(long now, long until) {
        long left = until - now;
        return left > 0 && left <= RECOVERY_MS + DURATION_MS ? left : 0;
    }

    CpuBenchmark(int cores, int initial, long cpuStart, LongSupplier clock) {
        this.cores = Math.max(1, cores);
        this.initial = peak = initial;
        this.cpuStart = sampledCpu = cpuStart;
        this.clock = clock;
        workers = new Thread[threadsFor(cores)];
        start = heartbeat = sampledAt = clock.getAsLong();
    }

    void begin() {
        if (started || cancelled) throw new IllegalStateException("Single use only");
        started = true;
        try {
            for (int i = 0; i < workers.length; i++) {
                final int lane = i;
                workers[i] = new Thread(() -> render(lane), "PalmBench-" + i);
                workers[i].start();
            }
        } catch (RuntimeException failure) {
            stop("无法启动跑分线程");
        }
    }

    // Independently render consecutive frames. Counting only completed tiles bounds scoring error.
    private void render(int lane) {
        try {
            int[] frame = new int[WIDTH * HEIGHT];
            int y = 0, index = lane;
            while (!cancelled && !workerFailed && !Thread.currentThread().isInterrupted()) {
                long now = clock.getAsLong();
                if (now < start || now - start >= DURATION_MS) return;
                if (now - heartbeat >= WATCHDOG_MS) {
                    workerFailed = true;
                    return;
                }
                double seconds = index / 60.0;
                for (int end = y + ROWS; y < end; y++) {
                    AmberField.drawRow(frame, WIDTH, HEIGHT, y, seconds);
                }
                // Consume each tile and verify the opaque red channel before scoring its pixels.
                int mask = 0xffff0000;
                for (int p = (y - ROWS) * WIDTH; p < y * WIDTH; p++) mask &= frame[p];
                if (mask != 0xffff0000) {
                    workerFailed = true;
                    return;
                }
                if (y == HEIGHT) {
                    y = 0;
                    index += workers.length;
                }
                if (!cancelled && clock.getAsLong() - start < DURATION_MS) {
                    pixels.addAndGet(WIDTH * ROWS);
                }
            }
        } catch (RuntimeException failure) {
            workerFailed = true;
        }
    }

    // Called only on the activity thread. Deadlines are checked by the workers as well.
    void update(long now, long cpu, Integer temp, Integer thermal,
                boolean unplugged, boolean healthy, int level) {
        if (!running()) return;
        if (temp != null && temp >= -500 && temp <= 1200) peak = Math.max(peak, temp);
        String invalid = blocked(temp, thermal, unplugged, healthy, level);
        if (invalid != null) { stop(invalid); return; }
        if (temp - initial >= 10) { stop("电池升温达到 1°C"); return; }
        if (now < heartbeat || now - heartbeat >= WATCHDOG_MS || cpu < sampledCpu || workerFailed) {
            stop("采样中断，本次成绩无效");
            return;
        }
        heartbeat = now;
        long dt = now - sampledAt;
        if ((now - start) / SAMPLE_MS > (sampledAt - start) / SAMPLE_MS) {
            if (dt > 0) {
                int bin = (int) Math.min(samples.length - 1, (now - start) / SAMPLE_MS - 1);
                if (bin >= 0) samples[bin] = share(cpu - sampledCpu, dt, cores);
            }
            sampledPixels = pixels.get();
            sampledCpu = cpu;
            sampledAt = now;
        }
        if (now - start >= DURATION_MS) {
            completed = sampledPixels > 0;
            stop(completed ? "" : "没有完成渲染，本次成绩无效");
        }
    }

    void stop(String why) {
        if (cancelled) return;
        cancelled = true;
        reason = why;
        for (Thread worker : workers) if (worker != null) worker.interrupt();
    }

    boolean running() { return started && !cancelled; }
    boolean completed() { return completed; }
    String reason() { return reason; }
    int peak() { return peak; }
    long elapsed() { return Math.min(DURATION_MS, sampledAt - start); }
    long remaining(long now) { return Math.max(0, DURATION_MS - (now - start)); }
    static double share(long cpuMs, long wallMs, int cores) {
        return wallMs <= 0 ? 0 : 100.0 * cpuMs / (wallMs * cores);
    }
    double processShare() { return share(sampledCpu - cpuStart, sampledAt - start, cores); }
    double megapixels() {
        return elapsed() > 0 ? sampledPixels / (elapsed() * 1000.0) : 0;
    }
}
