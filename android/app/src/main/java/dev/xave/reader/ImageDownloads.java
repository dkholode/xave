package dev.xave.reader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Downloads a capture's images, and the clips of its GIFs, into a folder its save moves them in from, so it reads offline. */
final class ImageDownloads {
    private static final int MAX_IMAGES = 200;
    // Nearly every image is far smaller. A larger one waits for a second round, so it can't take room the others need.
    private static final int FIRST_ROUND_BYTES = 4 * 1024 * 1024;
    // X accepts GIFs of up to 15 MB, so any GIF shared there fits.
    static final int MAX_IMAGE_BYTES = 15 * 1024 * 1024;
    static final int MAX_TOTAL_BYTES = 32 * 1024 * 1024;
    private static final long TIME_LIMIT_SECONDS = 45;
    private static final int MAX_REDIRECTS = 5;

    /** A capture's image blocks. Pictures of quotes and asides come last, so they take neither the room nor the names the author's own had without them. */
    private static List<JSONObject> pictures(JSONObject doc) {
        JSONArray blocks = doc.optJSONArray("blocks");
        List<JSONObject> pictures = new ArrayList<>(), extras = new ArrayList<>();
        for (int i=0; blocks != null && i<blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || !"image".equals(block.optString("kind"))) continue;
            (block.optBoolean("ofQuote") || block.optBoolean("aside") ? extras : pictures).add(block);
        }
        pictures.addAll(extras);
        return pictures;
    }

    /**
     * Notes in each image block the name save gives it, without its extension. An image that before, an earlier capture of
     * the page, also has keeps its name there, which its highlight knows it by, and no other image takes a name from there.
     */
    static void plan(JSONObject doc, JSONObject before) throws org.json.JSONException {
        List<JSONObject> pictures = pictures(doc);
        Map<String, ArrayDeque<String>> names = new HashMap<>();
        for (JSONObject block : pictures(before)) {
            // A GIF whose still never saved shares the number of its clip.
            String name = ReaderDocument.imageFile(block.optString("file")) || !block.optString("stem").isEmpty() ? block.optString("file") : block.optString("clip");
            names.computeIfAbsent(ReaderDocument.imageKey(block), key -> new ArrayDeque<>())
                .add(ReaderDocument.imageFile(name) || ReaderDocument.clipFile(name) ? name.substring(0, name.indexOf('.')) : block.optString("stem"));
        }
        Set<String> taken = new HashSet<>();
        for (ArrayDeque<String> stems : names.values()) taken.addAll(stems);
        pictures = pictures.subList(0, Math.min(MAX_IMAGES, pictures.size()));
        Map<JSONObject, String> kept = new HashMap<>();
        // Those left on both sides pair by file name, when only one on each has it, since a site can sign an address anew.
        Map<String, List<JSONObject>> renewed = new HashMap<>();
        for (JSONObject block : pictures) {
            ArrayDeque<String> stems = names.get(ReaderDocument.imageKey(block));
            if (stems != null && !stems.isEmpty()) kept.put(block, stems.poll());
            else renewed.computeIfAbsent(ReaderDocument.fileName(block.optString("url")), key -> new ArrayList<>()).add(block);
        }
        Map<String, List<String>> left = new HashMap<>();
        names.forEach((address, stems) -> left.computeIfAbsent(ReaderDocument.fileName(address), key -> new ArrayList<>()).addAll(stems));
        renewed.forEach((file, blocks) -> {
            List<String> stems = left.get(file);
            if (!file.isEmpty() && blocks.size() == 1 && stems != null && stems.size() == 1) kept.put(blocks.get(0), stems.get(0));
        });
        int next = 0;
        for (JSONObject block : pictures) {
            String stem = kept.get(block);
            if (stem == null || !stem.matches("[0-9]{1,3}")) {
                while (taken.contains(String.valueOf(next))) next++;
                stem = String.valueOf(next++);
            }
            block.put("stem", stem);
        }
    }

    /**
     * Saves each image in the folder; image blocks then refer to it by file name, and a GIF's block refers to its
     * clip as well. Files over 4 MB download after all the others, with the room left. Images that fail stay without
     * a file and render as placeholders, and saving the same capture again downloads only those. Each fails with its name
     * noted, so a retry gives it the same. stored maps the files the save already has to their sizes, all of which count toward
     * the size limit; new files are written to into. cookies maps an image link to the cookie it may be sent; other links get none. Returns the names of the
     * files this call saved, all in into.
     */
    static List<String> save(JSONObject doc, Map<String, String> cookies, String userAgent, Map<String, Long> stored, File into,
                     BiConsumer<Integer, Integer> progress) {
        List<JSONObject> pictures = pictures(doc);
        int count = Math.min(MAX_IMAGES, pictures.size());
        Predicate<String> saved = stored::containsKey;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIME_LIMIT_SECONDS);
        AtomicLong total = new AtomicLong();
        // Every stored file counts once, including one a capture stopped by Android wrote before naming it.
        for (long size : stored.values()) total.addAndGet(size);
        // A restored save can name its files out of order, so a download never takes a name another image uses.
        HashMap<String, Integer> users = new HashMap<>();
        for (int n=0; n<pictures.size(); n++) {
            JSONObject block = pictures.get(n);
            for (String name : new String[]{block.optString("file"), block.optString("clip")}) {
                if (!ReaderDocument.imageFile(name) && !ReaderDocument.clipFile(name)) continue;
                String stem = name.substring(0, name.indexOf('.'));
                users.put(stem, users.getOrDefault(stem, n) == n ? n : -1);
            }
        }
        // The reader accepts names of up to three digits, so an image with none of those free stays missing.
        String[] stems = new String[count];
        for (int n=0; n<count; n++) {
            String stem = pictures.get(n).optString("stem");
            // A GIF whose still failed already uses its number for its clip.
            if (stem.matches("[0-9]{1,3}") && users.getOrDefault(stem, n) == n) { users.put(stem, n); stems[n] = stem; }
        }
        for (int n=0; n<count; n++) {
            String stem = stems[n] != null ? stems[n] : String.valueOf(n);
            for (int k=0; stem != null && users.getOrDefault(stem, n) != n; k++) stem = k < 1000 ? String.valueOf(k) : null;
            if (stem != null) users.put(stem, n);
            stems[n] = stem;
        }
        AtomicInteger done = new AtomicInteger();
        ArrayList<Download> downloads = new ArrayList<>();
        if (count > 0) into.mkdirs();
        // Clips are queued after every image and run as their own downloads, so a clip still running at the time
        // limit is cancelled without taking its already saved poster with it.
        for (String field : new String[]{"file", "clip"}) {
            for (int n=0; n<count; n++) {
                JSONObject block = pictures.get(n);
                if (stems[n] == null || ("file".equals(field) ? stored(block, "file", saved) : !block.has("video") || stored(block, "clip", saved))) continue;
                File base = new File(into, stems[n]);
                // Clips come from X's video host, which never gets the page's cookies.
                String link = "file".equals(field) ? block.optString("url") : block.optString("video");
                String cookie = "file".equals(field) ? cookies.get(link) : null;
                Function<String, String> extension = "file".equals(field) ? ReaderDocument::imageExtension : ReaderDocument::clipExtension;
                downloads.add(new Download(block, field, limit -> download(link, cookie, userAgent, base, stored, total, deadline, limit, extension)));
            }
        }
        ArrayList<String> written = new ArrayList<>();
        Runnable finished = () -> progress.accept(done.incrementAndGet(), downloads.size());
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Download> large = round(pool, downloads, FIRST_ROUND_BYTES, deadline, written, finished);
            round(pool, large, MAX_IMAGE_BYTES, deadline, written, finished);
        } catch (InterruptedException ignored) { }
        finally { pool.shutdownNow(); }
        for (int n=0; n<count; n++) {
            JSONObject block = pictures.get(n);
            block.remove("stem");
            try { if (stems[n] != null && !ReaderDocument.imageFile(block.optString("file"))) block.put("stem", stems[n]); } catch (org.json.JSONException ignored) { }
        }
        // An inline image is now a file or a placeholder, so its payload need not stay in the article.
        for (JSONObject block : pictures) if (block.optString("url").startsWith("data:")) block.remove("url");
        return written;
    }

    /** One file to fetch, the block that names it once saved, and that block's field for it. */
    private static final class Download {
        final JSONObject owner;
        final String field;
        final Fetch fetch;
        final AtomicBoolean reported = new AtomicBoolean();

        Download(JSONObject owner, String field, Fetch fetch) { this.owner = owner; this.field = field; this.fetch = fetch; }
    }

    private interface Fetch { String upTo(int limit) throws Exception; }

    /** A file larger than the round's limit, which a later round with a higher one can still save. */
    private static final class TooLarge extends Exception {
        TooLarge() { super("Resource exceeds size limit"); }
    }

    /**
     * Runs the downloads, each up to limit bytes, until the deadline, and names each saved file in its block. Returns
     * the downloads that were larger than limit, which it doesn't count as finished.
     */
    private static List<Download> round(ExecutorService pool, List<Download> downloads, int limit, long deadline,
                                        List<String> written, Runnable finished) throws InterruptedException {
        List<Download> large = new ArrayList<>();
        if (downloads.isEmpty()) return large;
        ArrayList<Callable<String>> tasks = new ArrayList<>();
        for (Download d : downloads) tasks.add(() -> {
            boolean again = false;
            try { return d.fetch.upTo(limit); }
            catch (TooLarge e) { again = limit < MAX_IMAGE_BYTES; throw e; }
            finally { if (!again && d.reported.compareAndSet(false, true)) finished.run(); }
        });
        List<Future<String>> results = pool.invokeAll(tasks, Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        for (int n=0; n<results.size(); n++) {
            Download d = downloads.get(n);
            try {
                String name = results.get(n).get();
                if (name != null) { d.owner.put(d.field, name); written.add(name); }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof TooLarge && limit < MAX_IMAGE_BYTES) { large.add(d); continue; }
            } catch (Exception ignored) { }
            // A download cancelled before it started never reported itself.
            if (d.reported.compareAndSet(false, true)) finished.run();
        }
        return large;
    }

    /**
     * Files a save is missing, pictures and GIF clips each counted, that saving again can still try: within the image
     * limit and with a web link. saved tells whether a stored file of that name exists.
     */
    static int retryable(JSONObject doc, Predicate<String> saved) {
        return missing(doc, saved).size();
    }

    /** The links of the files retryable counts. */
    static List<String> missing(JSONObject doc, Predicate<String> saved) {
        List<JSONObject> pictures = pictures(doc);
        List<String> missing = new ArrayList<>();
        for (JSONObject block : pictures.subList(0, Math.min(MAX_IMAGES, pictures.size()))) {
            if (!stored(block, "file", saved) && web(block.optString("url"))) missing.add(ReaderDocument.imageKey(block.optString("url")));
            if (block.has("video") && !stored(block, "clip", saved) && web(block.optString("video"))) missing.add(block.optString("video"));
        }
        return missing;
    }

    /** Whether each of the missing links was also missing before, a link that shows twice counting twice. */
    static boolean lacksOnly(List<String> missing, List<String> before) {
        List<String> left = new ArrayList<>(before);
        for (String link : missing) if (!left.remove(link)) return false;
        return true;
    }

    private static boolean stored(JSONObject block, String field, Predicate<String> saved) {
        String name = block.optString(field);
        return ("file".equals(field) ? ReaderDocument.imageFile(name) : ReaderDocument.clipFile(name)) && saved.test(name);
    }

    private static boolean web(String link) { return link.startsWith("https://") && ReaderDocument.webUrl(link); }

    /**
     * Returns the saved file name, which is the given base name plus the extension the type maps to. A file over limit
     * throws TooLarge.
     */
    private static String download(String link, String cookie, String userAgent, File base, Map<String, Long> stored,
                                   AtomicLong total, long deadline, int limit, Function<String, String> extensionFor) throws Exception {
        Matcher inline = Pattern.compile("data:(image/[a-z+]+);base64,([A-Za-z0-9+/=]+)").matcher(link);
        if (inline.matches()) {
            String encoded = inline.group(2);
            fits((encoded.length() - (encoded.endsWith("==") ? 2 : encoded.endsWith("=") ? 1 : 0)) * 6L / 8, limit);
            byte[] bytes = Base64.getDecoder().decode(encoded);
            String extension = extensionFor.apply(inline.group(1));
            if (extension == null) throw new Exception("Unsupported image format");
            return write(new ByteArrayInputStream(bytes), base, extension, stored, total, deadline, limit);
        }
        if (!ReaderDocument.webUrl(link) || !link.startsWith("https://")) throw new Exception("Unsupported image URL");
        HttpURLConnection connection = open(link, cookie, userAgent);
        try {
            // Followed here rather than by the connection, which would send the site's cookie on to another host.
            for (int hops = 0; connection.getResponseCode() / 100 == 3 && hops < MAX_REDIRECTS; hops++) {
                link = redirected(link, connection.getHeaderField("Location"));
                connection.disconnect();
                if (link == null) throw new Exception("Unsupported image redirect");
                connection = open(link, null, userAgent);
            }
            if (connection.getResponseCode() != 200) throw new Exception("Image HTTP error");
            String extension = extensionFor.apply(connection.getContentType());
            if (extension == null) throw new Exception("Unsupported image format");
            // A stated length over the limit fails before any of the file is read.
            fits(connection.getContentLengthLong(), limit);
            try (InputStream in = connection.getInputStream()) { return write(in, base, extension, stored, total, deadline, limit); }
        } finally { connection.disconnect(); }
    }

    private static HttpURLConnection open(String link, String cookie, String userAgent) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)new URL(link).openConnection();
        connection.setConnectTimeout(7000); connection.setReadTimeout(7000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", userAgent);
        if (cookie != null) connection.setRequestProperty("Cookie", cookie);
        return connection;
    }

    /** Where a redirect from link leads, or null unless that is a web link an image may load from. */
    static String redirected(String link, String location) {
        if (location == null) return null;
        try {
            String next = new URL(new URL(link), location.trim()).toString();
            return web(next) ? next : null;
        } catch (java.net.MalformedURLException e) { return null; }
    }

    /** Fails for a file over the image limit, and throws TooLarge for one only over this round's limit. */
    private static void fits(long size, int limit) throws Exception {
        if (size > MAX_IMAGE_BYTES) throw new Exception("Resource exceeds size limit");
        if (size > limit) throw new TooLarge();
    }

    /**
     * Streams the file to disk as it arrives, so a large one never sits in memory whole, then claims its room in the
     * save and moves it into place. A failure leaves neither the file nor its claim behind.
     */
    private static String write(InputStream in, File base, String extension, Map<String, Long> stored, AtomicLong total,
                                long deadline, int limit) throws Exception {
        File file = new File(base + "." + extension);
        File part = new File(base + "." + extension + ".part");
        // A stored file of the same name is a leftover no image names, which publishing moves this over, so this needs
        // only the room it adds. A smaller one frees none for other images, since the folder must stay within the limit
        // at every step of publishing.
        long credit = stored.getOrDefault(file.getName(), 0L);
        long added = -1;
        try {
            long size = 0;
            try (OutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[8192];
                for (int n; ; size += n) {
                    n = in.read(buffer);
                    if (Thread.interrupted() || System.nanoTime() > deadline) throw new Exception("Download stopped");
                    if (n == -1) break;
                    if (size + n > limit) throw new TooLarge();
                    // Stops early once the file can no longer fit, instead of finding out at the end.
                    if (size + n - credit > MAX_TOTAL_BYTES - total.get()) throw new Exception("Image limit");
                    out.write(buffer, 0, n);
                }
            }
            added = Math.max(0, size - credit);
            if (!reserve(total, added)) { added = -1; throw new Exception("Image limit"); }
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return file.getName();
        } catch (Exception e) {
            if (added >= 0) total.addAndGet(-added);
            part.delete();
            throw e;
        }
    }

    /**
     * Adds n to total only when the sum stays within the limit, and says whether it did, so an image too big for what is
     * left never uses up room a smaller one could still have.
     */
    private static boolean reserve(AtomicLong total, long n) {
        for (long sum = total.get(); sum + n <= MAX_TOTAL_BYTES; sum = total.get()) if (total.compareAndSet(sum, sum + n)) return true;
        return false;
    }

    /**
     * Reads at most limit bytes. The deadline, a System.nanoTime value, bounds a server that trickles bytes,
     * which the per-read timeout alone does not.
     */
    static byte[] readLimited(InputStream in, int limit, long deadline) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (out.size() + n > limit) throw new Exception("Resource exceeds size limit");
            if (Thread.interrupted() || System.nanoTime() > deadline) throw new Exception("Download stopped");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
