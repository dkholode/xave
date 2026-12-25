package dev.xave.reader;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.File;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.json.JSONObject;

/**
 * Saves links shared with "Xave later" while Xave is closed, as the library does when it opens: each loads in a page no
 * one sees and saves once capture.js finds it ready, and the Substack and blog posts an X post links to follow it and take
 * its place. It runs only with a network and never while Xave is on screen. A link it can't save waits for the library,
 * which lists why.
 */
public final class CaptureJob extends JobService {
    private static final int ID = 1;
    // For a page that stops answering its polls. One that answers meets AutoSave's own deadlines.
    private static final long ITEM_LIMIT_MS = 90000;
    private static boolean onScreen;
    private static final Object publishing = new Object();
    private static WeakReference<Run> running = new WeakReference<>(null);
    private Run current;

    enum Failure { RETRY, GIVE_UP, SKIP }

    private static final class Item {
        final String url;
        final boolean linked;
        Item(String url, boolean linked) { this.url = url; this.linked = linked; }
    }

    /**
     * Call with true as Xave comes to the front, which ends a run, since the library saves the queue itself then, and
     * with false as it leaves.
     */
    static void foreground(boolean active) {
        synchronized (publishing) { onScreen = active; }
        Run job = running.get();
        if (active && job != null) job.end(false);
    }

