package cn.rq.warmpalm;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;

import java.util.concurrent.ExecutionException;

/** Foreground CPU-drawn wallpaper. Pixel buffers and worker threads belong to one session. */
final class CpuBackdrop extends View {
    private static final long HEARTBEAT_MS = 8500;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect area = new Rect();
    private Bitmap image;
    private final Runnable onFailure;
    private Renderer current;

    CpuBackdrop(Context context, Runnable onFailure) {
        super(context);
        this.onFailure = onFailure;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    void begin(long deadline, int initialTemp, DrawingPace requested) {
        stop();
        current = new Renderer(deadline, initialTemp, requested);
        current.start();
    }

    boolean reduced() {
        return current != null && current.effectivePace() != current.requested;
    }

    void renew(int tenths) {
        if (current == null) return;
        current.pace = current.pace.adjust(current.initial, tenths);
        current.heartbeat = SystemClock.elapsedRealtime();
    }

    void stop() {
        Renderer old = current;
        current = null;
        if (old != null) old.interrupt();
        setVisibility(INVISIBLE);
        image = null;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (image == null) return;
        area.set(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(image, null, area, paint);
    }

    private final class Renderer extends Thread {
        final long deadline;
        final int initial;
        final long start = SystemClock.elapsedRealtime();
        volatile long heartbeat = start;
        final DrawingPace requested;
        volatile DrawingPace pace;
        volatile boolean pending;

        Renderer(long deadline, int initial, DrawingPace requested) {
            super("PalmArtwork");
            this.deadline = deadline;
            this.initial = initial;
            this.requested = requested;
            pace = requested.adjust(initial, initial);
        }

        DrawingPace effectivePace() {
            return pace.atElapsed(SystemClock.elapsedRealtime() - start);
        }

        private boolean permitted() {
            long now = SystemClock.elapsedRealtime();
            return !isInterrupted() && now < deadline && now - heartbeat < HEARTBEAT_MS;
        }

        private void showFrame(FramePainter frame, DrawingPace active) {
            try {
                if (current != this || !permitted() || effectivePace() != active) return;
                if (image == null || image.getWidth() != frame.width) {
                    image = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888);
                }
                image.setPixels(frame.pixels, 0, frame.width, 0, 0, frame.width, frame.height);
                setVisibility(VISIBLE);
                invalidate();
            } finally {
                pending = false;
            }
        }

        // Releasing the painter on a downshift also releases its parallel workers.
        private void drawAt(DrawingPace active) throws InterruptedException, ExecutionException {
            try (FramePainter frame = new FramePainter(active == DrawingPace.DETAIL,
                    Runtime.getRuntime().availableProcessors())) {
                while (permitted() && effectivePace() == active) {
                    long slice = SystemClock.elapsedRealtimeNanos();
                    long until = slice + active.budgetMs * 1_000_000L;
                    if (!pending && frame.drawSlice((SystemClock.elapsedRealtime() - start) / 1000.0,
                            () -> permitted() && effectivePace() == active
                                && SystemClock.elapsedRealtimeNanos() < until)) {
                        pending = true;
                        if (!post(() -> showFrame(frame, active))) {
                            throw new IllegalStateException("Frame delivery failed");
                        }
                    }
                    long used = (SystemClock.elapsedRealtimeNanos() - slice) / 1_000_000L;
                    Thread.sleep(active.sleepMs(used));
                }
            }
        }

        @Override public void run() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                while (permitted()) drawAt(effectivePace());
            } catch (InterruptedException stopped) {
                return;
            } catch (RuntimeException | ExecutionException unavailable) {
                // A failed worker must also end the display session.
            }
            post(() -> {
                if (current == this && SystemClock.elapsedRealtime() < deadline) onFailure.run();
            });
        }
    }
}
