package cn.rq.warmpalm;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;

/** CPU-drawn wallpaper. Only one limited, low-priority worker per running session. */
final class CpuBackdrop extends View {
    private static final int WIDTH = 360, HEIGHT = 720;
    private static final long HEARTBEAT_MS = 8500;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect area = new Rect();
    private final Bitmap image = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
    private final Runnable onFailure;
    private Renderer current;

    CpuBackdrop(Context context, Runnable onFailure) {
        super(context);
        this.onFailure = onFailure;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    void begin(long deadline, int initialTemp) {
        stop();
        current = new Renderer(deadline, initialTemp);
        current.start();
    }

    void renew(int tenths) {
        if (current == null) return;
        if (tenths - current.initial >= 10) current.throttled = true;
        current.heartbeat = SystemClock.elapsedRealtime();
    }

    void stop() {
        Renderer old = current;
        current = null;
        if (old != null) old.interrupt();
        setVisibility(INVISIBLE);
    }

    @Override protected void onDraw(Canvas canvas) {
        area.set(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(image, null, area, paint);
    }

    private final class Renderer extends Thread {
        final long deadline;
        final int initial;
        final int[] pixels = new int[WIDTH * HEIGHT];
        volatile long heartbeat = SystemClock.elapsedRealtime();
        volatile boolean pending, throttled;

        Renderer(long deadline, int initial) {
            super("PalmArtwork");
            this.deadline = deadline;
            this.initial = initial;
        }

        private boolean permitted(long now) {
            return !isInterrupted() && now < deadline && now - heartbeat < HEARTBEAT_MS;
        }

        private void showFrame() {
            if (current != this || SystemClock.elapsedRealtime() >= deadline) return;
            image.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT);
            setVisibility(VISIBLE);
            invalidate();
            pending = false;
        }

        @Override public void run() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                int row = 0;
                long start = SystemClock.elapsedRealtime();
                double seconds = 0;
                while (permitted(SystemClock.elapsedRealtime())) {
                    // Render at most one frame per slice. Slow frames continue in the next slice.
                    long slice = SystemClock.elapsedRealtimeNanos();
                    long budget = throttled ? 10_000_000L : 20_000_000L;
                    if (!pending) {
                        if (row == 0) seconds = (SystemClock.elapsedRealtime() - start) / 1000.0;
                        while (permitted(SystemClock.elapsedRealtime())
                                && SystemClock.elapsedRealtimeNanos() - slice < budget) {
                            AmberField.drawRow(pixels, WIDTH, HEIGHT, row, seconds);
                            if (++row == HEIGHT) {
                                row = 0;
                                pending = true;
                                post(this::showFrame);
                                break;
                            }
                        }
                    }
                    // No catch-up after a stall. Always yield at least 80% of a 100 ms period.
                    long used = (SystemClock.elapsedRealtimeNanos() - slice) / 1_000_000L;
                    Thread.sleep(Math.max(throttled ? 90L : 80L, 100L - used));
                }
            } catch (InterruptedException stopped) {
                return;
            } catch (RuntimeException unavailable) {
                // The window and the remaining session must also end if drawing failed.
            }
            post(() -> {
                if (current == this && SystemClock.elapsedRealtime() < deadline) onFailure.run();
            });
        }
    }
}