    /** Has the queue save in the background once there's a network, unless Xave is on screen. A run already under way reads the queue again before it ends. */
    static void schedule(Context context) {
        if (onScreen || running.get() != null) return;
        List<String> links;
        try { links = new ShareQueue(context.getFilesDir()).retryable(); } catch (Exception e) { return; }
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (links.isEmpty() && UpdateJob.urls(context, "pending").isEmpty()) { jobs.cancel(ID); return; }
        jobs.schedule(new JobInfo.Builder(ID, new ComponentName(context, CaptureJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }

    /**
     * What a capture that didn't save means for its link. A page that didn't load, or a site that's busy for now, is tried
     * again in a later run. A shared link that loaded with nothing to save waits for the library to list it, and most
     * links a post leads to aren't Substack or blog posts, so passing one over isn't worth a note.
     */
    static Failure failure(boolean linked, boolean loose, boolean opened, int status) {
        boolean busySite = busySite(status);
        if (loose && status >= 400) return busySite ? Failure.RETRY : linked ? Failure.SKIP : Failure.GIVE_UP;
        if (!opened) return Failure.RETRY;
        if (linked) return Failure.SKIP;
        // X shows its own error page when its data doesn't load, so only its status tells a busy X from a missing post.
        return busySite ? Failure.RETRY : Failure.GIVE_UP;
    }

    /** A site that's busy or down for now, so the link is tried again. */
    static boolean busySite(int status) { return status == 408 || status == 429 || status >= 500; }

    @Override public boolean onStartJob(JobParameters params) {
        if (onScreen || running.get() != null) return false;
        Run run = new Run();
        if (!run.start(params)) return false;
        current = run;
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Run run = current;
        if (run == null) return false;
        run.stop();
        return run.retryLeft() || !UpdateJob.urls(this, "pending").isEmpty();
    }

    // Android may reuse the service while callbacks from a stopped job are still arriving.
    private final class Run {
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private JobParameters params;
        private volatile boolean stopped;
        private WebView page;
        private String collector;
        private ShareQueue queue;
        private Map<String, File> stored;
        // Each saved item by its own source only, so a refresh never lands on an article that stands in for a post.
        private Map<String, File> sources;
        // Links this run has tried, so one that failed for now waits for the next run.
        private final Set<String> tried = new HashSet<>();
        private String shared;
        private File refreshing;
        // The post this run's link stored, which gives way to an article among its linked pages once they're tried, and
        // its link, which those articles keep. Null while refreshing or when the post was in the library before.
        private File post;
        private String postUrl;
        // The saved items this run's links led to, the only ones that can stand in for its post.
        private final List<File> linked = new ArrayList<>();
        private List<Item> items;
        private int at;
        // Set when the shared link or a page it links to didn't load, so the link stays queued for a later run.
        private boolean unloaded;
        private boolean busy;
        // Counts loads, so a late callback from the page before can't act on this one.
        private int loads;
        // The load whose page has started off t.co. A linked page can share its URL with the one before it, so only this tells
        // that it has opened.
        private int startedLoad;
        private String left;
        private int httpStatus;
        private AutoSave step;
        private long lastAnswer;

        boolean start(JobParameters params) {
            try (InputStream in = getAssets().open("capture.js")) {
                collector = new String(ImageDownloads.readLimited(in, 200000, Long.MAX_VALUE), StandardCharsets.UTF_8);
                page = new WebView(CaptureJob.this);
            } catch (Exception e) {
                return false;
            }
            this.params = params;
            running = new WeakReference<>(this);
            queue = new ShareQueue(getFilesDir());
            configure(page);
            File library = library(CaptureJob.this), staging = staging(CaptureJob.this);
            CapturePage.saves.execute(() -> {
                // What a run stopped mid-download left behind. Saves run one at a time here, so none is using it.
                clear(staging);
                Map<String, File> own = new HashMap<>();
                Map<String, File> keys = storedFiles(library, own);
                ui.post(() -> {
                    if (stopped) return;
                    stored = keys;
                    sources = own;
                    nextLink();
                });
            });
            return true;
        }

        /** Settings as for the capture screen: its scripts and sign-in, but no device files, insecure content, or third-party cookies. */
        private void configure(WebView view) {
            CapturePage.configureOnline(view);
            // Off screen it has no size, and a page with no height never scrolls a thread's next posts in.
            DisplayMetrics screen = getResources().getDisplayMetrics();
            view.measure(View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screen.heightPixels, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, screen.widthPixels, screen.heightPixels);
            // Xave pauses every WebView's timers as it leaves the screen, and resumes them as its pages need them.
            view.resumeTimers();
            view.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    String link = request.getUrl().toString();
                    if (!ReaderDocument.webUrl(link) || !link.startsWith("https://")) return true;
                    return CapturePage.loadPost(view, request);
                }
                @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    if (!"t.co".equalsIgnoreCase(Uri.parse(url).getHost())) startedLoad = loads;
                }
                @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request.isForMainFrame() && !busy && itsOwn(request)) forNow();
                }
                @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                    if (request.isForMainFrame() && itsOwn(request)) httpStatus = response.getStatusCode();
                }
                @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    // The page that took the renderer down counts a failed try, so it can't do so on every run.
                    if (view == page) {
                        page = null;
                        view.destroy();
                        try { if (shared != null) queue.failed(shared); } catch (Exception ignored) { }
                        end(retryLeft());
                    }
                    return true;
                }
            });
        }

        /**
         * Whether a main-frame load is the current item's own, rather than a late one from the page before. A link that
         * redirects counts any page but the one it left, such as a t.co link's X post.
         */
        private boolean itsOwn(WebResourceRequest request) {
            if (stopped || items == null || at >= items.size()) return false;
            Item item = items.get(at);
            String loaded = ReaderDocument.postKey(request.getUrl().toString());
            return redirects(item) ? !Objects.equals(loaded, ReaderDocument.postKey(left))
                : Objects.equals(loaded, ReaderDocument.postKey(item.url));
        }

        /** Starts the next queued link this run hasn't tried, or ends the run, to run again later if a link failed for now. */
        private void nextLink() {
            ui.removeCallbacks(poll);
            loads++;
            if (stopped) return;
            List<String> links;
            try { links = queue.retryable(); } catch (Exception e) { end(false); return; }
            links.removeAll(tried);
            refreshing = null;
            if (links.isEmpty()) {
                for (String url : UpdateJob.urls(CaptureJob.this, "pending")) {
                    File saved = sources.get(ReaderDocument.postKey(url));
                    if (saved == null) { UpdateJob.checked(CaptureJob.this, url); continue; }
                    // A stopped reader still serves its images from disk. Leave this refresh pending until it closes.
                    if (tried.contains(url) || MainActivity.hasOpenReader(saved)) continue;
                    refreshing = saved;
                    links.add(url);
                    break;
                }
            }
            if (links.isEmpty()) { end(retryLeft()); return; }
            shared = links.get(0);
            tried.add(shared);
            unloaded = false;
            at = 0;
            items = null;
            post = null;
            postUrl = null;
            linked.clear();
            String storedAs;
            try { storedAs = refreshing != null ? null : queue.storedAs(shared); } catch (Exception e) { storedAs = null; }
            File queued = storedAs == null ? null : new File(library(CaptureJob.this), storedAs);
            // An article that stands in for the post answers to its link too, so the post this link stored comes first.
            boolean ours = queued != null && queued.isFile();
            File saved = ours ? queued : stored.get(ReaderDocument.postKey(shared));
            if (saved == null || refreshing != null) {
                items = new ArrayList<>(Collections.singletonList(new Item(shared, false)));
                load();
                return;
            }
            // Saved by a run that stopped before the pages it links to, or already in the library: those pages follow.
            CapturePage.saves.execute(() -> {
                JSONObject doc;
                try { doc = new JSONObject(read(saved)); } catch (Exception e) { doc = null; }
                JSONObject found = doc;
                ui.post(() -> {
                    if (stopped) return;
                    if (found != null && ours) { post = saved; postUrl = found.optString("source"); }
                    items = found == null ? new ArrayList<>() : linkedItems(found);
                    load();
                });
            });
        }

        private void load() {
            ui.removeCallbacks(poll);
            busy = false;
            if (stopped) return;
            if (at >= items.size()) { linkDone(); return; }
            loads++;
            Item item = items.get(at);
            if (ReaderDocument.youtubeVideo(item.url) != null) { giveUp(); return; }
            if (LocalImport.isPdf(item.url)) {
                busy = true;
                CapturePage.saves.execute(() -> {
                    File file = null;
                    boolean unsavable = false;
                    try { file = LocalImport.remotePdf(CaptureJob.this, item.url); }
                    catch (LocalImport.Unsavable e) { unsavable = true; }
                    catch (Exception ignored) { }
                    File pdf = file;
                    boolean lasting = unsavable;
                    ui.post(() -> {
                        if (stopped) return;
                        if (pdf == null) { if (lasting) giveUp(); else forNow(); return; }
                        stored.put(ReaderDocument.postKey(item.url), pdf);
                        at++;
                        load();
                    });
                });
                return;
            }
            httpStatus = 0;
            left = page.getUrl();
            lastAnswer = SystemClock.uptimeMillis();
            step = new AutoSave(lastAnswer, true);
            page.loadUrl(ReaderDocument.loadable(items.get(at).url));
            ui.postDelayed(poll, 1000);
        }

        /**
         * The shared link leaves the queue once it and the pages it links to are done, or stays for a later run if one didn't
         * load. Once they're all tried, the post it stored gives way to an article among them.
         */
        private void linkDone() {
            File replaced = refreshing == null && !unloaded ? post : null;
            if (replaced == null) { finishLink(); return; }
            List<File> articles = new ArrayList<>(linked);
            CapturePage.saves.execute(() -> {
                boolean dropped = false;
                synchronized (DocumentFiles.changing) {
                    synchronized (publishing) {
                        if (stopped || onScreen) return;
                        // A stopped reader still serves its images from disk, so the post it shows stays.
                        try { if (!MainActivity.hasOpenReader(replaced)) dropped = DocumentFiles.dropReplaced(replaced, articles); } catch (Exception ignored) { }
                    }
                }
                if (dropped) MainActivity.readingPreferences(CaptureJob.this).edit().remove("position:" + replaced.getName())
                    .remove("updated:" + replaced.getName()).apply();
                ui.post(() -> { if (!stopped) finishLink(); });
            });
        }

        private void finishLink() {
            try {
                if (refreshing != null) UpdateJob.checked(CaptureJob.this, shared);
                else if (unloaded) queue.failed(shared); else queue.remove(Collections.singletonList(shared));
            } catch (Exception ignored) { }
            nextLink();
        }

        private void poll() {
            if (stopped) return;
            WebView view = page;
            int load = loads;
            Item item = items.get(at);
            if (SystemClock.uptimeMillis() > lastAnswer + ITEM_LIMIT_MS) { forNow(); return; }
            // A link to another X post isn't an article. Xave saves the posts you share, not the ones they link to.
            String url = view.getUrl();
            if (item.linked && !busy && opened(url) && ReaderDocument.xHost(Uri.parse(url).getHost())) { at++; load(); return; }
            if (!busy) view.evaluateJavascript(collector + "\nwindow.__xaveCollector.summary(" + System.currentTimeMillis() + ")", result -> {
                if (stopped || load != loads || busy) return;
                lastAnswer = SystemClock.uptimeMillis();
                JSONObject found;
                try { found = new JSONObject(result); } catch (Exception | StackOverflowError e) { found = new JSONObject(); }
                // Until the item's own page loads, the summary describes the page before it.
                boolean opened = redirects(item) ? opened(view.getUrl())
                    : Objects.equals(ReaderDocument.postKey(item.url), ReaderDocument.postKey(view.getUrl()));
                if (!opened) found = new JSONObject();
                AutoSave.Step next = step.next(found, SystemClock.uptimeMillis());
                if (next == AutoSave.Step.SCROLL) CapturePage.scroll(view, found, ui, poll);
                else if (next == AutoSave.Step.SAVE) capture(found, opened);
                // No one is there to sign in, so a paid post waits for the library, which says so.
                else if (next == AutoSave.Step.PAYWALL) giveUp();
            });
            ui.postDelayed(poll, 1000);
        }

        private boolean opened(String url) {
            return startedLoad == loads && url != null && !"t.co".equalsIgnoreCase(Uri.parse(url).getHost());
        }

        /** Whether an item can open on a page other than its link: a linked page, or a shared link off X, which can redirect. */
        private boolean redirects(Item item) {
            return item.linked || !ReaderDocument.xHost(Uri.parse(item.url).getHost());
        }

        /** found is the page's last summary, which tells a page that didn't load from one with nothing to save. */
        private void capture(JSONObject found, boolean opened) {
            busy = true;
            WebView view = page;
            int load = loads;
            Item item = items.get(at);
            String url = view.getUrl();
            String userAgent = view.getSettings().getUserAgentString();
            CapturePage.capture(view, () -> view == page, collector, encoded -> {
                if (stopped || load != loads) return;
                JSONObject doc = CapturePage.captured(encoded, url == null ? "" : url);
                String source = doc.optString("source"), key = ReaderDocument.postKey(source);
                boolean loose = redirects(item);
                int status = Math.max(found.optInt("httpStatus"), httpStatus);
                // A linked page that never replaced the one before it can't be told from that page, so it isn't captured.
                if (!doc.has("error") && (loose ? opened && !(item.linked && ReaderDocument.xHost(Uri.parse(source).getHost()))
                        : Objects.equals(key, ReaderDocument.postKey(item.url)))) {
                    // Two links can lead to one post, such as a shared t.co link and the post's own.
                    if (!item.linked && refreshing != null) {
                        if (!refreshing.equals(sources.get(key))) { giveUp(); return; }
                    } else if (stored.containsKey(key)) {
                        if (item.linked) {
                            linked.add(stored.get(key));
                            standIn(Collections.singletonList(stored.get(key)));
                            stored.put(ReaderDocument.postKey(item.url), stored.get(key));
                        }
                        at++; load(); return;
                    }
                    if (item.linked) {
                        try {
                            doc.put("linkedFrom", item.url);
                            if (post != null && ReaderDocument.article(doc.optString("source"))) ReaderDocument.addFromPost(doc, postUrl);
                        } catch (org.json.JSONException ignored) { }
                    }
                    save(doc, CapturePage.imageCookies(doc.optJSONArray("blocks"), source), userAgent, key, item);
                    return;
                }
                Failure failure = failure(item.linked, loose, opened, status);
                if (failure == Failure.RETRY) forNow();
                else if (failure == Failure.GIVE_UP) giveUp();
                else { at++; load(); }
            });
        }

        /** The page didn't load. A shared link stays queued for a later run, and its post's other links still load now. */
        private void forNow() {
            unloaded = true;
            if (items.get(at).linked) at++; else at = items.size();
            load();
        }

        /** Trying again wouldn't save the shared link, so it waits for the library. A linked page is passed over. */
        private void giveUp() {
            if (items.get(at).linked) { at++; load(); return; }
            if (refreshing != null) UpdateJob.checked(CaptureJob.this, shared);
            else try { queue.giveUp(shared); } catch (Exception ignored) { }
            nextLink();
        }

        private void save(JSONObject doc, Map<String, String> cookies, String userAgent, String key, Item item) {
            ui.removeCallbacks(poll);
            boolean update = refreshing != null && !item.linked;
            File file = update ? refreshing : new File(library(CaptureJob.this), UUID.randomUUID() + ".json");
            File staging = new File(staging(CaptureJob.this), UUID.randomUUID().toString());
            boolean replaceable = !item.linked && !update && !ReaderDocument.linkedPages(doc).isEmpty();
            CapturePage.saves.execute(() -> {
                if (stopped) return;
                // Noted before the post is written, since the job can stop before the note below would run.
                if (replaceable) try { queue.stored(shared, file); } catch (Exception ignored) { }
                boolean saved = store(doc, cookies, userAgent, file, staging, update);
                ui.post(() -> {
                    if (stopped) return;
                    if (!saved) { forNow(); return; }
                    stored.put(key, file);
                    // Another post's link to the same page then finds this article without loading it again.
                    if (item.linked) {
                        stored.put(ReaderDocument.postKey(item.url), file);
                        linked.add(file);
                    }
                    if (!item.linked) {
                        if (replaceable) {
                            post = file;
                            postUrl = doc.optString("source");
                        }
                        items.addAll(at + 1, linkedItems(doc));
                    }
                    at++;
                    load();
                });
            });
        }

        /**
         * Downloads doc's images and stores it with them, unless Xave has come to the front, whose library then saves the link
         * itself. The text isn't stored first, as on the capture screen: a run stopped mid-download leaves the link queued.
         */
        private boolean store(JSONObject doc, Map<String, String> cookies, String userAgent, File file, File staging, boolean update) {
            try {
                int change = -1;
                Set<String> kept = new HashSet<>();
                JSONObject old = null;
                if (update) {
                    old = new JSONObject(read(file));
                    change = Subscriptions.firstChange(old, doc);
                    if (change < 0) return true;
                    String before = Passages.text(old);
                    doc.put("change", change).put("previous", before.substring(Math.min(change, before.length()),
                        Math.min(before.length(), change + 500)));
                    if (old.has("linkedFrom")) doc.put("linkedFrom", old.getString("linkedFrom"));
                    if (old.has("fromPosts")) doc.put("fromPosts", old.getJSONArray("fromPosts"));
                }
                if (update) ImageDownloads.plan(doc, old);
                List<String> downloaded = ImageDownloads.save(doc, cookies, userAgent, Collections.emptyMap(), staging, (finished, count) -> { });
                if (update) {
                    File images = DocumentFiles.images(file);
                    downloaded = DocumentFiles.newNames(old, doc, staging, images, DocumentFiles.matchNames(old, doc, staging, images, downloaded));
                    long room = ImageDownloads.MAX_TOTAL_BYTES;
                    for (String name : downloaded) room -= new File(staging, name).length();
                    // An image that didn't download this time stays as it was saved.
                    Set<String> reused = DocumentFiles.keepImages(old, doc, images, room,
                        ImageDownloads.missing(doc, downloaded::contains).isEmpty());
                    if (reused == null) return false;
                    kept.addAll(reused);
                    kept.addAll(downloaded);
                    // An update that lacks an image the saved copy doesn't already lack waits for a later try.
                    if (!ImageDownloads.lacksOnly(ImageDownloads.missing(doc, kept::contains),
                        ImageDownloads.missing(old, name -> new File(images, name).isFile()))) return false;
                }
                staging.mkdirs();
                File article = new File(staging, file.getName());
                DocumentFiles.writeAtomic(article, doc.toString());
                DocumentFiles.writeSummary(article, doc);
                // The activity waits only for renames, never downloads, disk flushes, or a restore.
                synchronized (DocumentFiles.changing) {
                    synchronized (publishing) {
                        if (stopped || onScreen || update && !file.isFile()) return false;
                        File images = DocumentFiles.images(file);
                        for (String name : downloaded) {
                            images.mkdirs();
                            Files.move(new File(staging, name).toPath(), new File(images, name).toPath(), StandardCopyOption.REPLACE_EXISTING);
                        }
                        Files.move(article.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        Files.move(new File(article + ".meta").toPath(), new File(file + ".meta").toPath(), StandardCopyOption.REPLACE_EXISTING);
                        if (update) {
                            android.content.SharedPreferences prefs = MainActivity.readingPreferences(CaptureJob.this);
                            String position = "position:" + file.getName();
                            float start = change / (float)Math.max(1, Passages.text(doc).length());
                            prefs.edit().putFloat(position, Math.min(start, prefs.getFloat(position, 0)))
                                .putBoolean("updated:" + file.getName(), true).apply();
                            File[] stored = images.listFiles();
                            if (stored != null) for (File image : stored) if (!kept.contains(image.getName())) image.delete();
                        }
                        return true;
                    }
                }
            } catch (Exception e) {
                if (!update) try { DocumentFiles.delete(file); } catch (Exception ignored) { }
                return false;
            } finally {
                clear(staging);
                staging.delete();
            }
        }

        /** The items for the pages a post links to that the library doesn't have. Those it has stand in for this run's post. */
        private List<Item> linkedItems(JSONObject doc) {
            List<Item> linked = new ArrayList<>();
            List<File> saved = new ArrayList<>();
            for (String link : ReaderDocument.linkedPages(doc).keySet()) {
                File file = stored.get(ReaderDocument.postKey(link));
                if (file == null) linked.add(new Item(link, true)); else saved.add(file);
            }
            this.linked.addAll(saved);
            standIn(saved);
            return linked;
        }

        /** Has articles in the library stand in for this run's post, unless Xave has come to the front, which does it then. */
        private void standIn(List<File> articles) {
            if (post == null || articles.isEmpty()) return;
            String from = postUrl;
            CapturePage.saves.execute(() -> {
                synchronized (DocumentFiles.changing) {
                    synchronized (publishing) {
                        if (stopped || onScreen) return;
                        for (File article : articles) {
                            try {
                                if (ReaderDocument.article(DocumentFiles.summary(article).optString("source"))) DocumentFiles.addFromPost(article, from);
                            } catch (Exception ignored) { }
                        }
                    }
                }
            });
        }

        private boolean retryLeft() {
            try { return !new ShareQueue(getFilesDir()).retryable().isEmpty(); } catch (Exception e) { return true; }
        }

        private void end(boolean retry) {
            if (stopped) return;
            stop();
            jobFinished(params, retry);
        }

        private void stop() {
            stopped = true;
            current = null;
            if (running.get() == this) running = new WeakReference<>(null);
            ui.removeCallbacksAndMessages(null);
            if (page != null) {
                page.stopLoading();
                page.pauseTimers();
                page.destroy();
                page = null;
            }
        }
    }

    /**
     * The post keys each saved item answers to, with its file, read from the summaries the library keeps. sources gets each
     * item by its own source link only.
     */
    private static Map<String, File> storedFiles(File library, Map<String, File> sources) {
        Map<String, File> keys = new HashMap<>();
        File[] files = library.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return keys;
        for (File file : files) {
            try {
                JSONObject summary = DocumentFiles.summary(file);
                for (String key : ReaderDocument.keys(summary, true)) keys.put(key, file);
                String source = ReaderDocument.postKey(summary.optString("source"));
                if (source != null) sources.put(source, file);
            } catch (Exception ignored) { }
        }
        // A post still saved answers to its own link, ahead of an article that stands in for it.
        keys.putAll(sources);
        return keys;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static File library(Context context) {
        File dir = new File(context.getFilesDir(), "library");
        dir.mkdirs();
        return dir;
    }

    /** Apart from the capture screen's folder, which it empties as each save starts, so neither clears the other's downloads. */
    private static File staging(Context context) {
        return new File(context.getFilesDir(), "background");
    }

    private static void clear(File folder) {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            clear(file);
            file.delete();
        }
    }
}
