package id.sch.smamiftahulhudapurwodadi.cbt;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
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
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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

    private WebView webView;
    private ProgressBar progressBar;
    private LinearLayout errorLayout;
    private boolean isAdminMode = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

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

        // Konfigurasi WebView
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

        // Jembatan JavaScript untuk deteksi tab/halaman Admin vs Siswa
        webView.addJavascriptInterface(new CBTAndroidBridge(), "CBTAndroid");

        // Awal membuka aplikasi (default tab Peserta Didik), aktifkan anti-cheat siswa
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
                        applyAdminMode(true);
                    } else if (url.contains("/siswa/")) {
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
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Konfirmasi CBT")
                        .setMessage(message)
                        .setPositiveButton("Ya, Lanjutkan", (dialog, which) -> result.confirm())
                        .setNegativeButton("Batal", (dialog, which) -> result.cancel())
                        .setCancelable(false)
                        .show();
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
                            } else {
                                new AlertDialog.Builder(MainActivity.this)
                                        .setTitle("Keluar Aplikasi CBT?")
                                        .setMessage("Jika Anda sedang mengerjakan ujian, keluar dari aplikasi akan tercatat sebagai pelanggaran. Yakin ingin keluar?")
                                        .setPositiveButton("Keluar", (dialog, which) -> finish())
                                        .setNegativeButton("Tetap di Ujian", null)
                                        .show();
                            }
                        }
                );
            }
        });

        webView.loadUrl(CBT_URL);
    }

    private void applyAdminMode(boolean admin) {
        this.isAdminMode = admin;
        if (admin) {
            // Izinkan screenshot, rekam layar, dan copy-paste untuk Guru / Admin
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            webView.setOnLongClickListener(null);
            webView.setLongClickable(true);
            webView.setHapticFeedbackEnabled(true);
        } else {
            // Kunci screenshot dan copy-paste khusus untuk Siswa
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

    public class CBTAndroidBridge {
        @JavascriptInterface
        public void setAdminMode(boolean admin) {
            runOnUiThread(() -> applyAdminMode(admin));
        }
    }
}
