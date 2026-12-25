package dev.xave.reader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class DocumentFiles {
    static final Object changing = new Object();

    static void writeAtomic(File file, String content) throws Exception { writeBytes(file, content.getBytes(StandardCharsets.UTF_8)); }

    static void writeBytes(File file, byte[] content) throws Exception {
        File temporary = File.createTempFile(file.getName() + ".", ".tmp", file.getParentFile());
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary)) {
                stream.write(content);
                stream.getFD().sync();
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    static void writeSummary(File file, JSONObject document) throws Exception {
        writeAtomic(new File(file + ".meta"), ReaderDocument.summary(document).toString());
    }

    /** An article's images live in a folder named after it, beside the library folder. */
    static File images(File article) {
        File root = article.getParentFile().getParentFile();
        return new File(new File(root, "images"), article.getName().replaceFirst("\\.json$", ""));
    }

    /**
     * Writes html with each image it names, by token followed by the image's file name, as a data URL. It encodes in
     * pieces, so an article's images never sit in memory together.
     */
    static void writeHtml(String html, String token, File images, OutputStream out) throws IOException {
        int at = 0;
        for (Matcher link = Pattern.compile(Pattern.quote(token) + "([0-9]+\\.[a-z0-9]+)").matcher(html); link.find(); at = link.end()) {
            out.write(html.substring(at, link.start()).getBytes(StandardCharsets.UTF_8));
            out.write(("data:" + ReaderDocument.fileType(link.group(1)) + ";base64,").getBytes(StandardCharsets.UTF_8));
            // A whole number of 3-byte groups encodes without padding, so the pieces join into one encoding.
            byte[] piece = new byte[3 * 16384];
            try (InputStream in = Files.newInputStream(new File(images, link.group(1)).toPath())) {
                for (int length = fill(in, piece); length > 0; length = fill(in, piece))
                    out.write(Base64.getEncoder().encode(length == piece.length ? piece : Arrays.copyOf(piece, length)));
            }
        }
        out.write(html.substring(at).getBytes(StandardCharsets.UTF_8));
    }

    /** Reads until buffer is full or in ends, and returns how much it read. */
    private static int fill(InputStream in, byte[] buffer) throws IOException {
        int length = 0;
        for (int n; length < buffer.length && (n = in.read(buffer, length, buffer.length - length)) != -1;) length += n;
        return length;
    }

    /**
     * Gives fresh's images that have no file the one old stored for the same address, when images still holds it, each
     * file to one image. Returns the names it reused, or null when they don't fit in room bytes. Null too when fresh lacks
     * an image old stored and a download failed, so whole is false, since the page may show a placeholder in its slot.
     * An inline image keeps no link, so when old stored any, fresh may not have more of them unsaved than old did.
     */
    static Set<String> keepImages(JSONObject old, JSONObject fresh, File images, long room, boolean whole) throws JSONException {
        Set<String> kept = new HashSet<>();
        for (String[] field : new String[][]{{"url", "file"}, {"video", "clip"}}) {
            Map<String, Deque<String>> stored = new HashMap<>();
            JSONArray before = old.getJSONArray("blocks"), after = fresh.getJSONArray("blocks");
            int unsaved = 0;
            for (int i = 0; i < before.length(); i++) {
                JSONObject block = before.optJSONObject(i);
                if (block == null || !"image".equals(block.optString("kind"))) continue;
                String name = block.optString(field[1]), link = ReaderDocument.imageKey(block.optString(field[0]));
                if ((ReaderDocument.imageFile(name) || ReaderDocument.clipFile(name)) && new File(images, name).isFile())
                    stored.computeIfAbsent(link, key -> new ArrayDeque<>()).add(name);
                else if (link.isEmpty()) unsaved--;
            }
            // Copies of one picture each keep their own file: those that downloaded first, then those with a name noted.
            List<JSONObject> lacking = new ArrayList<>();
            for (int i = 0; i < after.length(); i++) {
                JSONObject block = after.optJSONObject(i);
                if (block == null || !"image".equals(block.optString("kind"))) continue;
                String link = ReaderDocument.imageKey(block.optString(field[0]));
                if (!block.has(field[1])) {
                    if (link.isEmpty()) unsaved++;
                    else lacking.add(block);
                    continue;
                }
                Deque<String> names = stored.get(link);
                if (names != null && !names.remove(block.optString(field[1]))) names.poll();
            }
            for (JSONObject block : lacking) {
                Deque<String> names = stored.get(ReaderDocument.imageKey(block.optString(field[0])));
                if (names == null) continue;
                String name = names.stream().filter(had -> stem(had).equals(block.optString("stem"))).findFirst().orElse(names.peek());
                if (name == null) continue;
                names.remove(name);
                long size = new File(images, name).length();
                if (size > room) return null;
                room -= size;
                kept.add(name);
                block.put(field[1], name);
            }
            if (unsaved > 0 && stored.containsKey("")) return null;
            if (!whole) for (Deque<String> left : stored.values()) if (!left.isEmpty()) return null;
        }
        return kept;
    }

    /** Whether old, whose files are in images, may hold an image or clip that fresh shows but didn't save. */
    static boolean lacksSaved(JSONObject old, JSONObject fresh, File images) throws JSONException {
        Set<String> lacking = keepImages(old, new JSONObject(fresh.toString()), images, Long.MAX_VALUE,
            ImageDownloads.missing(fresh, name -> true).isEmpty());
        return lacking == null || !lacking.isEmpty();
    }

    /**
     * Gives each new picture in staging that is byte for byte one old stored in images that one's name, which highlights
     * know it by, for a picture whose address changed or, once saved inline, is gone. Returns all the names in staging.
     */
    static List<String> matchNames(JSONObject old, JSONObject doc, File staging, File images, List<String> names) throws Exception {
        Set<String> free = new LinkedHashSet<>(), used = new HashSet<>();
        JSONArray before = old.getJSONArray("blocks"), blocks = doc.getJSONArray("blocks");
        for (int i = 0; i < before.length(); i++) {
            JSONObject block = before.optJSONObject(i);
            if (block == null) continue;
            String name = block.optString("file");
            if (ReaderDocument.imageFile(name) && new File(images, name).isFile()) free.add(name);
            used.add(stem(name));
            used.add(stem(block.optString("clip")));
        }
        for (String name : names) used.add(stem(name));
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            // A picture that didn't download keeps the name noted for it.
            if (block == null || !block.has("stem")) continue;
            used.add(block.optString("stem"));
            free.removeIf(name -> stem(name).equals(block.optString("stem")));
        }
        List<String> loose = new ArrayList<>();
        for (String name : names) {
            if (!ReaderDocument.imageFile(name)) continue;
            if (free.contains(name) && (onX(doc, name) && samePicture(old, doc, name) || sameBytes(new File(staging, name), new File(images, name)))) free.remove(name);
            else loose.add(name);
        }
        Map<String, String> renamed = new HashMap<>();
        for (String name : loose) for (String stored : free) {
            if (!sameBytes(new File(staging, name), new File(images, stored))) continue;
            renamed.put(name, stored);
            free.remove(stored);
            break;
        }
        // A new picture whose name went to the one it belongs to, or that turned out to be another picture than the one
        // whose name it got, takes an unused one.
        for (String stored : loose) {
            boolean other = names(old).contains(stored) && !addresses(doc, stored).isEmpty() && !samePicture(old, doc, stored);
            if (renamed.containsKey(stored) || !other && !renamed.containsValue(stored)) continue;
            int n = 0;
            while (used.contains(String.valueOf(n))) n++;
            if (n > 999) return names;
            used.add(String.valueOf(n));
            renamed.put(stored, n + stored.substring(stored.lastIndexOf('.')));
        }
        if (renamed.isEmpty()) return names;
        // Two can trade names, so all step aside first.
        for (String name : renamed.keySet()) Files.move(new File(staging, name).toPath(), new File(staging, name + ".renamed").toPath());
        for (Map.Entry<String, String> name : renamed.entrySet())
            Files.move(new File(staging, name.getKey() + ".renamed").toPath(), new File(staging, name.getValue()).toPath());
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && renamed.containsKey(block.optString("file"))) block.put("file", renamed.get(block.optString("file")));
        }
        List<String> all = new ArrayList<>();
        for (String name : names) all.add(renamed.getOrDefault(name, name));
        return all;
    }

    private static String stem(String name) { return name.replaceFirst("\\..*", ""); }

    private static boolean sameBytes(File one, File other) throws IOException {
        return one.length() == other.length() && Arrays.equals(Files.readAllBytes(one.toPath()), Files.readAllBytes(other.toPath()));
    }

    /**
     * Renames the files in staging whose names in images belong to other pictures, since a refreshed capture must never
     * overwrite those while the current article still shows them. A blog can put another picture at the same address, but
     * X never does, so there one in another size keeps its name, which highlights know it by.
     */
    static List<String> newNames(JSONObject old, JSONObject doc, File staging, File images, List<String> names) throws Exception {
        List<String> renamed = new ArrayList<>();
        int n = 999;
        JSONArray blocks = doc.getJSONArray("blocks");
        // Numbers, not whole names, since the next capture may give either of two files with one number another type.
        Set<String> used = new HashSet<>();
        String[] stored = images.list();
        for (String name : stored == null ? new String[0] : stored) used.add(stem(name));
        for (String name : names) used.add(stem(name));
        // One that failed to download keeps the number noted for it.
        for (int i = 0; i < blocks.length(); i++) if (blocks.optJSONObject(i) != null) used.add(blocks.optJSONObject(i).optString("stem"));
        for (String name : names) {
            // A file the saved article doesn't name is left from an update that stopped halfway.
            if (!new File(images, name).exists() || !names(old).contains(name) || onX(doc, name) && samePicture(old, doc, name)
                || sameBytes(new File(staging, name), new File(images, name))) {
                renamed.add(name);
                continue;
            }
            String next;
            do {
                if (n < 0) throw new java.io.IOException();
                next = n-- + name.substring(name.lastIndexOf('.'));
            } while (!used.add(stem(next)));
            Files.move(new File(staging, name).toPath(), new File(staging, next).toPath());
            renamed.add(next);
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject block = blocks.optJSONObject(i);
                if (block == null) continue;
                for (String field : new String[]{"file", "clip"}) if (name.equals(block.optString(field))) block.put(field, next);
            }
        }
        return renamed;
    }

    /** Whether old and doc both use name for the image or clip at one address. */
    private static boolean samePicture(JSONObject old, JSONObject doc, String name) {
        Set<String> had = addresses(old, name);
        had.retainAll(addresses(doc, name));
        return !had.isEmpty();
    }

    /** The files doc's images and clips use. */
    private static Set<String> names(JSONObject doc) {
        Set<String> names = new HashSet<>();
        JSONArray blocks = doc.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null) for (String field : new String[]{"file", "clip"}) names.add(block.optString(field));
        }
        return names;
    }

    private static boolean onX(JSONObject doc, String name) {
        Set<String> found = addresses(doc, name);
        found.removeIf(link -> link.startsWith("https://pbs.twimg.com/media/"));
        return found.isEmpty();
    }

    private static Set<String> addresses(JSONObject doc, String name) {
        Set<String> found = new HashSet<>();
        JSONArray blocks = doc.optJSONArray("blocks");
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null) continue;
            if (name.equals(block.optString("file"))) found.add(ReaderDocument.imageKey(block.optString("url")));
            if (name.equals(block.optString("clip"))) found.add(block.optString("video"));
        }
        found.remove("");
        return found;
    }

    /**
     * A saved item's library row, rebuilt from the item and stored when its summary is missing, unreadable, or built by an
     * older summary().
     */
    static JSONObject summary(File article) throws Exception {
        JSONObject cached = cachedSummary(article);
        if (cached != null) return cached;
        // Held from read to write, so a post the article starts standing in for meanwhile stays in its row.
        synchronized (changing) {
            cached = cachedSummary(article);
            if (cached != null) return cached;
            JSONObject fresh = ReaderDocument.summary(new JSONObject(read(article)));
            try { writeAtomic(new File(article + ".meta"), fresh.toString()); } catch (Exception ignored) { }
            return fresh;
        }
    }

    private static JSONObject cachedSummary(File article) {
        try {
            JSONObject summary = new JSONObject(read(new File(article + ".meta")));
            return ReaderDocument.currentSummary(summary) ? summary : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Has a saved article stand in for post, so a link to the post finds it. The caller holds changing. */
    static void addFromPost(File article, String post) throws Exception {
        if (!article.isFile()) return;
        JSONObject doc = new JSONObject(read(article));
        if (!ReaderDocument.addFromPost(doc, post)) {
            // Xave can stop between the two writes below, so the row may still need the post the article already holds.
            if (!ReaderDocument.keys(summary(article), false).contains(ReaderDocument.postKey(post))) writeSummary(article, doc);
            return;
        }
        long saved = article.lastModified();
        writeAtomic(article, doc.toString());
        writeSummary(article, doc);
        // The library lists items by this date, and the article wasn't saved again.
        article.setLastModified(saved);
    }

    /**
     * Deletes post, which this capture saved, once one of linked, the saved items its links led to, stands in for it.
     * Returns whether it did. The caller holds changing and clears the post's reading position.
     */
    static boolean dropReplaced(File post, Collection<File> linked) throws Exception {
        if (!post.isFile()) return false;
        List<JSONObject> articles = new ArrayList<>();
        for (File file : linked) {
            if (file.equals(post) || !file.isFile()) continue;
            try { articles.add(summary(file)); } catch (Exception ignored) { }
        }
        if (!ReaderDocument.replacedByArticles(new JSONObject(read(post)), articles)) return false;
        delete(post);
        return true;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    static void delete(File article) throws Exception {
        Files.deleteIfExists(article.toPath());
        Files.deleteIfExists(new File(article + ".meta").toPath());
        removeUnusedImages(article.getParentFile().getParentFile(), article.getName());
    }

    /**
     * Deleting moves an article and its summary into the trash, where Undo can bring them back until it leaves the trash,
     * once Undo goes away or the next time Xave starts. Its images stay where they are until then.
     */
    static File trash(File article) throws Exception {
        File trash = new File(article.getParentFile().getParentFile(), "trash");
        trash.mkdirs();
        File trashed = new File(trash, article.getName());
        // The article first, so the library stops listing it before its summary moves. Once it has moved, the item is in
        // the trash, and a summary that can't follow is dropped, since the library rebuilds a missing one.
        Files.move(article.toPath(), trashed.toPath(), StandardCopyOption.REPLACE_EXISTING);
        File meta = new File(article + ".meta");
        try {
            if (meta.exists()) Files.move(meta.toPath(), new File(trashed + ".meta").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            try { Files.deleteIfExists(meta.toPath()); } catch (Exception ignored) { }
        }
        return trashed;
    }

    static void untrash(File trashed, File library) throws Exception {
        File article = new File(library, trashed.getName());
        File meta = new File(trashed + ".meta");
        // An article saved under its name since, such as from a backup, stays.
        if (article.exists()) throw new FileAlreadyExistsException(article.getPath());
        // The summary first, so the article's row has it as soon as the library lists it.
        if (meta.exists()) Files.move(meta.toPath(), new File(article + ".meta").toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.move(trashed.toPath(), article.toPath());
    }

    /** Deletes what's in the trash, with its articles' images, and returns the names of the articles that were there. */
    static List<String> emptyTrash(File root) throws Exception {
        List<String> names = new ArrayList<>();
        File[] files = new File(root, "trash").listFiles();
        if (files == null) return names;
        for (File file : files) {
            if (file.getName().endsWith(".json")) names.add(file.getName());
            Files.deleteIfExists(file.toPath());
        }
        for (String name : names) removeUnusedImages(root, name);
        Collections.sort(names);
        return names;
    }

    /** A capture interrupted before its article was written leaves images that no article can reach. */
    static void removeOrphanImages(File root) throws Exception {
        File[] folders = new File(root, "images").listFiles();
        if (folders != null) for (File folder : folders) removeUnusedImages(root, folder.getName() + ".json");
    }

    /** Whether the article called name is in the library or in the trash, where Undo can still bring it back. */
    static boolean exists(File root, String name) {
        return new File(new File(root, "library"), name).exists() || new File(new File(root, "trash"), name).exists();
    }

    private static void removeUnusedImages(File root, String name) throws Exception {
        if (exists(root, name)) return;
        File images = images(new File(new File(root, "library"), name));
        File[] files = images.listFiles();
        if (files != null) for (File image : files) Files.deleteIfExists(image.toPath());
        Files.deleteIfExists(images.toPath());
    }
}
