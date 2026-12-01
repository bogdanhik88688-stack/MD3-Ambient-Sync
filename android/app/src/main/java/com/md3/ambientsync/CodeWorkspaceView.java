package com.md3.ambientsync;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * Sandboxed HTML5 / CSS / JS Workspace Screen host synced from PC Code Studio.
 * Lazy-initializes WebView only when the page becomes visible to avoid ANR & RAM overhead.
 */
public final class CodeWorkspaceView extends FrameLayout {
    public interface BridgeHost {
        void onJsSetColor(String hex);
        void onJsOpenApp(String pkg);
        void onJsWakeAssistant();
        void onJsAskCommand(String text);
        void onJsTogglePcSpeaker();
        void onJsAdjustVolume(int delta);
    }

    private final Context ctx;
    private final String htmlCode;
    private final BridgeHost host;
    private final TextView placeholderView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WebView webView;
    private boolean pageLoaded = false;
    private boolean activated = false;
    private String lastJson = "";

    public CodeWorkspaceView(Context ctx, String title, String htmlCode, final BridgeHost host) {
        super(ctx);
        this.ctx = ctx;
        this.htmlCode = htmlCode;
        this.host = host;

        this.placeholderView = new TextView(ctx);
        placeholderView.setText("🧩 " + (title == null || title.isEmpty() ? "Код-экран" : title)
                + "\nНажмите для запуска HTML/CSS/JS виджета...");
        placeholderView.setTextColor(0xFFCFF6FF);
        placeholderView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        placeholderView.setGravity(Gravity.CENTER);
        placeholderView.setPadding(32, 32, 32, 32);
        placeholderView.setOnClickListener(v -> activate());
        addView(placeholderView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @SuppressLint("SetJavaScriptEnabled")
    public void activate() {
        if (activated) return;
        activated = true;
        try {
            this.webView = new WebView(ctx);
            webView.setBackgroundColor(Color.TRANSPARENT);
            webView.setVerticalScrollBarEnabled(false);
            webView.setHorizontalScrollBarEnabled(false);

            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(false);
            ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
            ws.setUseWideViewPort(false);
            ws.setGeolocationEnabled(false);
            ws.setBuiltInZoomControls(false);
            if (Build.VERSION.SDK_INT >= 26) {
                ws.setSafeBrowsingEnabled(false);
            }

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface public void setColor(final String hex) {
                    mainHandler.post(() -> { if (host != null) host.onJsSetColor(hex); });
                }
                @JavascriptInterface public void openApp(final String pkg) {
                    mainHandler.post(() -> { if (host != null) host.onJsOpenApp(pkg); });
                }
                @JavascriptInterface public void wakeAssistant() {
                    mainHandler.post(() -> { if (host != null) host.onJsWakeAssistant(); });
                }
                @JavascriptInterface public void askTextCommand(final String text) {
                    mainHandler.post(() -> { if (host != null) host.onJsAskCommand(text); });
                }
                @JavascriptInterface public void togglePcSpeaker() {
                    mainHandler.post(() -> { if (host != null) host.onJsTogglePcSpeaker(); });
                }
                @JavascriptInterface public void adjustVolume(final int delta) {
                    mainHandler.post(() -> { if (host != null) host.onJsAdjustVolume(delta); });
                }
            }, "AmbientSync");

            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    pageLoaded = true;
                    placeholderView.setVisibility(GONE);
                    if (!lastJson.isEmpty()) pushJsonNow(lastJson);
                }
            });

            addView(webView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            String safeHtml = (htmlCode == null || htmlCode.trim().isEmpty())
                    ? "<html><body style='color:#fff;font-family:sans-serif;padding:16px'>Пустой экран</body></html>"
                    : htmlCode;
            webView.loadDataWithBaseURL("http://localhost/", safeHtml, "text/html", "UTF-8", null);
        } catch (Throwable t) {
            placeholderView.setText("WebView недоступен: " + t.getMessage());
        }
    }

    public void setPageActive(boolean active) {
        if (!activated || webView == null) return;
        try {
            if (active) {
                webView.onResume();
                webView.resumeTimers();
            } else {
                webView.onPause();
                webView.pauseTimers();
            }
        } catch (Exception ignored) {}
    }

    public void pushLiveState(JSONObject state) {
        if (state == null) return;
        lastJson = state.toString();
        if (activated && pageLoaded) pushJsonNow(lastJson);
    }

    private void pushJsonNow(final String json) {
        mainHandler.post(() -> {
            if (webView != null) {
                webView.evaluateJavascript("if(window.onAmbientSyncData){window.onAmbientSyncData(" + json + ");}", null);
            }
        });
    }

    public void destroy() {
        activated = false;
        pageLoaded = false;
        if (webView != null) {
            try {
                webView.stopLoading();
                removeView(webView);
                webView.destroy();
                webView = null;
            } catch (Exception ignored) {}
        }
    }
}
