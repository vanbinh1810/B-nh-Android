package com.luckfox.panel86;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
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
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    private BgWebView webView;
    private SysBridge sysBridge;
    private PowerManager.WakeLock bgWakeLock;
    private volatile boolean bgAudioActive = false;
    private volatile boolean isResumed = false;
    private static final int REQ_VOICE_INPUT = 9001;
    private static final int REQ_AUDIO_PERM = 9002;

    private SpeechRecognizer wakeRecognizer;
    private volatile boolean wakeEnabled = false;
    private volatile boolean wakeListening = false;
    private final Handler wakeHandler = new Handler(Looper.getMainLooper());

    private long lastCpuTotal = 0;
    private long lastCpuIdle = 0;
    private long lastProcCpuMs = 0;
    private long lastWallMs = 0;

    private final Handler statsHandler = new Handler(Looper.getMainLooper());
    private final Runnable statsPushRunnable = new Runnable() {
        @Override
        public void run() {
            if (isResumed && webView != null && sysBridge != null) {
                pushStatsToJs();
                statsHandler.postDelayed(this, 4000);
            }
        }
    };

    private final Runnable restartWakeRunnable = new Runnable() {
        @Override
        public void run() {
            if (wakeEnabled && isResumed) {
                startWakeRecognizerInternal();
            }
        }
    };

    private void pushStatsToJs() {
        if (webView == null || sysBridge == null) return;
        try {
            String json = sysBridge.getStats();
            webView.evaluateJavascript("if(window.__onAndroidStats)window.__onAndroidStats(" + json + ");", null);
        } catch (Exception ignored) {}
    }

    private void notifyWakeStatus(boolean active, String msg) {
        if (webView == null) return;
        String esc = (msg == null ? "" : msg).replace("\\", "\\\\").replace("'", "\\'");
        webView.post(() -> webView.evaluateJavascript(
            "if(window.__onWakeStatus)window.__onWakeStatus(" + (active ? "true" : "false") + ",'" + esc + "');", null
        ));
    }

    private void startWakeRecognizerInternal() {
        if (!wakeEnabled || !isResumed) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{ Manifest.permission.RECORD_AUDIO }, REQ_AUDIO_PERM);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            wakeEnabled = false;
            notifyWakeStatus(false, "Máy chưa có dịch vụ nhận diện giọng nói Google");
            return;
        }
        try {
            if (wakeRecognizer == null) {
                wakeRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                wakeRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) { wakeListening = true; }
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() { wakeListening = false; }
                    @Override
                    public void onError(int error) {
                        wakeListening = false;
                        if (wakeEnabled && isResumed) {
                            long delay = (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 1800 : 1200;
                            wakeHandler.removeCallbacks(restartWakeRunnable);
                            wakeHandler.postDelayed(restartWakeRunnable, delay);
                        }
                    }
                    @Override
                    public void onResults(Bundle results) {
                        wakeListening = false;
                        ArrayList<String> matches = results != null ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                        if (matches != null && !matches.isEmpty() && webView != null) {
                            String text = matches.get(0);
                            String esc = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
                            webView.post(() -> webView.evaluateJavascript("if(window.__onWakeSpeech)window.__onWakeSpeech('" + esc + "',true);", null));
                        }
                        if (wakeEnabled && isResumed) {
                            wakeHandler.removeCallbacks(restartWakeRunnable);
                            wakeHandler.postDelayed(restartWakeRunnable, 900);
                        }
                    }
                    @Override
                    public void onPartialResults(Bundle partialResults) {
                        ArrayList<String> matches = partialResults != null ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                        if (matches != null && !matches.isEmpty() && webView != null) {
                            String text = matches.get(0);
                            String esc = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
                            webView.post(() -> webView.evaluateJavascript("if(window.__onWakeSpeech)window.__onWakeSpeech('" + esc + "',false);", null));
                        }
                    }
                    @Override public void onEvent(int eventType, Bundle params) {}
                });
            }
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN");
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "vi-VN");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500);
            wakeRecognizer.startListening(intent);
            notifyWakeStatus(true, "Đang lắng nghe từ khóa gọi trợ lý");
        } catch (Exception e) {
            wakeListening = false;
            wakeHandler.removeCallbacks(restartWakeRunnable);
            wakeHandler.postDelayed(restartWakeRunnable, 2000);
        }
    }

    private void stopWakeRecognizerInternal() {
        wakeHandler.removeCallbacks(restartWakeRunnable);
        wakeListening = false;
        if (wakeRecognizer != null) {
            try { wakeRecognizer.cancel(); } catch (Exception ignored) {}
            try { wakeRecognizer.destroy(); } catch (Exception ignored) {}
            wakeRecognizer = null;
        }
    }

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
        public void setWakeWordEnabled(boolean enabled) {
            wakeEnabled = enabled;
            runOnUiThread(() -> {
                if (enabled) {
                    startWakeRecognizerInternal();
                } else {
                    stopWakeRecognizerInternal();
                    notifyWakeStatus(false, "Đã tắt nghe gọi rảnh tay");
                }
            });
        }

        @JavascriptInterface
        public void pauseWakeWord(int ms) {
            if (!wakeEnabled) return;
            runOnUiThread(() -> {
                stopWakeRecognizerInternal();
                wakeHandler.removeCallbacks(restartWakeRunnable);
                wakeHandler.postDelayed(restartWakeRunnable, Math.max(800, ms));
            });
        }

        @JavascriptInterface
        public void startVoiceInput() {
            runOnUiThread(() -> {
                stopWakeRecognizerInternal();
                try {
                    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN");
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "vi-VN");
                    intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Nói lệnh: Mở nhạc, Đọc tổng hợp, Bật/Tắt đèn...");
                    startActivityForResult(intent, REQ_VOICE_INPUT);
                } catch (Exception e) {
                    if (webView != null) {
                        webView.evaluateJavascript("if(window.__onVoiceError)window.__onVoiceError('Máy chưa cài dịch vụ giọng nói Google');", null);
                    }
                }
            });
        }

        @JavascriptInterface
        public synchronized String getStats() {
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
                    int status = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    charging = (plugged != 0) || (status == BatteryManager.BATTERY_STATUS_CHARGING);
                    int t = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                    if (t > 0) tempC = t / 10.0;
                }
            } catch (Exception ignored) {}

            if (battPct < 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                try {
                    BatteryManager bm = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
                    if (bm != null) {
                        int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                        if (cap >= 0 && cap <= 100) battPct = cap;
                    }
                } catch (Exception ignored) {}
            }

            if (tempC <= 0.1) {
                tempC = readThermalTempC();
            }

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
                "{\"src\":\"android\",\"cpu\":%d,\"ramPct\":%d,\"ramUsedMb\":%d,\"ramTotalMb\":%d,\"tempC\":%.1f,\"battPct\":%d,\"charging\":%s}",
                cpuPct, ramPct, usedMb, totalMb, tempC, battPct, charging ? "true" : "false"
            );
        }

        private double readThermalTempC() {
            String[] paths = new String[] {
                "/sys/class/thermal/thermal_zone0/temp",
                "/sys/class/thermal/thermal_zone1/temp",
                "/sys/class/thermal/thermal_zone2/temp"
            };
            for (String p : paths) {
                long raw = readLongFile(p);
                if (raw > 0) {
                    double v = raw > 1000 ? (raw / 1000.0) : (raw > 100 ? (raw / 10.0) : (double) raw);
                    if (v >= 10.0 && v <= 95.0) return v;
                }
            }
            return 0.0;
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
                int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                int valid = 0;
                double sumPct = 0.0;
                for (int i = 0; i < Math.min(cores, 8); i++) {
                    long cur = readLongFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
                    long max = readLongFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
                    if (cur > 0 && max > 0) {
                        sumPct += (cur * 100.0 / max);
                        valid++;
                    }
                }
                if (valid > 0) {
                    int pct = (int) Math.round(sumPct / valid);
                    return Math.max(4, Math.min(100, pct));
                }
            } catch (Exception ignored) {}

            try (BufferedReader br = new BufferedReader(new FileReader("/proc/loadavg"))) {
                String line = br.readLine();
                if (line != null) {
                    String[] p = line.trim().split("\\s+");
                    if (p.length > 0) {
                        double load1 = Double.parseDouble(p[0]);
                        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                        int pct = (int) Math.round((load1 / cores) * 100.0);
                        return Math.max(5, Math.min(100, pct));
                    }
                }
            } catch (Exception ignored) {}

            try {
                long nowWall = SystemClock.elapsedRealtime();
                long nowProc = Process.getElapsedCpuTime();
                int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                if (lastWallMs > 0 && nowWall > lastWallMs) {
                    long dWall = nowWall - lastWallMs;
                    long dProc = Math.max(0, nowProc - lastProcCpuMs);
                    lastWallMs = nowWall;
                    lastProcCpuMs = nowProc;
                    int pct = (int) Math.round((dProc * 100.0) / (dWall * (double) cores));
                    return Math.max(4, Math.min(100, pct + 8));
                }
                lastWallMs = nowWall;
                lastProcCpuMs = nowProc;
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

        sysBridge = new SysBridge();
        webView.addJavascriptInterface(sysBridge, "AndroidSys");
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

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pushStatsToJs();
            }
        });
        webView.setWebChromeClient(new WebChromeClient());

        String html = readAssetHtml("index.html");
        webView.loadDataWithBaseURL("https://binh-ebike-webapp.pages.dev/", html, "text/html", "UTF-8", null);
        setContentView(webView);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (wakeEnabled && isResumed) startWakeRecognizerInternal();
            } else {
                wakeEnabled = false;
                notifyWakeStatus(false, "Cần cấp quyền Micro để nghe từ khóa rảnh tay");
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isResumed = false;
        statsHandler.removeCallbacks(statsPushRunnable);
        stopWakeRecognizerInternal();
        if (webView != null && !bgAudioActive) {
            webView.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isResumed = true;
        if (webView != null) {
            webView.onResume();
        }
        statsHandler.removeCallbacks(statsPushRunnable);
        statsHandler.postDelayed(statsPushRunnable, 1200);
        if (wakeEnabled) {
            wakeHandler.removeCallbacks(restartWakeRunnable);
            wakeHandler.postDelayed(restartWakeRunnable, 1000);
        }
    }

    @Override
    protected void onDestroy() {
        statsHandler.removeCallbacks(statsPushRunnable);
        stopWakeRecognizerInternal();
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
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_INPUT && resultCode == RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty() && webView != null) {
                String text = matches.get(0);
                String esc = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
                webView.post(() -> webView.evaluateJavascript("if(window.__onVoiceResult)window.__onVoiceResult('" + esc + "');", null));
            }
        }
        if (wakeEnabled && isResumed) {
            wakeHandler.removeCallbacks(restartWakeRunnable);
            wakeHandler.postDelayed(restartWakeRunnable, 1500);
        }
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
