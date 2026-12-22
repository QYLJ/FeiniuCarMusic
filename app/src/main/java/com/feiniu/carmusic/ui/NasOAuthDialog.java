package com.feiniu.carmusic.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.CookieSyncManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.feiniu.carmusic.R;
import com.feiniu.carmusic.data.FnApiClient;

import java.util.concurrent.atomic.AtomicBoolean;

/** Displays the fnOS /signin OAuth page in a landscape dialog and captures the callback code. */
final class NasOAuthDialog {
    interface Callback {
        void onAuthorized(String code);
        void onError(String message);
    }

    private Dialog dialog;
    private WebView webView;

    @SuppressLint("SetJavaScriptEnabled")
    void show(final Activity activity, final FnApiClient.NasOAuthRequest oauth, final Callback callback) {
        dismiss();
        final WebView createdWebView;
        try {
            createdWebView = new WebView(activity);
        } catch (Throwable unavailable) {
            callback.onError("当前车机系统缺少可用的 WebView 组件，请使用音乐账号密码登录");
            return;
        }

        float density = activity.getResources().getDisplayMetrics().density;
        final Dialog hostDialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        hostDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(activity.getResources().getColor(R.color.background));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int padH = Math.round(14 * density);
        int padV = Math.round(8 * density);
        header.setPadding(padH, padV, padH, padV);
        header.setBackgroundColor(activity.getResources().getColor(R.color.surface));

        final TextView title = new TextView(activity);
        title.setText("飞牛 NAS 账号授权登录 · 正在加载登录页…");
        title.setTextColor(activity.getResources().getColor(R.color.text_primary));
        UiAppearance.textSize(title, 15);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Button close = new Button(activity);
        close.setText("关闭");
        close.setBackgroundResource(R.drawable.bg_button);
        close.setTextColor(activity.getResources().getColor(R.color.text_primary));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismiss();
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(36 * density)));
        container.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        createdWebView.setFocusable(true);
        createdWebView.setFocusableInTouchMode(true);
        WebSettings settings = createdWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSavePassword(false);

        syncRelayCookies(activity, oauth);
        final AtomicBoolean handled = new AtomicBoolean(false);
        createdWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return intercept(oauth, url, handled, callback);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (!intercept(oauth, url, handled, callback)) {
                    title.setText("飞牛 NAS 账号授权登录");
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
                handler.cancel();
                if (!handled.get()) {
                    dismiss();
                    callback.onError("车机 WebView 校验证书失败，请校准车机日期时间或改用音乐账号密码登录");
                }
            }
        });

        container.addView(createdWebView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        hostDialog.setContentView(container);
        Window window = hostDialog.getWindow();
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        hostDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                cleanupWebView();
            }
        });
        dialog = hostDialog;
        webView = createdWebView;
        hostDialog.show();
        createdWebView.requestFocus();
        createdWebView.loadUrl(oauth.authorizeUrl);
    }

    private boolean intercept(FnApiClient.NasOAuthRequest oauth, String url,
                              AtomicBoolean handled, Callback callback) {
        String code = FnApiClient.extractOAuthCode(oauth.callbackUrl, url);
        if (code == null) return false;
        if (!handled.compareAndSet(false, true)) return true;
        dismiss();
        callback.onAuthorized(code);
        return true;
    }

    private static void syncRelayCookies(Activity activity, FnApiClient.NasOAuthRequest oauth) {
        if (oauth.relayCookies.length() == 0) return;
        try {
            if (Build.VERSION.SDK_INT < 21) CookieSyncManager.createInstance(activity);
            CookieManager manager = CookieManager.getInstance();
            manager.setAcceptCookie(true);
            String[] pairs = oauth.relayCookies.split(";");
            for (int i = 0; i < pairs.length; i++) {
                String pair = pairs[i].trim();
                if (pair.length() == 0 || pair.startsWith("music-token=")) continue;
                String attributes = oauth.relayOrigin.startsWith("https://") ? "; Path=/; Secure" : "; Path=/";
                manager.setCookie(oauth.relayOrigin, pair + attributes + "; HttpOnly");
            }
            if (Build.VERSION.SDK_INT < 21) CookieSyncManager.getInstance().sync();
        } catch (Throwable ignored) { }
    }

    void dismiss() {
        Dialog active = dialog;
        dialog = null;
        if (active != null) {
            try { if (active.isShowing()) active.dismiss(); } catch (Exception ignored) { }
        }
        cleanupWebView();
    }

    private void cleanupWebView() {
        WebView view = webView;
        webView = null;
        if (view != null) {
            try {
                view.stopLoading();
                if (view.getParent() instanceof ViewGroup) {
                    ((ViewGroup) view.getParent()).removeView(view);
                }
                view.destroy();
            } catch (Throwable ignored) { }
        }
    }
}
