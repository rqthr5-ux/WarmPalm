package cn.rq.warmpalm;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import org.json.JSONObject;

/** All display mutations and safety checks run on the activity's main thread. */
public final class MainActivity extends Activity {
    private static final String PAGE = "file:///android_asset/index.html";
    private static final int KEEP = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
    private static final int PERIOD_MS = 5000;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final DisplaySession session = new DisplaySession();
    private final int coreCount = configuredCores();
    private CpuBenchmark benchmark;
    private long nextBenchmark;
    private boolean overVoltage;
    private WebView page;
    private boolean ready, visible, unplugged, healthy, windowChanged;
    private Integer tenths, thermal;
    private int percent = -1;
    private Double cpu;
    private long cpuStart, timeStart;
    private ThermalWatch thermalWatch;
    private CpuBackdrop backdrop;
    private long runCpu, runTime;
    private boolean wasKept;
    private int resultNumber, selectedLimit, selectedMinutes;
    private String resultText = "";

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent data) {
            if (!visible) return;
            readBattery(data);
            evaluate();
        }
    };
    private final BroadcastReceiver interrupt = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent data) {
            if (Intent.ACTION_POWER_CONNECTED.equals(data.getAction())) {
                unplugged = false;
                stopDisplay("已接入电源");
            } else {
                stopDisplay("屏幕已关闭");
            }
        }
    };

    private void readBattery(Intent data) {
        tenths = null;
        unplugged = healthy = overVoltage = false;
        percent = -1;
        if (data == null || !data.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)) return;
        int n = data.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        if (n >= -500 && n <= 1200) tenths = n;
        unplugged = data.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) == 0
                && data.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_DISCHARGING;
        int health = data.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        healthy = health == BatteryManager.BATTERY_HEALTH_GOOD;
        overVoltage = health == BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE;
        int level = data.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = data.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
        if (scale > 0 && level >= 0 && level <= scale) percent = (int) (level * 100L / scale);
    }

    private void refreshSensors() {
        try {
            readBattery(registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        } catch (RuntimeException unavailable) {
            readBattery(null);
        }
        thermal = thermalWatch == null ? null : thermalWatch.read();
    }

    private final Runnable sample = new Runnable() {
        @Override public void run() {
            if (!visible || !ready) return;
            long time = SystemClock.elapsedRealtime();
            long used = Process.getElapsedCpuTime();
            if (time > timeStart) cpu = 100.0 * Math.max(0L, used - cpuStart) / (time - timeStart);
            cpuStart = used;
            timeStart = time;
            if (session.running()) refreshSensors();
            evaluate();
            ui.postDelayed(this, PERIOD_MS);
        }
    };

    private void startSample() {
        ui.removeCallbacks(sample);
        if (!visible || !ready) return;
        cpuStart = Process.getElapsedCpuTime();
        timeStart = SystemClock.elapsedRealtime();
        ui.postDelayed(sample, PERIOD_MS);
    }

    private boolean inFront() {
        return visible && ready && page != null && PAGE.equals(page.getUrl()) && hasWindowFocus()
            && !isInMultiWindowMode() && !isFinishing() && !isDestroyed()
            && getSystemService(PowerManager.class).isInteractive()
            && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private final Runnable deadline = () -> stopDisplay("计时结束");

    private void requestDisplay(int limit, int minutes, int rate) {
        if (active()) { publish(); return; }
        DrawingPace requested = DrawingPace.requested(rate);
        if (requested == null) {
            record("请选择有效的绘图档位");
            publish();
            return;
        }
        if (!inFront()) {
            record("请解锁并在前台全屏打开掌温");
            publish();
            return;
        }
        refreshSensors();
        String error = session.begin(SystemClock.elapsedRealtime(), limit, minutes,
                tenths, thermal, unplugged, healthy, percent);
        if (error != null) {
            record(error);
            publish();
            return;
        }
        selectedLimit = limit;
        selectedMinutes = minutes;
        runCpu = Process.getElapsedCpuTime();
        runTime = SystemClock.elapsedRealtime();
        try {
            keepScreen();
            long now = SystemClock.elapsedRealtime();
            long remaining = session.remainingMs(now);
            ui.postDelayed(deadline, remaining);
            backdrop.begin(now + remaining, tenths, requested);
        } catch (RuntimeException unavailable) {
            stopDisplay("CPU 绘图未能启动");
            return;
        }
        publish();
    }

    // The background CPU set can be smaller at cold start than the device's CPU count.
    // Normalize to the device. Thread placement and frequency remain under Android's control.
    private static int configuredCores() {
        long count = Os.sysconf(OsConstants._SC_NPROCESSORS_CONF);
        if (count > 0 && count <= Integer.MAX_VALUE) return (int) count;
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    private boolean testing() {
        return benchmark != null && benchmark.running();
    }

    private boolean active() {
        return session.running() || testing();
    }

    private void keepScreen() {
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        wasKept = (attrs.flags & KEEP) != 0;
        windowChanged = true;
        attrs.flags |= KEEP;
        getWindow().setAttributes(attrs);
    }

    private String benchmarkBlock() {
        if (overVoltage) return "系统报告电池过压，已暂停跑分";
        if (isInMultiWindowMode()) return "请全屏使用";
        return CpuBenchmark.blocked(tenths, thermal, unplugged, healthy, percent);
    }

    private long recovery() {
        return CpuBenchmark.recoveryLeft(SystemClock.elapsedRealtime(), nextBenchmark);
    }

    private void setRecovery(long until) {
        nextBenchmark = until;
        getPreferences(MODE_PRIVATE).edit().putLong("benchUntil", until).apply();
    }

    private void requestBenchmark() {
        if (active() || recovery() > 0) { publish(); return; }
        refreshSensors();
        if (!inFront() || benchmarkBlock() != null) { publish(); return; }
        benchmark = new CpuBenchmark(coreCount, tenths, Process.getElapsedCpuTime(),
                SystemClock::elapsedRealtime);
        try {
            keepScreen();
            setRecovery(benchmark.start + CpuBenchmark.DURATION_MS + CpuBenchmark.RECOVERY_MS);
            benchmark.begin();
        } catch (RuntimeException unavailable) {
            benchmark.stop("无法启动跑分");
        }
        if (testing()) {
            ui.postDelayed(benchSample, CpuBenchmark.SAMPLE_MS);
        } else {
            finishBenchmark();
        }
        publish();
    }

    private final Runnable benchSample = new Runnable() {
        @Override public void run() {
            if (!testing()) return;
            refreshSensors();
            evaluate();
            if (testing()) {
                long passed = SystemClock.elapsedRealtime() - benchmark.start;
                long delay = CpuBenchmark.SAMPLE_MS - passed % CpuBenchmark.SAMPLE_MS;
                ui.postDelayed(this, Math.min(delay, benchmark.remaining(SystemClock.elapsedRealtime())));
            }
        }
    };

    private void finishBenchmark() {
        restoreDisplay();
        setRecovery(SystemClock.elapsedRealtime() + CpuBenchmark.RECOVERY_MS);
    }

    private String benchmarkState() {
        String blocked = benchmarkBlock();
        CpuBenchmark b = benchmark;
        return "{active:" + testing() + ",cores:" + coreCount
            + ",workers:" + CpuBenchmark.threadsFor(coreCount)
            + ",duration:" + CpuBenchmark.DURATION_MS + ",rest:" + (testing() ? 0 : recovery())
            + ",blocked:" + JSONObject.quote(blocked == null ? "" : blocked)
            + (b == null ? "" : ",elapsed:" + b.elapsed() + ",complete:" + b.completed()
                + ",initial:" + b.initial + ",peak:" + b.peak()
                + ",samples:" + java.util.Arrays.toString(b.samples)
                + ",share:" + b.processShare() + ",rate:" + b.megapixels()
                + ",reason:" + JSONObject.quote(b.reason()))
            + "}";
    }

    private void restoreDisplay() {
        ui.removeCallbacks(benchSample);
        ui.removeCallbacks(deadline);
        if (!windowChanged) return;
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        backdrop.stop();
        if (!wasKept) attrs.flags &= ~KEEP;
        getWindow().setAttributes(attrs);
        windowChanged = false;
    }

    private void record(String text) {
        resultText = text;
        resultNumber++;
    }

    private void complete(String reason) {
        restoreDisplay();
        if (reason != null) {
            long elapsed = SystemClock.elapsedRealtime() - runTime;
            double used = Process.getElapsedCpuTime() - runCpu;
            String average = elapsed < 5000 ? "" : String.format(java.util.Locale.ROOT,
                    " · 主进程平均 CPU %.1f%%", Math.max(0, used) * 100.0 / elapsed);
            record(reason + " · " + session.summary() + average);
        }
    }

    private void stopDisplay(String reason) {
        if (testing()) {
            benchmark.stop(reason);
            finishBenchmark();
        } else {
            complete(session.end(reason));
        }
        publish();
    }

    private void evaluate() {
        if (testing()) {
            if (!inFront()) benchmark.stop("已离开前台");
            else if (overVoltage) benchmark.stop("系统报告电池过压");
            else benchmark.update(SystemClock.elapsedRealtime(), Process.getElapsedCpuTime(),
                    tenths, thermal, unplugged, healthy, percent);
            if (!testing()) finishBenchmark();
        } else if (session.running()) {
            String reason = inFront() ? session.update(SystemClock.elapsedRealtime(),
                tenths, thermal, unplugged, healthy, percent) : session.end("已离开前台");
            if (reason != null) complete(reason);
            else if (tenths != null) backdrop.renew(tenths);
        }
        publish();
    }

    private void publish() {
        if (!visible || !ready || page == null) return;
        String model = "aurora".equalsIgnoreCase(Build.DEVICE) ? "Xiaomi 14 Ultra" : Build.MODEL;
        String blocked = DisplaySession.blocked(DisplaySession.MAX_LIMIT_C,
                tenths, thermal, unplugged, healthy, percent);
        boolean active = session.running();
        if (overVoltage) blocked = "系统报告电池过压，已暂停微暖";
        if (blocked == null && isInMultiWindowMode()) blocked = "请全屏使用";
        String payload = "window.palmDevice(" + JSONObject.quote(model) + ","
            + tenths + "," + cpu + "," + thermal + ",{active:" + active
            + ",bench:" + benchmarkState()
            + ",reduced:" + backdrop.reduced()
            + ",limit:" + selectedLimit + ",minutes:" + selectedMinutes
            + ",left:" + session.remainingMs(SystemClock.elapsedRealtime())
            + ",summary:" + JSONObject.quote(active ? session.summary() : "")
            + ",blocked:" + JSONObject.quote(blocked == null ? "" : blocked)
            + ",seq:" + resultNumber + ",result:" + JSONObject.quote(resultText) + "})";
        page.evaluateJavascript(payload, null);
    }

    // Only the offline, bundled page is loaded. Native code owns all limits.
    private final class Controls {
        @JavascriptInterface public void begin(int limit, int minutes, int rate) {
            ui.post(() -> requestDisplay(limit, minutes, rate));
        }
        @JavascriptInterface public void benchmark() {
            ui.post(MainActivity.this::requestBenchmark);
        }
        @JavascriptInterface public void stop() {
            ui.post(() -> stopDisplay("已手动停止"));
        }
    }

    private final class ThermalWatch {
        final PowerManager manager = getSystemService(PowerManager.class);
        final PowerManager.OnThermalStatusChangedListener changed = level -> {
            if (thermalWatch != this || !visible) return;
            thermal = level;
            evaluate();
        };
        Integer read() {
            try { return manager.getCurrentThermalStatus(); }
            catch (RuntimeException unavailable) { return null; }
        }
        void start() {
            manager.addThermalStatusListener(changed);
            thermal = read();
        }
        void stop() {
            try { manager.removeThermalStatusListener(changed); }
            catch (RuntimeException unavailable) { thermal = null; }
        }
    }

    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        nextBenchmark = getPreferences(MODE_PRIVATE).getLong("benchUntil", 0);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.rgb(250,248,243));
        backdrop = new CpuBackdrop(this, () -> stopDisplay("状态更新中断，已停止绘图"));
        frame.addView(backdrop, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        page = new WebView(this);
        frame.addView(page, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        page.setBackgroundColor(Color.TRANSPARENT);
        page.setOverScrollMode(View.OVER_SCROLL_NEVER);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            frame.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets edges = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        WebSettings options = page.getSettings();
        options.setJavaScriptEnabled(true);
        options.setDomStorageEnabled(true);
        options.setAllowFileAccess(false);
        options.setAllowContentAccess(false);
        options.setAllowFileAccessFromFileURLs(false);
        options.setAllowUniversalAccessFromFileURLs(false);
        options.setBlockNetworkLoads(true);
        if (Build.VERSION.SDK_INT >= 29) options.setForceDark(WebSettings.FORCE_DARK_OFF);
        page.addJavascriptInterface(new Controls(), "Palm");
        page.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                return true;
            }
            @Override public void onPageStarted(WebView w, String url, android.graphics.Bitmap icon) {
                ready = false;
                stopDisplay("页面已关闭");
                if (!PAGE.equals(url)) w.stopLoading();
            }
            @Override public void onPageFinished(WebView w, String url) {
                if (!PAGE.equals(url) || w != page) return;
                ready = true;
                publish();
                startSample();
            }
            @Override public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail detail) {
                ready = false;
                stopDisplay("界面已关闭");
                releasePage();
                finish();
                return true;
            }
        });
        setContentView(frame);
        page.loadUrl(PAGE);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && active()) stopDisplay("窗口失去焦点");
    }

    @Override public void onMultiWindowModeChanged(boolean multi) {
        super.onMultiWindowModeChanged(multi);
        if (multi) stopDisplay("已进入分屏");
        else publish();
    }

    @Override protected void onResume() {
        super.onResume();
        if (page == null) return;
        page.onResume();
        visible = true;
        cpu = null;
        readBattery(registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        registerReceiver(interrupt, filter);
        thermal = null;
        if (Build.VERSION.SDK_INT >= 29) {
            thermalWatch = new ThermalWatch();
            try {
                thermalWatch.start();
            } catch (RuntimeException unavailable) {
                thermalWatch.stop();
                thermalWatch = null;
                thermal = null;
            }
        }
        publish();
        startSample();
    }

    @Override protected void onPause() {
        if (visible) {
            visible = false;
            stopDisplay("应用已离开前台");
            ui.removeCallbacks(sample);
            if (ready && page != null) page.evaluateJavascript("window.palmSuspend()", null);
            unregisterReceiver(battery);
            unregisterReceiver(interrupt);
            if (thermalWatch != null) {
                thermalWatch.stop();
                thermalWatch = null;
            }
            if (page != null) page.onPause();
        }
        super.onPause();
    }

    private void releasePage() {
        if (page == null) return;
        ready = false;
        if (page.getParent() instanceof FrameLayout) ((FrameLayout) page.getParent()).removeView(page);
        page.destroy();
        page = null;
    }

    @Override protected void onDestroy() {
        visible = false;
        restoreDisplay();
        ui.removeCallbacksAndMessages(null);
        releasePage();
        super.onDestroy();
    }
}
