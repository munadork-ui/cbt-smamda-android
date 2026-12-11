package id.sch.smamiftahulhudapurwodadi.cbt;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

public class MainActivity extends AppCompatActivity {

    private static final String CBT_URL = "https://cbt.smamiftahulhudapurwodadi.sch.id/";
    private static final String ALLOWED_HOST = "cbt.smamiftahulhudapurwodadi.sch.id";
    private static final String CUSTOM_USER_AGENT_TAG = " CBT-SMAMH-Android/1.0";

    // Ganti PIN Pengawas di bawah ini sesuai kebutuhan panitia ujian
    private static final String SUPERVISOR_PIN = "2026";
    private static final String PREFS_NAME = "cbt_security_prefs";
    private static final String KEY_ALARM_LOCKED = "alarm_locked";
    private static final String KEY_ALARM_REASON = "alarm_reason";

    private WebView webView;
    private ProgressBar progressBar;
    private LinearLayout errorLayout;

    private boolean isAdminMode = false;
    private boolean isExamMode = false;
    private boolean isInternalDialogOpen = false;
    private boolean isAlarmActive = false;

    private AudioManager audioManager;
    private MediaPlayer alarmMediaPlayer;
    private ToneGenerator fallbackToneGenerator;
    private AlertDialog alarmPinDialog;
    private final Handler alarmHandler = new Handler(Looper.getMainLooper());
    private int toneTickCounter = 0;

