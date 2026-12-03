package dev.xave.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Downloads a capture's images, and the clips of its GIFs, into its images folder so it reads offline. */
final class ImageDownloads {
    private static final int MAX_IMAGES = 40;
    static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_TOTAL_BYTES = 16 * 1024 * 1024;
    private static final long TIME_LIMIT_SECONDS = 45;

    /**
     * Saves each image in the folder; image blocks then refer to it by file name, and a GIF's block refers to its
     * clip as well. Images that fail stay without a file and render as placeholders, and saving the same capture
     * again downloads only those. Saved files are read from images and new ones written to into, which is the same
     * folder unless the caller stages them. cookies maps an image link to the cookie it may be sent; other links get none.
     */
    static void save(JSONObject doc, Map<String, String> cookies, String userAgent, File images, File into,
                     BiConsumer<Integer, Integer> progress) {
        JSONArray blocks = doc.optJSONArray("blocks");
        ArrayList<Integer> pictures = new ArrayList<>();
        for (int i=0; i<blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && "image".equals(block.optString("kind"))) pictures.add(i);
        }
        int count = Math.min(MAX_IMAGES, pictures.size());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIME_LIMIT_SECONDS);
        AtomicLong total = new AtomicLong();
        for (int i : pictures) {
            JSONObject block = blocks.optJSONObject(i);
            if (ReaderDocument.imageFile(block.optString("file"))) total.addAndGet(new File(images, block.optString("file")).length());
            if (ReaderDocument.clipFile(block.optString("clip"))) total.addAndGet(new File(images, block.optString("clip")).length());
        }
        AtomicInteger done = new AtomicInteger();
        ArrayList<Callable<String>> downloads = new ArrayList<>();
        ArrayList<JSONObject> owners = new ArrayList<>();
        ArrayList<String> fields = new ArrayList<>();
        if (count > 0) into.mkdirs();
        // Clips are queued after every image and run as their own downloads, so a clip still running at the time
        // limit is cancelled without taking its already saved poster with it.
        for (String field : new String[]{"file", "clip"}) {
            for (int n=0; n<count; n++) {
                JSONObject block = blocks.optJSONObject(pictures.get(n));
                if (ReaderDocument.imageFile(block.optString("file"))) continue;
                if ("clip".equals(field) && (!block.has("video") || ReaderDocument.clipFile(block.optString("clip")))) continue;
                File base = new File(into, String.valueOf(n));
                // Clips come from X's video host, which never gets the page's cookies.
                String link = "file".equals(field) ? block.optString("url") : block.optString("video");
                String cookie = "file".equals(field) ? cookies.get(link) : null;
                Function<String, String> extension = "file".equals(field) ? ReaderDocument::imageExtension : ReaderDocument::clipExtension;
                owners.add(block); fields.add(field);
                downloads.add(() -> {
                    try { return download(link, cookie, userAgent, base, total, deadline, extension); }
                    catch (Exception e) { return null; }
                    finally { progress.accept(done.incrementAndGet(), downloads.size()); }
                });
            }
        }
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<String>> results = pool.invokeAll(downloads, TIME_LIMIT_SECONDS, TimeUnit.SECONDS);
            for (int n=0; n<results.size(); n++) {
                try {
                    String name = results.get(n).get();
                    if (name != null) owners.get(n).put(fields.get(n), name);
                } catch (Exception ignored) { }
            }
        } catch (InterruptedException ignored) { }
        finally { pool.shutdownNow(); }
        // An inline image is now a file or a placeholder, so its payload need not stay in the article.
        for (int i : pictures) if (blocks.optJSONObject(i).optString("url").startsWith("data:")) blocks.optJSONObject(i).remove("url");
    }

    /** Images a save left as placeholders that saving again can still try: within the image limit and with a web link. */
    static int retryable(JSONObject doc) {
        JSONArray blocks = doc.optJSONArray("blocks");
        int pictures = 0, missing = 0;
        for (int i=0; blocks != null && i<blocks.length() && pictures<MAX_IMAGES; i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || !"image".equals(block.optString("kind"))) continue;
            pictures++;
            String link = block.optString("url");
            if (!ReaderDocument.imageFile(block.optString("file")) && link.startsWith("https://") && ReaderDocument.webUrl(link)) missing++;
        }
        return missing;
    }

    /** Returns the saved file name, which is the given base name plus the extension the type maps to. */
    private static String download(String link, String cookie, String userAgent, File base, AtomicLong total, long deadline,
                                   Function<String, String> extensionFor) throws Exception {
        String type;
        byte[] bytes;
        Matcher inline = Pattern.compile("data:(image/[a-z]+);base64,([A-Za-z0-9+/=]+)").matcher(link);
        if (inline.matches()) {
            type = inline.group(1);
            bytes = Base64.getDecoder().decode(inline.group(2));
            if (bytes.length > MAX_IMAGE_BYTES) throw new Exception("Resource exceeds size limit");
        } else {
            if (!ReaderDocument.webUrl(link) || !link.startsWith("https://")) throw new Exception("Unsupported image URL");
            HttpURLConnection connection = (HttpURLConnection)new URL(link).openConnection();
            try {
                connection.setConnectTimeout(7000); connection.setReadTimeout(7000);
                // Redirects fail visibly rather than forwarding site cookies to another host.
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("User-Agent", userAgent);
                if (cookie != null) connection.setRequestProperty("Cookie", cookie);
                if (connection.getResponseCode() != 200) throw new Exception("Image HTTP error");
                type = connection.getContentType();
                if (extensionFor.apply(type) == null) throw new Exception("Unsupported image format");
                try (InputStream in = connection.getInputStream()) { bytes = readLimited(in, MAX_IMAGE_BYTES, deadline); }
            } finally { connection.disconnect(); }
        }
        String extension = extensionFor.apply(type);
        if (extension == null) throw new Exception("Unsupported image format");
        if (total.addAndGet(bytes.length) > MAX_TOTAL_BYTES) throw new Exception("Image limit");
        File file = new File(base + "." + extension);
        Files.write(file.toPath(), bytes);
        return file.getName();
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
