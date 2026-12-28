package cn.rq.warmpalm;

import android.app.Activity;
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
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

/** Offline UI. Only native-to-page updates are allowed. */
public final class MainActivity extends Activity {
    private static final String PAGE = "file:///android_asset/index.html";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView page;
    private boolean ready, visible;
    private Integer tenths, thermal;
    private Double cpu;
    private long cpuStart, timeStart;
    private ThermalWatch thermalWatch;

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent data) {
            readBattery(data);
            publish();
        }
    };

    private void readBattery(Intent data) {
        tenths = null;
        if (data == null || !data.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) return;
        int n = data.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        if (n >= -500 && n <= 1200) tenths = n;
    }

    private final Runnable sample = new Runnable() {
        @Override public void run() {
            if (!visible || !ready) return;
            long time = SystemClock.elapsedRealtime();
            long used = Process.getElapsedCpuTime();
            if (time > timeStart) {
                cpu = 100.0 * Math.max(0L, used - cpuStart) / (time - timeStart);
                publish();
            }
            cpuStart = used;
            timeStart = time;
            ui.postDelayed(this, 5000);
        }
    };

    private void startSample() {
        ui.removeCallbacks(sample);
        if (!visible || !ready) return;
        cpuStart = Process.getElapsedCpuTime();
        timeStart = SystemClock.elapsedRealtime();
        ui.postDelayed(sample, 5000);
    }

    private void publish() {
        if (!visible || !ready) return;
        String model = "aurora".equalsIgnoreCase(Build.DEVICE) ? "Xiaomi 14 Ultra" : Build.MODEL;
        page.evaluateJavascript("window.palmDevice(" + JSONObject.quote(model) + ","
                + tenths + "," + cpu + "," + thermal + ")", null);
    }

    // Isolate API 29-only classes so API 28 can load the activity.
    private final class ThermalWatch {
        final PowerManager manager = getSystemService(PowerManager.class);
        final PowerManager.OnThermalStatusChangedListener changed = level -> {
            thermal = level;
            publish();
        };

        void start() {
            thermal = manager.getCurrentThermalStatus();
            manager.addThermalStatusListener(changed);
        }
        void stop() { manager.removeThermalStatusListener(changed); }
    }

    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        FrameLayout frame = new FrameLayout(this);
        page = new WebView(this);
        frame.addView(page, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        page.setBackgroundColor(Color.rgb(250,248,243));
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
        page.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                return true;
            }
            @Override public void onPageFinished(WebView w, String url) {
                if (!PAGE.equals(url) || w != page) return;
                ready = true;
                publish();
                startSample();
            }
        });
        setContentView(frame);
        page.loadUrl(PAGE);
    }

    @Override protected void onResume() {
        super.onResume();
        page.onResume();
        visible = true;
        cpu = null;
        readBattery(registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        if (Build.VERSION.SDK_INT >= 29) {
            thermalWatch = new ThermalWatch();
            try {
                thermalWatch.start();
            } catch (RuntimeException unavailable) {
                thermalWatch = null;
                thermal = null;
            }
        }
        publish();
        startSample();
    }

    @Override protected void onPause() {
        visible = false;
        ui.removeCallbacks(sample);
        if (ready) page.evaluateJavascript("window.palmSuspend()", null);
        unregisterReceiver(battery);
        if (thermalWatch != null) {
            thermalWatch.stop();
            thermalWatch = null;
        }
        page.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        ready = false;
        if (page.getParent() instanceof FrameLayout) ((FrameLayout) page.getParent()).removeView(page);
        page.destroy();
        page = null;
        super.onDestroy();
    }
}
