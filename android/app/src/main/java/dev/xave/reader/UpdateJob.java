package dev.xave.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.EditText;
import android.widget.Toast;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class UpdateJob extends JobService {
    private static final int ID = 32;
    private static final long PERIOD = 4 * 60 * 60 * 1000L;
    private static final String CHECKED = "checked-at";
    private static final String SEEN = "seen-posts:";
    private static final String VALIDATOR = "validator:";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean stopped;

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("subscriptions", MODE_PRIVATE);
    }

    static Set<String> urls(Context context, String key) {
        return new HashSet<>(prefs(context).getStringSet(key, Collections.emptySet()));
    }

    private static synchronized void change(Context context, String key, String value, boolean enable) {
        Set<String> values = urls(context, key);
        if (enable) values.add(value); else values.remove(value);
        prefs(context).edit().putStringSet(key, values).apply();
    }

    static void checked(Context context, String url) { change(context, "pending", url, false); }

    static void follow(Activity activity, String kind, String url) { follow(activity, kind, url, true); }

    /** With toggle false, an address that is already followed stays followed and keeps its seen-post history. */
    private static void follow(Activity activity, String kind, String url, boolean toggle) {
        String link = url.trim();
        if (!ReaderDocument.capturable(link)) { toast(activity, "Enter an https link."); return; }
        boolean enable = !toggle || !urls(activity, kind).contains(link);
        change(activity, kind, link, enable);
        if (!enable) {
            if ("feeds".equals(kind)) prefs(activity).edit().remove(SEEN + link).remove(VALIDATOR + link).apply();
            else checked(activity, link);
        }
        schedule(activity);
        if (enable) check(activity, link);
        else toast(activity, "Stopped following");
    }

    static void schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (urls(context, "feeds").isEmpty() && urls(context, "pages").isEmpty()) jobs.cancel(ID);
        else {
            JobInfo pending = jobs.getPendingJob(ID);
            // Jobs scheduled by older builds were not persisted, so replace them once to survive reboots.
            if (pending == null || !pending.isPersisted()) jobs.schedule(new JobInfo.Builder(ID, new ComponentName(context, UpdateJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(PERIOD).setPersisted(true).build());
        }
    }

    /** Checks what you follow when the last check is a period old, since some devices hold jobs back for days. */
    static void catchUp(Context context) {
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            if (!due(prefs(app).getLong(CHECKED, 0), System.currentTimeMillis())) return;
            if (urls(app, "feeds").isEmpty() && urls(app, "pages").isEmpty()) return;
            update(app, null);
            new android.os.Handler(app.getMainLooper()).post(() -> CaptureJob.schedule(app));
        });
    }

    /** A last check in the future means the clock was set back since. */
    static boolean due(long last, long now) { return last > now || now - last >= PERIOD; }

    static void manage(Activity activity) {
        List<String> feeds = new ArrayList<>(urls(activity, "feeds"));
        List<String> entries = new ArrayList<>(feeds);
        entries.addAll(urls(activity, "pages"));
        List<String> labels = new ArrayList<>();
        for (String url : entries) labels.add((labels.size() < feeds.size() ? "Feed · " : "Updates · ") + ReaderDocument.shortLink(url));
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("Following")
            .setPositiveButton("Add feed", (d,w) -> {
                EditText url = new EditText(activity);
                url.setHint("https://example.org/feed");
                new AlertDialog.Builder(activity).setTitle("Follow RSS or Atom").setView(url)
                    .setPositiveButton("Follow", (q,i) -> follow(activity, "feeds", url.getText().toString(), false))
                    .setNegativeButton("Cancel", null).show();
            }).setNegativeButton("Close", null);
        if (entries.isEmpty()) dialog.setMessage("Follow a feed for new posts or choose Follow updates in a saved article.");
        else dialog.setNeutralButton("Check now", (d,w) -> check(activity, null))
            .setItems(labels.toArray(new String[0]), (d,i) -> new AlertDialog.Builder(activity).setTitle("Stop following?")
                .setMessage(entries.get(i)).setNegativeButton("Cancel", null).setPositiveButton("Stop", (q,w) ->
                    follow(activity, i < feeds.size() ? "feeds" : "pages", entries.get(i))).show());
        dialog.show();
    }

    private static void check(Activity activity, String only) {
        Context app = activity.getApplicationContext();
        worker.execute(() -> {
            int failed = update(app, only);
            activity.runOnUiThread(() -> {
                CaptureJob.schedule(app);
                toast(app, failed > 0 ? "Couldn't read " + failed + " feed(s). Check the address and connection."
                    : "Checked subscriptions. Queued pages save when you leave Xave.");
            });
        });
    }

    private static void toast(Context context, String message) { Toast.makeText(context, message, Toast.LENGTH_LONG).show(); }

    @Override public boolean onStartJob(JobParameters params) {
        stopped = false;
        worker.execute(() -> {
            update(this, null);
            new android.os.Handler(getMainLooper()).post(() -> {
                if (!stopped) { CaptureJob.schedule(this); jobFinished(params, false); }
            });
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { stopped = true; return true; }

    /** Checks one followed address, or everything you follow when only is null. */
    private static int update(Context context, String only) {
        int failed = 0;
        Set<String> feeds = urls(context, "feeds"), pages = urls(context, "pages");
        if (only != null) {
            feeds.retainAll(Collections.singleton(only));
            pages.retainAll(Collections.singleton(only));
        }
        for (String url : pages) change(context, "pending", url, true);
        for (String feed : feeds) {
            try {
                List<String> posts = new ArrayList<>();
                boolean checked = !prefs(context).getString(SEEN + feed, "").isEmpty();
                String validator = fetch(feed, checked ? prefs(context).getString(VALIDATOR + feed, null) : null, posts);
                if (!posts.isEmpty() && !queueNew(context, feed, posts, validator)) failed++;
            } catch (Exception e) { failed++; }
        }
        // With every feed failing there was likely no connection, so the next opening tries again.
        // Checking one address must not put off checking the rest.
        if (only == null && (feeds.isEmpty() || failed < feeds.size()))
            prefs(context).edit().putLong(CHECKED, System.currentTimeMillis()).apply();
        return failed;
    }

    /**
     * Queues the feed's new posts and remembers them, unless the feed was unfollowed while it was fetched. Returns
     * whether every new post queued and was remembered.
     */
    private static synchronized boolean queueNew(Context context, String feed, List<String> posts, String validator) {
        if (!urls(context, "feeds").contains(feed)) return true;
        String stored = prefs(context).getString(SEEN + feed, "");
        List<String> seen = stored.isEmpty() ? Collections.emptyList() : Arrays.asList(stored.split("\n"));
        ShareQueue queue = new ShareQueue(context.getFilesDir());
        List<String> unqueued = new ArrayList<>();
        for (String post : Subscriptions.fresh(seen, posts)) {
            try { queue.add(post); } catch (Exception e) { unqueued.add(post); }
        }
        String remembered = String.join("\n", Subscriptions.remember(seen, posts, unqueued));
        return prefs(context).edit().putString(SEEN + feed, remembered)
            .putString(VALIDATOR + feed, Subscriptions.validator(validator, unqueued)).commit() && unqueued.isEmpty();
    }

    /**
     * Adds the feed's posts to the list, none if it hasn't changed since the validator from last time, and returns the
     * validator for next time: the request header to send, as name:value, or null.
     */
    static String fetch(String address, String validator, List<String> posts) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)new URL(address).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("Accept", "application/atom+xml, application/rss+xml, application/xml, text/xml");
        if (validator != null) {
            String[] header = validator.split(":", 2);
            connection.setRequestProperty(header[0], header[1]);
        }
        try {
            int status = connection.getResponseCode();
            if (status == 304) return validator;
            try (InputStream in = connection.getInputStream()) {
                posts.addAll(Subscriptions.entries(ImageDownloads.readLimited(in, 2 * 1024 * 1024, Long.MAX_VALUE),
                    connection.getURL().toString()));
            }
            if (posts.isEmpty()) throw new java.io.IOException();
            String etag = connection.getHeaderField("ETag"), modified = connection.getHeaderField("Last-Modified");
            String next = etag != null ? "If-None-Match:" + etag : "If-Modified-Since:" + modified;
            // Android refuses to send any other characters, which would fail every later check.
            return status == 200 && (etag != null || modified != null) && next.matches("[ -~]+") ? next : null;
        } finally { connection.disconnect(); }
    }
}