    private final Runnable volumeLockRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isAlarmActive) return;
            forceMaxAlarmVolume();

            // Cadangan bunyi sirine jika nada dering alarm bawaan HP kosong
            if (alarmMediaPlayer == null && fallbackToneGenerator != null) {
                if (toneTickCounter % 2 == 0) {
                    try {
                        fallbackToneGenerator.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 450);
                    } catch (Exception ignored) {}
                }
                toneTickCounter++;
            }
            alarmHandler.postDelayed(this, 250);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        // Jaga layar tetap menyala
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        setContentView(R.layout.activity_main);

        // Otomatis dorong & kecilkan WebView tepat di atas keyboard saat mengetik
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        View rootView = findViewById(R.id.rootContainer);
        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, windowInsets) -> {
            Insets systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            int bottomPadding = Math.max(systemBars.bottom, ime.bottom);
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, bottomPadding);
            return WindowInsetsCompat.CONSUMED;
        });

        webView = findViewById(R.id.cbtWebView);
        progressBar = findViewById(R.id.loadingProgress);
        errorLayout = findViewById(R.id.errorLayout);
        Button btnRetry = findViewById(R.id.btnRetry);

        // Bersihkan cache lama agar pembaruan cPanel langsung tampil
        webView.clearCache(true);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setUserAgentString(settings.getUserAgentString() + CUSTOM_USER_AGENT_TAG);

        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        // Jembatan JavaScript untuk komunikasi Web <-> Android
        webView.addJavascriptInterface(new CBTAndroidBridge(), "CBTAndroid");

        applyAdminMode(false);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if (host != null && host.equalsIgnoreCase(ALLOWED_HOST)) {
                    return false;
                }
                if (isAdminMode) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    } catch (Exception ignored) {}
                    return true;
                }
                Toast.makeText(MainActivity.this,
                        "Akses ditolak: Dilarang membuka halaman di luar portal CBT!",
                        Toast.LENGTH_SHORT).show();
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                errorLayout.setVisibility(View.GONE);
                progressBar.setVisibility(View.VISIBLE);

                if (url != null) {
                    if (url.contains("/admin/")) {
                        isExamMode = false;
                        applyAdminMode(true);
                    } else if (url.contains("/siswa/ujian.php")) {
                        isExamMode = true;
                        applyAdminMode(false);
                    } else if (url.contains("/siswa/") || url.endsWith("index.php")) {
                        isExamMode = false;
                        applyAdminMode(false);
                    }
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progressBar.setVisibility(View.GONE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    progressBar.setVisibility(View.GONE);
                    errorLayout.setVisibility(View.VISIBLE);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                isInternalDialogOpen = true;
                AlertDialog dialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Konfirmasi CBT")
                        .setMessage(message)
                        .setPositiveButton("Ya, Lanjutkan", (d, which) -> result.confirm())
                        .setNegativeButton("Batal", (d, which) -> result.cancel())
                        .setCancelable(false)
                        .create();
                dialog.setOnDismissListener(d -> isInternalDialogOpen = false);
                dialog.show();
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                isInternalDialogOpen = true;
                AlertDialog dialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Informasi CBT")
                        .setMessage(message)
                        .setPositiveButton("OK", (d, which) -> result.confirm())
                        .setCancelable(false)
                        .create();
                dialog.setOnDismissListener(d -> isInternalDialogOpen = false);
                dialog.show();
                return true;
            }
        });

        btnRetry.setOnClickListener(v -> {
            errorLayout.setVisibility(View.GONE);
            webView.loadUrl(CBT_URL);
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isAlarmActive) {
                    forceMaxAlarmVolume();
                    return;
                }
                webView.evaluateJavascript(
                        "(function(){ var s = document.getElementById('sidebar'); if (s && !s.classList.contains('-translate-x-full') && typeof closeSidebar === 'function') { closeSidebar(); return 'closed'; } return 'none'; })()",
                        value -> {
                            if (value != null && value.contains("closed")) {
                                return;
                            }
                            if (isAdminMode) {
                                if (webView.canGoBack()) {
                                    webView.goBack();
                                } else {
                                    finish();
                                }
                            } else if (isExamMode) {
                                isInternalDialogOpen = true;
                                AlertDialog warn = new AlertDialog.Builder(MainActivity.this)
                                        .setTitle("Tombol Kembali Dikunci")
                                        .setMessage("Anda sedang mengerjakan ujian. Selesaikan dan klik tombol Kumpulkan Ujian untuk keluar. Meninggalkan aplikasi akan membunyikan alarm pelanggaran!")
                                        .setPositiveButton("Lanjut Mengerjakan", null)
                                        .create();
                                warn.setOnDismissListener(d -> isInternalDialogOpen = false);
                                warn.show();
                            } else {
                                isInternalDialogOpen = true;
                                AlertDialog exitDlg = new AlertDialog.Builder(MainActivity.this)
                                        .setTitle("Keluar Aplikasi CBT?")
                                        .setMessage("Yakin ingin menutup aplikasi CBT SMA Miftahul Huda Purwodadi?")
                                        .setPositiveButton("Keluar", (dialog, which) -> finish())
                                        .setNegativeButton("Batal", null)
                                        .create();
                                exitDlg.setOnDismissListener(d -> isInternalDialogOpen = false);
                                exitDlg.show();
                            }
                        }
                );
            }
        });

        webView.loadUrl(CBT_URL);

        // Cek jika siswa menutup paksa aplikasi saat alarm sebelumnya belum dibuka oleh pengawas
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_ALARM_LOCKED, false)) {
            String savedReason = prefs.getString(KEY_ALARM_REASON, "Menutup paksa aplikasi saat pelanggaran ujian.");
            triggerCheatAlarm(savedReason);
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Terpicu saat siswa menekan tombol Home, Recent Apps, atau berpindah aplikasi
        if (isExamMode && !isAdminMode && !isAlarmActive) {
            triggerCheatAlarm("Keluar aplikasi / menekan tombol Home atau Recent Apps saat ujian.");
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Terpicu saat siswa menarik panel notifikasi atau membuka split-screen / floating window
        if (!hasFocus && isExamMode && !isAdminMode && !isInternalDialogOpen && !isAlarmActive) {
            triggerCheatAlarm("Membuka panel notifikasi, layar belah (split-screen), atau jendela lain.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isAlarmActive) {
            forceMaxAlarmVolume();
            if (alarmPinDialog == null || !alarmPinDialog.isShowing()) {
                SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                showSupervisorPinDialog(prefs.getString(KEY_ALARM_REASON, "Pelanggaran terdeteksi selama ujian."));
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Blokir tombol Volume Turun, Volume Naik, dan Mute selama alarm berbunyi
        if (isAlarmActive) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                    || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                    || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
                forceMaxAlarmVolume();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void forceMaxAlarmVolume() {
        if (audioManager == null) return;
        try {
            int maxAlarm = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarm, 0);
        } catch (Exception ignored) {}
    }

    private void triggerCheatAlarm(String reason) {
        if (isAdminMode) return;

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_ALARM_LOCKED, true)
                .putString(KEY_ALARM_REASON, reason)
                .apply();

        if (!isAlarmActive) {
            isAlarmActive = true;
            startAlarmSound();
            alarmHandler.removeCallbacks(volumeLockRunnable);
            alarmHandler.post(volumeLockRunnable);

            // Laporkan ke halaman web siswa agar poin pelanggaran tercatat di Live Monitoring
            if (webView != null) {
                String safeReason = reason.replace("'", "\\'");
                webView.evaluateJavascript(
                        "if (typeof window.onAndroidCheatDetected === 'function') { window.onAndroidCheatDetected('" + safeReason + "'); }",
                        null
                );
            }
        }

        showSupervisorPinDialog(reason);
    }

    private void startAlarmSound() {
        forceMaxAlarmVolume();
        stopAlarmSoundOnly();

        try {
            Uri alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (alarmUri == null) {
                alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            }
            if (alarmUri != null) {
                alarmMediaPlayer = new MediaPlayer();
                alarmMediaPlayer.setAudioAttributes(
                        new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                );
                alarmMediaPlayer.setDataSource(this, alarmUri);
                alarmMediaPlayer.setLooping(true);
                alarmMediaPlayer.prepare();
                alarmMediaPlayer.start();
            }
        } catch (Exception e) {
            alarmMediaPlayer = null;
        }

        try {
            fallbackToneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
        } catch (Exception ignored) {}
    }

    private void stopAlarmSoundOnly() {
        if (alarmMediaPlayer != null) {
            try {
                if (alarmMediaPlayer.isPlaying()) {
                    alarmMediaPlayer.stop();
                }
                alarmMediaPlayer.release();
            } catch (Exception ignored) {}
            alarmMediaPlayer = null;
        }
        if (fallbackToneGenerator != null) {
            try {
                fallbackToneGenerator.stopTone();
                fallbackToneGenerator.release();
            } catch (Exception ignored) {}
            fallbackToneGenerator = null;
        }
    }

    private void stopCheatAlarm() {
        isAlarmActive = false;
        alarmHandler.removeCallbacks(volumeLockRunnable);
        stopAlarmSoundOnly();

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_ALARM_LOCKED, false)
                .remove(KEY_ALARM_REASON)
                .apply();

        if (alarmPinDialog != null && alarmPinDialog.isShowing()) {
            isInternalDialogOpen = false;
            alarmPinDialog.dismiss();
        }
        Toast.makeText(this, "Alarm dimatikan oleh Pengawas Ujian.", Toast.LENGTH_SHORT).show();
    }

    private void showSupervisorPinDialog(String reason) {
        if (isFinishing() || isDestroyed()) return;
        if (alarmPinDialog != null && alarmPinDialog.isShowing()) return;

        isInternalDialogOpen = true;

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad / 2, pad, pad / 2);

        TextView tvReason = new TextView(this);
        tvReason.setText("Pelanggaran terdeteksi:\n• " + reason + "\n\nAlarm berbunyi maksimal dan tidak dapat dikecilkan. Panggil Pengawas Ujian untuk memasukkan PIN pembuka.");
        tvReason.setTextColor(Color.parseColor("#B91C1C"));
        tvReason.setTextSize(14f);
        container.addView(tvReason);

        final EditText inputPin = new EditText(this);
        inputPin.setHint("Masukkan PIN Pengawas");
        inputPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = (int) (14 * getResources().getDisplayMetrics().density);
        inputPin.setLayoutParams(lp);
        container.addView(inputPin);

        alarmPinDialog = new AlertDialog.Builder(this)
                .setTitle("🚨 ALARM PELANGGARAN UJIAN")
                .setView(container)
                .setCancelable(false)
                .setPositiveButton("Matikan Alarm", null)
                .create();

        alarmPinDialog.setOnShowListener(dialog -> {
            Button btnUnlock = alarmPinDialog.getButton(AlertDialog.BUTTON_POSITIVE);
            btnUnlock.setTextColor(Color.parseColor("#0D9488"));
            btnUnlock.setOnClickListener(v -> {
                String enteredPin = inputPin.getText().toString().trim();
                if (SUPERVISOR_PIN.equals(enteredPin)) {
                    stopCheatAlarm();
                } else {
                    inputPin.setError("PIN Pengawas salah!");
                    forceMaxAlarmVolume();
                }
            });
        });

        alarmPinDialog.setOnDismissListener(d -> isInternalDialogOpen = false);
        alarmPinDialog.show();
    }

    private void applyAdminMode(boolean admin) {
        this.isAdminMode = admin;
        if (admin) {
            if (isAlarmActive) {
                stopCheatAlarm();
            }
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            webView.setOnLongClickListener(null);
            webView.setLongClickable(true);
            webView.setHapticFeedbackEnabled(true);
        } else {
            getWindow().setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE
            );
            webView.setOnLongClickListener(v -> true);
            webView.setLongClickable(false);
            webView.setHapticFeedbackEnabled(false);
        }
        try {
            getWindowManager().updateViewLayout(getWindow().getDecorView(), getWindow().getAttributes());
        } catch (Exception ignored) {}
    }

    @Override
    protected void onDestroy() {
        alarmHandler.removeCallbacks(volumeLockRunnable);
        stopAlarmSoundOnly();
        super.onDestroy();
    }

    public class CBTAndroidBridge {
        @JavascriptInterface
        public void setAdminMode(boolean admin) {
            runOnUiThread(() -> applyAdminMode(admin));
        }

        @JavascriptInterface
        public void setExamMode(boolean exam) {
            runOnUiThread(() -> {
                isExamMode = exam;
                if (!exam && isAlarmActive && isAdminMode) {
                    stopCheatAlarm();
                }
            });
        }

        @JavascriptInterface
        public void triggerCheatAlarm(String reason) {
            runOnUiThread(() -> MainActivity.this.triggerCheatAlarm(
                    (reason != null && !reason.isEmpty()) ? reason : "Aktivitas mencurigakan terdeteksi saat ujian."
            ));
        }
    }
}
