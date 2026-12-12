package dev.xave.reader;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Backs the library up to one zip and restores it. The zip comes from outside the app, so it is untrusted. */
final class LibraryBackup {
    private static final int ARTICLE_BYTES = 8 * 1024 * 1024;
    static final long TOTAL_BYTES = 1024L * 1024 * 1024;
    static final int MAX_ENTRIES = 50_000;
    // A capture nests about 5 levels deep; rendering and summaries recurse through every level.
    private static final int MAX_DEPTH = 32;
    // A capture holds far fewer values, and an article with more could exhaust memory while it parses.
    private static final int MAX_VALUES = 500_000;
    // ZipInputStream reads a backup cut off between entries as one that ended there, so write() puts this last and read() requires it.
    static final String COMPLETE = "backup-complete";
    // Whole-name matching is the zip-slip guard: a name with ".." or a leading "/" fails the match and is never written.
    private static final Pattern ARTICLE = Pattern.compile("library/([0-9a-f-]{36})\\.json");
    private static final Pattern POSITION = Pattern.compile("position/([0-9a-f-]{36})\\.json");
    private static final Pattern NOTES = Pattern.compile("notes/([0-9a-f-]{36})\\.json");
    private static final Pattern IMAGE = Pattern.compile("images/([0-9a-f-]{36})/(\\d{1,3}\\.(png|jpg|gif|webp|mp4))");

    /**
     * Writes each article read() would accept, with its images. Summaries are left out because read() rebuilds them.
     * Throws when the library exceeds read()'s limits, so a backup that reports success can always be restored.
     */
    static int write(File root, OutputStream out) throws Exception {
        return write(root, out, Collections.emptyMap());
    }

    static int write(File root, OutputStream out, Map<String, Float> positions) throws Exception {
        ZipOutputStream zip = new ZipOutputStream(out);
        int written = 0;
        int entries = 1;
        long total = 0;
        File[] articles = new File(root, "library").listFiles();
        if (articles != null) for (File article : articles) {
            if (!article.isFile() || !ARTICLE.matcher("library/" + article.getName()).matches()) continue;
            byte[] bytes = Files.readAllBytes(article.toPath());
            if (bytes.length > ARTICLE_BYTES) throw new Exception("An article is too large to back up");
            if (parse(new String(bytes, StandardCharsets.UTF_8)) == null) continue;
            total = count(total, bytes.length, TOTAL_BYTES);
            entries = count(entries);
            put(zip, "library/" + article.getName(), bytes, article.lastModified());
            File notes = ReadingNotes.file(article);
            if (notes.isFile()) {
                byte[] marks = Files.readAllBytes(notes.toPath());
                if (marks.length > ReadingNotes.LIMIT) throw new Exception("Highlights too large to back up");
                entries = count(entries);
                total = count(total, marks.length, TOTAL_BYTES);
                put(zip, "notes/" + article.getName(), marks, 0);
            }
            Float position = positions.get(article.getName());
            if (position != null && position > 0 && position <= 1) {
                byte[] progress = position.toString().getBytes(StandardCharsets.UTF_8);
                entries = count(entries);
                total = count(total, progress.length, TOTAL_BYTES);
                put(zip, "position/" + article.getName(), progress, 0);
            }
            File images = DocumentFiles.images(article);
            File[] files = images.listFiles();
            if (files != null) for (File image : files) {
                if (!image.isFile() || !ReaderDocument.imageFile(image.getName()) && !ReaderDocument.clipFile(image.getName())) continue;
                entries = count(entries);
                byte[] picture = Files.readAllBytes(image.toPath());
                if (picture.length > ImageDownloads.MAX_IMAGE_BYTES) throw new Exception("An image is too large to back up");
                total = count(total, picture.length, TOTAL_BYTES);
                put(zip, "images/" + images.getName() + "/" + image.getName(), picture, 0);
            }
            written++;
        }
        put(zip, COMPLETE, new byte[0], 0);
        zip.finish();
        return written;
    }

    /** Imports articles the library lacks, with their images. Returns the number of articles imported. */
    static int read(InputStream in, File root) throws Exception {
        return read(in, root, TOTAL_BYTES);
    }

    /**
     * Unpacks the whole zip into a staging folder first, so a backup that fails partway changes nothing, then moves
     * each new article in with its images. maxBytes caps the expanded size of every entry, skipped ones included.
     */
    static int read(InputStream in, File root, long maxBytes) throws Exception {
        return read(in, root, maxBytes, new LinkedHashMap<>());
    }

