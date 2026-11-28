package com.epochiya.verse;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Message;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** One browser tab: a locked-down WebView plus the filtering, redirect shield and popup rules. */
@SuppressLint("SetJavaScriptEnabled")
final class Tab {
    interface Host {
        void onTabChanged(Tab tab);

        /** A page asked to open a window during a click: open it as a new tab. */
        WebView onNewTabRequested(Tab opener);

        /** A page tried to leave on its own; ask the user. */
        void onRedirectBlocked(Tab tab, String url, String reason);

        void onCloseRequested(Tab tab);

        /** A video (or any element) asked to go fullscreen; show {@code view} over everything. */
        void onFullscreen(View view, WebChromeClient.CustomViewCallback callback);

        /** The page left fullscreen on its own. */
        void onExitFullscreen();
    }

    private static final long GESTURE_WINDOW_MS = 1500;

    final WebView web;
    private final Context context;
    private final Prefs prefs;
    private final Blocker blocker;
    private final Host host;
    private final AtomicInteger blocked = new AtomicInteger();
    private volatile String pageHost;
    private String title = "New tab";
    private String url = "";
    private boolean home;
    private long lastUserAction;
    private Bitmap favicon;

    Tab(Context context, Prefs prefs, Host host) {
        this.context = context;
        this.prefs = prefs;
        this.host = host;
        this.blocker = Blocker.get(context);
        web = new WebView(context);
        web.setBackgroundColor(0xFF0F0F14);
        web.setFocusable(true);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        applySettings();
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((u, ua, cd, mime, len) ->
                host.onRedirectBlocked(this, u, "Verse doesn't download files. This page tried to start a download."));
    }

