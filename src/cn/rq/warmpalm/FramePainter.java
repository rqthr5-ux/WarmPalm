package cn.rq.warmpalm;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** One coordinator owns this frame. Workers claim non-overlapping rows and never touch the UI. */
final class FramePainter implements AutoCloseable {
    private static final int BAND = 4;
    final int width, height;
    final int[] pixels;
    private final AtomicInteger next = new AtomicInteger();
    private final ExecutorService pool;
    private final Future<?>[] helpers;
    private double seconds;

    FramePainter(boolean detail, int cores) {
        width = detail ? 720 : 360;
        height = width * 2;
        pixels = new int[width * height];
        int extra = detail ? Math.min(3, Math.max(0, cores - 1)) : 0;
        helpers = new Future<?>[extra];
        pool = extra == 0 ? null : Executors.newFixedThreadPool(extra, task -> {
            Thread worker = new Thread(task, "PalmRows");
            worker.setPriority(Thread.MIN_PRIORITY);
            return worker;
        });
    }

    private void drawRows(BooleanSupplier permitted) {
        while (!Thread.currentThread().isInterrupted() && permitted.getAsBoolean()) {
            int from = next.getAndAdd(BAND);
            if (from >= height) return;
            int end = Math.min(from + BAND, height);
            for (int y = from; y < end; y++) {
                AmberField.drawRow(pixels, width, height, y, seconds);
            }
        }
    }

    // Slices of a slow frame all use the same animation time. A partial frame is never displayed.
    boolean drawSlice(double time, BooleanSupplier permitted)
            throws InterruptedException, ExecutionException {
        if (next.get() == 0) seconds = time;
        for (int i = 0; i < helpers.length; i++) {
            helpers[i] = pool.submit(() -> drawRows(permitted));
        }
        drawRows(permitted);
        for (Future<?> task : helpers) task.get();
        if (next.get() < height) return false;
        next.set(0);
        return true;
    }

    @Override public void close() {
        if (pool != null) pool.shutdownNow();
    }
}