    static int read(InputStream in, File root, long maxBytes, Map<String, Float> positions) throws Exception {
        return read(in, root, maxBytes, positions, null, file -> false);
    }

    static int read(InputStream in, File root, long maxBytes, Map<String, Float> positions,
            BiFunction<String, JSONObject, String> destination, Predicate<File> defer) throws Exception {
        File library = new File(root, "library");
        library.mkdirs();
        File stage = new File(root, "restore");
        delete(stage);
        try {
            ZipInputStream zip = new ZipInputStream(in);
            // The library shows each article's file time as its save date and sorts by it, so the backup's time is put back.
            Map<String, Long> articles = new LinkedHashMap<>();
            Map<String, Float> incoming = new LinkedHashMap<>();
            Map<String, String> targets = new LinkedHashMap<>();
            Set<String> updates = new HashSet<>();
            long total = 0;
            int entries = 0;
            boolean complete = false;
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries = count(entries);
                complete = COMPLETE.equals(entry.getName());
                Matcher article = ARTICLE.matcher(entry.getName());
                Matcher image = IMAGE.matcher(entry.getName());
                Matcher position = POSITION.matcher(entry.getName());
                Matcher notes = NOTES.matcher(entry.getName());
                if (notes.matches()) {
                    byte[] bytes = ImageDownloads.readLimited(zip, ReadingNotes.LIMIT, Long.MAX_VALUE);
                    total = count(total, bytes.length, maxBytes);
                    if (!withinLimits(new String(bytes, StandardCharsets.UTF_8))) throw new Exception("Invalid highlights");
                    stage.mkdirs();
                    Files.write(new File(stage, notes.group(1) + ".notes").toPath(), bytes);
                    continue;
                }
                if (position.matches()) {
                    byte[] bytes = ImageDownloads.readLimited(zip, 32, Long.MAX_VALUE);
                    total = count(total, bytes.length, maxBytes);
                    float value = Float.parseFloat(new String(bytes, StandardCharsets.UTF_8));
                    if (value > 0 && value <= 1) incoming.put(position.group(1), value);
                    continue;
                }
                if (!article.matches() && !image.matches()) {
                    total = count(total, drain(zip, maxBytes - total), maxBytes);
                    continue;
                }
                byte[] bytes = ImageDownloads.readLimited(zip, article.matches() ? ARTICLE_BYTES : ImageDownloads.MAX_IMAGE_BYTES, Long.MAX_VALUE);
                total = count(total, bytes.length, maxBytes);
                if (article.matches()) {
                    JSONObject doc = parse(new String(bytes, StandardCharsets.UTF_8));
                    if (doc == null) continue;
                    String name = article.group(1) + ".json";
                    String target = destination == null ? name : destination.apply(name, doc);
                    if (target == null) continue;
                    targets.put(article.group(1), target);
                    if (destination != null && doc.has("change") && doc.has("ancestors")) updates.add(article.group(1));
                    File file = new File(new File(stage, "library"), name);
                    file.getParentFile().mkdirs();
                    Files.write(file.toPath(), bytes);
                    articles.put(article.group(1), entry.getTime());
                } else if (image.matches()) {
                    File file = new File(new File(new File(stage, "images"), image.group(1)), image.group(2));
                    file.getParentFile().mkdirs();
                    Files.write(file.toPath(), bytes);
                }
            }
            if (!complete) throw new Exception("Backup is incomplete");
            List<File> added = new ArrayList<>();
            List<File> obsolete = new ArrayList<>();
            Map<String, Float> resets = new LinkedHashMap<>();
            Map<File, File> replaced = new LinkedHashMap<>();
            try {
                for (String id : articles.keySet()) {
                    File file = new File(library, targets.get(id));
                    // A backup can predate edits made since, so the save already on the device wins, as does one in the
                    // trash, which Undo can still bring back with its images.
                    if (file.exists()) {
                        if (destination != null) {
                            float reset = updates.contains(id) ? refresh(file, stage, id, replaced, obsolete, defer) : -1;
                            if (reset >= 0) resets.merge(file.getName(), reset, Math::min);
                            else completeImages(file, stage, id, replaced);
                        }
                        continue;
                    }
                    if (new File(new File(root, "trash"), file.getName()).exists()) continue;
                    added.add(file);
                    // The article goes in before its images, so the startup sweep for orphaned images never sees them alone.
                    Files.move(new File(new File(stage, "library"), id + ".json").toPath(), file.toPath());
                    if (articles.get(id) > 0) file.setLastModified(articles.get(id));
                    File images = new File(new File(stage, "images"), id);
                    if (images.isDirectory()) {
                        File target = DocumentFiles.images(file);
                        delete(target);
                        target.getParentFile().mkdirs();
                        Files.move(images.toPath(), target.toPath());
                    }
                    DocumentFiles.writeSummary(file, parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)));
                }
                // Several saves of one post can map to a single local article. Keep its original notes for rollback.
                for (String id : articles.keySet()) {
                    File owner = new File(library, targets.get(id));
                    File staged = new File(stage, id + ".notes");
                    if (!owner.isFile() || !staged.isFile()) continue;
                    String combined = ReadingNotes.combined(owner, Files.readAllBytes(staged.toPath()));
                    if (combined == null) continue;
                    File target = ReadingNotes.file(owner);
                    preserve(target, stage, replaced);
                    DocumentFiles.writeAtomic(target, combined);
                }
            } catch (Exception e) {
                for (Map.Entry<File, File> entry : replaced.entrySet()) {
                    if (entry.getValue() != null) Files.move(entry.getValue().toPath(), entry.getKey().toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    else Files.deleteIfExists(entry.getKey().toPath());
                }
                // A failed restore adds nothing, so whatever this one already moved in comes back out.
                for (File file : added) {
                    try { DocumentFiles.delete(file); } catch (Exception ignored) { }
                    try { delete(DocumentFiles.images(file)); } catch (Exception ignored) { }
                }
                throw e;
            }
            // Publish progress only after every article has committed. A second transfer can advance an existing copy.
            for (File image : obsolete) image.delete();
            resets.forEach((name, reset) -> positions.computeIfPresent(name, (key, value) -> Math.min(value, reset)));
            for (Map.Entry<String, Float> entry : incoming.entrySet()) {
                String name = targets.get(entry.getKey());
                if (name != null && new File(library, name).isFile())
                    positions.merge(name, entry.getValue(), Math::max);
            }
            return added.size();
        } finally {
            delete(stage);
        }
    }

    // A peer may have sent the article before its pictures finished downloading. Only fill empty slots
    // that still point to the same resource. A local edit or a reused file name always wins.
    private static void completeImages(File file, File stage, String id, Map<File, File> replaced) throws Exception {
        File incoming = new File(new File(stage, "images"), id);
        if (!incoming.isDirectory()) return;
        File images = DocumentFiles.images(file);
        JSONObject local = parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        if (local == null || ImageDownloads.retryable(local, name -> new File(images, name).isFile()) == 0) return;
        File article = new File(new File(stage, "library"), id + ".json");
        JSONObject other = parse(new String(Files.readAllBytes(article.toPath()), StandardCharsets.UTF_8));
        if (other == null || !local.optString("source").equals(other.optString("source"))
                || !Passages.text(local).equals(Passages.text(other))) return;
        JSONArray blocks = local.optJSONArray("blocks"), remote = other.optJSONArray("blocks");
        if (blocks == null || remote == null || blocks.length() != remote.length()) return;
        boolean changed = false;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject mine = blocks.optJSONObject(i), theirs = remote.optJSONObject(i);
            if (mine == null || theirs == null || !"image".equals(mine.optString("kind"))
                    || !"image".equals(theirs.optString("kind"))) continue;
            for (String field : new String[]{"file", "clip"}) {
                boolean picture = field.equals("file");
                String url = picture ? "url" : "video";
                String name = theirs.optString(field);
                if (!(picture ? ReaderDocument.imageFile(name) : ReaderDocument.clipFile(name))
                        || mine.optString(url).isEmpty() || !mine.optString(url).equals(theirs.optString(url))) continue;
                String existing = mine.optString(field);
                if ((picture ? ReaderDocument.imageFile(existing) : ReaderDocument.clipFile(existing))
                        && new File(images, existing).isFile()) continue;
                File from = new File(incoming, name), to = new File(images, name);
                if (!from.isFile() || to.exists()) continue;
                images.mkdirs();
                Files.move(from.toPath(), to.toPath());
                replaced.put(to, null);
                mine.put(field, name);
                changed = true;
            }
        }
        if (!changed) return;
        preserve(file, stage, replaced);
        long saved = file.lastModified();
        DocumentFiles.writeAtomic(file, local.toString());
        file.setLastModified(saved);
    }

    // Only advance a followed article along its own history. File dates can change when a provider copies a ZIP.
    private static float refresh(File file, File stage, String id, Map<File, File> replaced,
            List<File> obsolete, Predicate<File> defer) throws Exception {
        File article = new File(new File(stage, "library"), id + ".json");
        if (!article.isFile()) return -1;
        JSONObject next = parse(new String(Files.readAllBytes(article.toPath()), StandardCharsets.UTF_8));
        JSONArray ancestors = next == null ? null : next.optJSONArray("ancestors");
        if (ancestors == null) return -1;
        JSONObject old = parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        if (old == null || !old.optString("source").equals(next.optString("source"))) return -1;
        JSONArray history = old.optJSONArray("ancestors");
        int depth = history == null ? 0 : history.length();
        if (depth >= ancestors.length() || !DocumentFiles.revision(old).equals(ancestors.optString(depth))) return -1;
        for (int i = 0; i < depth; i++) if (!history.optString(i).equals(ancestors.optString(i))) return -1;
        int change = Subscriptions.firstChange(old, next);
        File incoming = new File(new File(stage, "images"), id);
        if (change < 0 || defer.test(file) || ImageDownloads.retryable(next, name -> new File(incoming, name).isFile()) > 0) return -1;
        File images = DocumentFiles.images(file);
        File[] prior = images.listFiles();
        if (prior != null) Collections.addAll(obsolete, prior);
        String[] names = incoming.list();
        if (names != null) {
            images.mkdirs();
            for (String name : DocumentFiles.newNames(next, incoming, images, java.util.Arrays.asList(names))) {
                File target = new File(images, name);
                Files.move(new File(incoming, name).toPath(), target.toPath());
                replaced.put(target, null);
            }
        }
        preserve(file, stage, replaced);
        preserve(new File(file + ".meta"), stage, replaced);
        DocumentFiles.writeAtomic(file, next.toString());
        DocumentFiles.writeSummary(file, next);
        return (float)change / Passages.text(next).length();
    }

    private static void preserve(File file, File stage, Map<File, File> replaced) throws Exception {
        if (replaced.containsKey(file)) return;
        File previous = new File(stage, file.getName() + ".old");
        if (file.isFile()) Files.copy(file.toPath(), previous.toPath(), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
        replaced.put(file, previous.isFile() ? previous : null);
    }

    /** Reads past an entry the restore doesn't use, so a zip bomb hidden in one still hits the size limit. */
    private static long drain(InputStream in, long limit) throws Exception {
        byte[] buffer = new byte[8192];
        long size = 0;
        for (int n = in.read(buffer); n != -1; n = in.read(buffer)) {
            if ((size += n) > limit) throw new Exception("Backup exceeds size limit");
        }
        return size;
    }

    private static void delete(File file) throws Exception {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        Files.deleteIfExists(file.toPath());
    }

    /**
     * Android's lenient JSON parser recurses once per nesting level and builds every value, and a backup's article is
     * untrusted. So an article is checked for depth and value count before it is parsed, and one past either limit is
     * refused like any other unreadable article.
     */
    private static JSONObject parse(String text) {
        if (!withinLimits(text)) return null;
        try { return new JSONObject(text); } catch (JSONException | StackOverflowError notAnArticle) { return null; }
    }

    /**
     * Counts nesting and values in one pass, skipping string contents, so an article over a limit is never built. The
     * lenient parser also takes comments, single quotes, ';' separators, and unquoted words that run into a '"', which
     * could hide values from this count, so anything outside a string that saved JSON never contains is refused.
     */
    private static boolean withinLimits(String text) {
        int depth = 0;
        int values = 0;
        boolean inString = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (c == '\\') i++;
                else if (c == '"') inString = false;
            } else if (c == '"') {
                if (i > 0 && isLiteral(text.charAt(i - 1))) return false;
                inString = true;
            } else if (c == '{' || c == '[') {
                if (++depth > MAX_DEPTH) return false;
                values++;
            } else if (c == '}' || c == ']') depth--;
            else if (c == ',') values++;
            else if (c != ':' && c != ' ' && c != '\t' && c != '\n' && c != '\r' && !isLiteral(c)) return false;
            if (values > MAX_VALUES) return false;
        }
        return true;
    }

    private static boolean isLiteral(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '.' || c == '-' || c == '+';
    }

    private static int count(int entries) throws Exception {
        if (entries + 1 > MAX_ENTRIES) throw new Exception("Backup has too many files");
        return entries + 1;
    }

    private static long count(long total, long bytes, long max) throws Exception {
        if (total + bytes > max) throw new Exception("Backup exceeds size limit");
        return total + bytes;
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes, long time) throws Exception {
        ZipEntry entry = new ZipEntry(name);
        if (time > 0) entry.setTime(time);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }
}