    void applySettings() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(prefs.on(Prefs.JAVASCRIPT));
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(prefs.textZoom());
        s.setSafeBrowsingEnabled(false); // it sends visited URLs to Google; Verse uses its own malware lists
        String ua = WebSettings.getDefaultUserAgent(context).replace("; wv", "");
        if (prefs.get(Prefs.SITE_MODE) == 0) {
            String chrome = ua.replaceAll(".*(Chrome/[\\d.]+).*", "$1");
            ua = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " + chrome + " Safari/537.36";
        }
        s.setUserAgentString(ua);
        CookieManager cookies = CookieManager.getInstance();
        int mode = prefs.get(Prefs.COOKIES);
        cookies.setAcceptCookie(mode != 1);
        cookies.setAcceptThirdPartyCookies(web, mode == 2);
    }

    // ---------- state ----------

    String title() {
        return home ? "New tab" : title;
    }

    String url() {
        return home ? "" : url;
    }

    boolean isHome() {
        return home;
    }

    int blockedCount() {
        return blocked.get();
    }

    String host() {
        return pageHost;
    }

    Bitmap favicon() {
        return favicon;
    }

    boolean shieldsOn() {
        return prefs.shieldsOn(pageHost);
    }

    /** Call on every key/click from the user, so navigations right after count as user-initiated. */
    void userAction() {
        lastUserAction = System.currentTimeMillis();
    }

    void load(String target) {
        home = false;
        userAction();
        web.loadUrl(target, privacyHeaders());
    }

    void showHome() {
        home = true;
        pageHost = null;
        blocked.set(0);
        title = "New tab";
        url = "";
        web.loadDataWithBaseURL(null, HomePage.html(prefs, blocker), "text/html", "utf-8", null);
        host.onTabChanged(this);
    }

    static Map<String, String> privacyHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("DNT", "1");
        h.put("Sec-GPC", "1");
        return h;
    }

    void destroy() {
        web.stopLoading();
        web.destroy();
    }

    private boolean recentlyActed() {
        return System.currentTimeMillis() - lastUserAction < GESTURE_WINDOW_MS;
    }

    // ---------- page loading ----------

    private final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                // intent:, market:, custom app schemes: classic way to hijack you into an app or store.
                host.onRedirectBlocked(Tab.this, uri.toString(), "This page tried to open another app.");
                return true;
            }
            String target = uri.getHost() == null ? "" : uri.getHost();
            if (!request.isForMainFrame()) return false;
            if (blocker.isMalicious(target)) {
                host.onRedirectBlocked(Tab.this, uri.toString(), "Known malware, phishing or scam site.");
                return true;
            }
            boolean shield = prefs.on(Prefs.REDIRECT_SHIELD) && shieldsOn();
            boolean userStarted = request.hasGesture() || recentlyActed();
            if (shield && !userStarted && pageHost != null && !Blocker.site(target).equals(Blocker.site(pageHost))
                    && !request.isRedirect()) {
                host.onRedirectBlocked(Tab.this, uri.toString(), "This page tried to send you to another site on its own.");
                return true;
            }
            if (shield && blocker.isBadDestination(target)) {
                host.onRedirectBlocked(Tab.this, uri.toString(), "Redirect to an ad or tracking site.");
                return true;
            }
            return false;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String h = uri.getHost();
            if (h == null) return null;
            String page = pageHost;
            if (!prefs.shieldsOn(page != null ? page : h)) return null;
            blocker.awaitReady();
            if (request.isForMainFrame()) {
                if (isYouTube(h) && "GET".equals(request.getMethod())) return youtubePage(request);
                return null;
            }
            int type = Blocker.requestType(uri.toString(), request.getRequestHeaders().get("Accept"));
            if (blocker.shouldBlock(uri.toString(), h, page, type)) {
                blocked.incrementAndGet();
                prefs.addBlocked(1);
                return empty();
            }
            return null;
        }

        @Override
        public void onPageStarted(WebView view, String u, Bitmap icon) {
            if (u != null && u.startsWith("http")) {
                home = false;
                url = u;
                Uri uri = Uri.parse(u);
                String newHost = uri.getHost();
                if (newHost != null && !newHost.equals(pageHost)) blocked.set(0);
                pageHost = newHost;
                favicon = icon;
                view.evaluateJavascript(Scripts.PRIVACY_SIGNALS, null);
                if (pageHost != null && isYouTube(pageHost) && shieldsOn()) view.evaluateJavascript(Scripts.YOUTUBE, null);
            }
            host.onTabChanged(Tab.this);
        }

        @Override
        public void onPageCommitVisible(WebView view, String u) {
            injectCosmetics(view);
        }

        @Override
        public void onPageFinished(WebView view, String u) {
            injectCosmetics(view);
            host.onTabChanged(Tab.this);
        }

        private void injectCosmetics(WebView view) {
            if (pageHost == null || home || !shieldsOn()) return;
            String css = blocker.cosmeticCss(pageHost.toLowerCase(Locale.ROOT), prefs.get(Prefs.COSMETIC) == 0);
            if (!css.isEmpty()) view.evaluateJavascript(Scripts.injectCss(css), null);
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override
        public void onReceivedTitle(WebView view, String t) {
            if (!home && t != null && !t.isEmpty()) title = t;
            host.onTabChanged(Tab.this);
        }

        @Override
        public void onReceivedIcon(WebView view, Bitmap icon) {
            favicon = icon;
            host.onTabChanged(Tab.this);
        }

        @Override
        public void onProgressChanged(WebView view, int progress) {
            host.onTabChanged(Tab.this);
        }

        /** Popups only open when you clicked something; everything else is blocked. */
        @Override
        public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture, Message resultMsg) {
            if (!userGesture && !recentlyActed()) return false;
            WebView child = host.onNewTabRequested(Tab.this);
            if (child == null) return false;
            WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
            transport.setWebView(child);
            resultMsg.sendToTarget();
            return true;
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            host.onFullscreen(view, callback);
        }

        @Override
        public void onHideCustomView() {
            host.onExitFullscreen();
        }

        @Override
        public void onCloseWindow(WebView window) {
            host.onCloseRequested(Tab.this);
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            request.deny(); // camera, microphone, MIDI, protected media IDs
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }

        /** Stops "alert loops" that scam pages use to trap you. */
        private int dialogs;

        @Override
        public boolean onJsAlert(WebView view, String u, String message, JsResult result) {
            if (++dialogs > 2) {
                result.cancel();
                return true;
            }
            return false;
        }

        @Override
        public boolean onJsConfirm(WebView view, String u, String message, JsResult result) {
            if (++dialogs > 2) {
                result.cancel();
                return true;
            }
            return false;
        }

        @Override
        public boolean onJsBeforeUnload(WebView view, String u, String message, JsResult result) {
            result.confirm(); // never let a page refuse to be left
            return true;
        }
    }

    // ---------- helpers ----------

    private static WebResourceResponse empty() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    private static boolean isYouTube(String host) {
        return host.equals("youtube.com") || host.endsWith(".youtube.com");
    }

    /**
     * Fetches a YouTube page ourselves so the ad-stripping script runs before YouTube's own scripts.
     * Cookies are bridged both ways so sign-in keeps working. Anything unexpected falls back to normal loading.
     */
    private WebResourceResponse youtubePage(WebResourceRequest request) {
        HttpURLConnection c = null;
        try {
            String target = request.getUrl().toString();
            c = (HttpURLConnection) new URL(target).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            for (Map.Entry<String, String> e : request.getRequestHeaders().entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
            }
            c.setRequestProperty("User-Agent", web.getSettings().getUserAgentString());
            c.setRequestProperty("DNT", "1");
            c.setRequestProperty("Sec-GPC", "1");
            CookieManager cm = CookieManager.getInstance();
            String cookie = cm.getCookie(target);
            if (cookie != null) c.setRequestProperty("Cookie", cookie);
            int code = c.getResponseCode();
            List<String> setCookies = c.getHeaderFields().get("Set-Cookie");
            if (setCookies != null) for (String sc : setCookies) cm.setCookie(target, sc);
            String type = c.getContentType();
            if (code != 200 || type == null || !type.toLowerCase(Locale.ROOT).contains("text/html")) {
                c.disconnect();
                return null;
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            }
            String html = buf.toString("UTF-8");
            String inject = "<script>" + Scripts.PRIVACY_SIGNALS + Scripts.YOUTUBE + "</script>";
            int head = html.toLowerCase(Locale.ROOT).indexOf("<head");
            int at = head < 0 ? 0 : html.indexOf('>', head) + 1;
            html = html.substring(0, at) + inject + html.substring(at);
            Map<String, String> headers = new HashMap<>();
            for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                String k = e.getKey();
                if (k == null || e.getValue().isEmpty()) continue;
                String lk = k.toLowerCase(Locale.ROOT);
                if (lk.startsWith("content-security-policy") || lk.equals("content-length") || lk.equals("content-encoding")
                        || lk.equals("set-cookie") || lk.equals("transfer-encoding") || lk.equals("content-type")) continue;
                headers.put(k, e.getValue().get(0));
            }
            return new WebResourceResponse("text/html", "utf-8", 200, "OK", headers,
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
