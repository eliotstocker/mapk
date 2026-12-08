package com.example.droidbrowser;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

public class BrowserActivity extends Activity {
    private WebView webView;
    private EditText urlInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("DroidBrowser");
        setContentView(R.layout.activity_browser);

        urlInput = findViewById(R.id.urlInput);
        webView = findViewById(R.id.webView);
        Button btnBack = findViewById(R.id.btnBack);
        Button btnReload = findViewById(R.id.btnReload);
        Button btnGo = findViewById(R.id.btnGo);
        Button btnHome = findViewById(R.id.btnHome);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if(url != null && !url.startsWith("about:")) {
                    urlInput.setText(url);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if(url != null && !url.startsWith("about:")) {
                    urlInput.setText(url);
                }
            }
        });

        btnBack.setOnClickListener(v -> {
            if(webView.canGoBack()) {
                webView.goBack();
            } else {
                Toast.makeText(this, "No history to go back", Toast.LENGTH_SHORT).show();
            }
        });

        btnReload.setOnClickListener(v -> webView.reload());
        btnGo.setOnClickListener(v -> navigateToInput());
        btnHome.setOnClickListener(v -> loadStartPage());

        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if(event == null || event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                navigateToInput();
                return true;
            }
            return false;
        });

        loadStartPage();
    }

    private void navigateToInput() {
        String raw = urlInput.getText().toString().trim();
        if(raw.isEmpty()) {
            return;
        }
        if(!raw.startsWith("http://") && !raw.startsWith("https://")) {
            raw = "https://" + raw;
        }
        urlInput.setText(raw);
        webView.loadUrl(raw);
    }

    private void loadStartPage() {
        urlInput.setText("mapk://home");
        String html = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
            + "<style>"
            + "body{font-family:-apple-system,sans-serif;max-width:720px;margin:40px auto;padding:0 20px;color:#1e293b;background:#f8fafc;}"
            + ".card{background:#fff;border:1px solid #e2e8f0;border-radius:12px;padding:24px;box-shadow:0 2px 8px rgba(0,0,0,0.04);margin-bottom:20px;}"
            + "h1{margin-top:0;font-size:24px;color:#0f172a;}"
            + "button{background:#2563eb;color:#fff;border:none;border-radius:8px;padding:10px 16px;font-size:14px;cursor:pointer;margin-right:8px;margin-bottom:8px;}"
            + "button:hover{background:#1d4ed8;}"
            + ".secondary{background:#0f766e;}"
            + ".secondary:hover{background:#115e59;}"
            + "#output{margin-top:14px;padding:12px;background:#f1f5f9;border-radius:8px;font-family:monospace;font-size:13px;}"
            + "a{color:#2563eb;text-decoration:none;margin-right:16px;font-weight:500;}"
            + "</style></head><body>"
            + "<div class='card'>"
            + "<h1>DroidBrowser (WKWebView Bridge)</h1>"
            + "<p>This APK's <code>android.webkit.WebView</code> is powered by native macOS <b>WKWebView</b> via JNI.</p>"
            + "<button onclick=\"AndroidBridge.showToast('Hello from WKWebView JS!')\">Call Java Toast</button>"
            + "<button class='secondary' onclick=\"document.getElementById('output').textContent = AndroidBridge.getDeviceInfo()\">Read Java Device Info</button>"
            + "<div id='output'>Bridge output will appear here...</div>"
            + "</div>"
            + "<div class='card'><b>Test Live Websites:</b><br><br>"
            + "<a href='https://example.com'>example.com</a>"
            + "<a href='https://news.ycombinator.com'>Hacker News</a>"
            + "<a href='https://en.wikipedia.org'>Wikipedia</a>"
            + "</div>"
            + "</body></html>";
        webView.loadDataWithBaseURL("https://mapk.local/home", html, "text/html", "UTF-8", null);
    }

    public class AndroidBridge {
        @JavascriptInterface
        public void showToast(String message) {
            runOnUiThread(() -> Toast.makeText(BrowserActivity.this, message, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public String getDeviceInfo() {
            return "Model=" + Build.MODEL + " | Brand=" + Build.BRAND
                + " | Android=" + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")";
        }
    }
}
