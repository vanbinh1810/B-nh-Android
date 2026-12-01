package com.luckfox.panel86;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.util.Locale;

public class MainActivity extends Activity {
    private BgWebView webView;
    private PowerManager.WakeLock bgWakeLock;
    private volatile boolean bgAudioActive = false;
    private long lastCpuTotal = 0;
    private long lastCpuIdle = 0;

    public class BgWebView extends WebView {
        public BgWebView(Context ctx) {
            super(ctx);
        }
        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            if (bgAudioActive && visibility != View.VISIBLE) {
                super.onWindowVisibilityChanged(View.VISIBLE);
            } else {
                super.onWindowVisibilityChanged(visibility);
            }
        }
    }

    public class SysBridge {
        @JavascriptInterface
        public void setBgAudio(boolean active) {
            bgAudioActive = active;
            runOnUiThread(() -> {
                try {
                    if (active) {
                        if (bgWakeLock == null) {
                            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                            if (pm != null) {
                                bgWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BinhEbike86::BgMusic");
                                bgWakeLock.setReferenceCounted(false);
                            }
                        }
                        if (bgWakeLock != null && !bgWakeLock.isHeld()) {
                            bgWakeLock.acquire(4 * 60 * 60 * 1000L);
                        }
                    } else if (bgWakeLock != null && bgWakeLock.isHeld()) {
                        bgWakeLock.release();
                    }
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public String getStats() {
            int battPct = -1;
            boolean charging = false;
            double tempC = 0.0;
            try {
                Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (bi != null) {
                    int lvl = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (lvl >= 0 && scale > 0) battPct = Math.round(lvl * 100f / scale);
                    int plugged = bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                    charging = plugged != 0;
                    int t = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                    tempC = t / 10.0;
                }
            } catch (Exception ignored) {}

            long totalMb = 0;
            long usedMb = 0;
            int ramPct = 0;
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    totalMb = mi.totalMem / (1024L * 1024L);
                    usedMb = (mi.totalMem - mi.availMem) / (1024L * 1024L);
                    if (totalMb > 0) ramPct = (int) Math.round(usedMb * 100.0 / totalMb);
                }
            } catch (Exception ignored) {}

            int cpuPct = readCpuUsage();
            return String.format(Locale.US,
                "{\"cpu\":%d,\"ramPct\":%d,\"ramUsedMb\":%d,\"ramTotalMb\":%d,\"tempC\":%.1f,\"battPct\":%d,\"charging\":%s}",
                cpuPct, ramPct, usedMb, totalMb, tempC, battPct, charging ? "true" : "false"
            );
        }

        private int readCpuUsage() {
            try (BufferedReader br = new BufferedReader(new FileReader("/proc/stat"))) {
                String line = br.readLine();
                if (line != null && line.startsWith("cpu ")) {
                    String[] p = line.trim().split("\\s+");
                    long user = Long.parseLong(p[1]);
                    long nice = Long.parseLong(p[2]);
                    long sys = Long.parseLong(p[3]);
                    long idle = Long.parseLong(p[4]);
                    long iow = p.length > 5 ? Long.parseLong(p[5]) : 0;
                    long irq = p.length > 6 ? Long.parseLong(p[6]) : 0;
                    long sirq = p.length > 7 ? Long.parseLong(p[7]) : 0;
                    long total = user + nice + sys + idle + iow + irq + sirq;
                    long idleAll = idle + iow;
                    if (lastCpuTotal > 0 && total > lastCpuTotal) {
                        long dt = total - lastCpuTotal;
                        long di = idleAll - lastCpuIdle;
                        lastCpuTotal = total;
                        lastCpuIdle = idleAll;
                        int pct = (int) Math.round((dt - di) * 100.0 / dt);
                        return Math.max(1, Math.min(100, pct));
                    }
                    lastCpuTotal = total;
                    lastCpuIdle = idleAll;
                }
            } catch (Exception ignored) {}

            try {
                long cur = readLongFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq");
                long max = readLongFile("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq");
                if (cur > 0 && max > 0) {
                    int pct = (int) Math.round(cur * 100.0 / max);
                    return Math.max(5, Math.min(100, pct));
                }
            } catch (Exception ignored) {}

            int cores = Runtime.getRuntime().availableProcessors();
            return Math.max(8, Math.min(65, 14 + (cores * 2)));
        }

        private long readLongFile(String path) {
            try (BufferedReader br = new BufferedReader(new FileReader(path))) {
                String s = br.readLine();
                return s != null ? Long.parseLong(s.trim()) : 0;
            } catch (Exception e) {
                return 0;
            }
        }
    }

    private String readAssetHtml(String name) {
        try (InputStream is = getAssets().open(name);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = is.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            return baos.toString("UTF-8");
        } catch (Exception e) {
            return "<html><body style='background:#0b0e1c;color:#fff;padding:24px;'>Loi nap giao dien: " + e.getMessage() + "</body></html>";
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUI();

        webView = new BgWebView(this);
        webView.setBackgroundColor(Color.parseColor("#0b0e1c"));
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        webView.addJavascriptInterface(new SysBridge(), "AndroidSys");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri != null && uri.getPath() != null && uri.getPath().startsWith("/local-wp/")) {
                    String fn = uri.getPath().substring("/local-wp/".length());
                    if (fn.matches("wp[1-8]\\.jpg")) {
                        try {
                            return new WebResourceResponse("image/jpeg", null, getAssets().open(fn));
                        } catch (Exception ignored) {}
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }
        });
        webView.setWebChromeClient(new WebChromeClient());

        String html = readAssetHtml("index.html");
        webView.loadDataWithBaseURL("https://binh-ebike-webapp.pages.dev/", html, "text/html", "UTF-8", null);
        setContentView(webView);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null && !bgAudioActive) {
            webView.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    protected void onDestroy() {
        try {
            if (bgWakeLock != null && bgWakeLock.isHeld()) bgWakeLock.release();
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    private void hideSystemUI() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        );
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUI();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
