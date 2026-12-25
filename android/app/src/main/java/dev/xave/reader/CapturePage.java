package dev.xave.reader;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

final class CapturePage {
    // A background run must see any captures the activity left in flight before it checks for duplicates.
    static final ExecutorService saves = Executors.newSingleThreadExecutor();

    // What evaluateJavascript hands back while capture.js is still drawing the page's figures.
    private static final String DRAWING = JSONObject.quote("{\"pending\":true}");
    // Not the view's own queue: a background capture's page is never attached to a window, so that queue never runs.
    private static final Handler main = new Handler(Looper.getMainLooper());

    /**
     * Runs the collector's capture, asking again while it draws the page's figures. capture.js gives up on them within
     * seconds, but the page can answer in its place, so past the deadline, or once the view has left the post, its last
     * answer goes to done as it is, which captured() reads as a failure: another page must not answer for this one.
     * live says whether the caller still owns view, since a destroyed WebView must not be touched; once it doesn't,
     * the capture ends without an answer, as the caller would ignore one.
     */
    static void capture(WebView view, BooleanSupplier live, String collector, ValueCallback<String> done) {
        capture(view, live, ReaderDocument.postKey(view.getUrl()), collector, done, SystemClock.uptimeMillis() + 10000, false);
    }

    /** again asks the collector to keep the figures it has drawn, which a new capture otherwise draws afresh. */
    private static void capture(WebView view, BooleanSupplier live, String post, String collector, ValueCallback<String> done, long deadline, boolean again) {
        view.evaluateJavascript(collector + "\nwindow.__xaveCollector.capture(" + again + ");", encoded -> {
            if (!DRAWING.equals(encoded) || SystemClock.uptimeMillis() >= deadline) { done.onReceiveValue(encoded); return; }
            main.postDelayed(() -> {
                if (!live.getAsBoolean()) return;
                if (post != null && post.equals(ReaderDocument.postKey(view.getUrl()))) capture(view, live, post, collector, done, deadline, true);
                else done.onReceiveValue(encoded);
            }, 200);
        });
    }

    /**
     * Scrolls a thread one screen on, unless capture.js holds it for posts still loading. While found says it can scroll
     * again soon, poll runs after a moment, not a second, so only the page's own loading takes time.
     */
    static void scroll(WebView view, JSONObject found, Handler ui, Runnable poll) {
        view.evaluateJavascript("window.__xaveCollector?.step()", null);
        if (!found.optBoolean("soon")) return;
        ui.removeCallbacks(poll);
        ui.postDelayed(poll, 250);
    }

    /** The collector's capture of page, ready to save, or an object holding only the "error" to show. */
    static JSONObject captured(String encoded, String page) {
        try {
            if (!ReaderDocument.capturedFrom(page, page)) return failure("Xave saves only secure (https) pages.");
            JSONObject doc = new JSONObject((String) new JSONTokener(encoded).nextValue());
            if (doc.has("error")) return failure(doc.getString("error"));
            doc.remove("linkedFrom");
            doc.remove("fromPosts");
            doc.put("title", ReaderDocument.savedTitle(doc));
            doc.put("schemaVersion", 2);
            doc.put("savedAt", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date()));
            doc.getJSONArray("blocks");
            if (!ReaderDocument.capturedFrom(page, doc.optString("source"))) return failure("The page changed. Reload it, then tap Capture.");
            return doc;
        } catch (Exception | StackOverflowError e) {
            return failure("Couldn't capture this page. Wait for it to load, then try again.");
        }
    }

    private static JSONObject failure(String message) {
        JSONObject failed = new JSONObject();
        try { failed.put("error", message); } catch (org.json.JSONException ignored) { }
        return failed;
    }

    /**
     * Cookies by image link, so each goes only to the link it was read for. Snapshot on the UI thread, only for
     * images on the page's own host. Never export them.
     */
    static Map<String, String> imageCookies(JSONArray blocks, String source) {
        HashMap<String, String> cookies = new HashMap<>();
        for (int i=0; blocks != null && i < blocks.length(); i++) {
            JSONObject b = blocks.optJSONObject(i);
            if (b == null || !"image".equals(b.optString("kind")) || !ReaderDocument.sameHost(source, b.optString("url"))) continue;
            String cookie = CookieManager.getInstance().getCookie(b.optString("url"));
            if (cookie != null) cookies.put(b.optString("url"), cookie);
        }
        return cookies;
    }

    /** Settings for a browser showing X: its scripts and sign-in, but no device files, insecure content, or third-party cookies. */
    static void configureOnline(WebView view) {
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false);
    }

    // Mobile YouTube has no transcript panel. Use the installed WebView's desktop layout for this video.
    static void desktopVideo(WebView view) {
        WebSettings settings = view.getSettings();
        settings.setUserAgentString(settings.getUserAgentString().replaceFirst("\\([^)]*Android[^)]*\\)", "(X11; Linux x86_64)")
            .replace(" Mobile Safari", " Safari").replace(" Version/4.0", ""));
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
    }

    /** A link can redirect to Substack's subscribe page in place of the post, as a shared link can, so the post loads instead. */
    static boolean loadPost(WebView view, WebResourceRequest request) {
        String link = request.getUrl().toString(), loadable = ReaderDocument.loadable(link);
        if (!request.isForMainFrame() || loadable.equals(link)) return false;
        view.loadUrl(loadable);
        return true;
    }
}
