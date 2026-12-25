package dev.xave.reader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONException;
import org.json.JSONObject;

/** Backs the library up to one zip and restores it. The zip comes from outside the app, so it is untrusted. */
final class LibraryBackup {
    private static final int ARTICLE_BYTES = 8 * 1024 * 1024;
    // Short of 4 GiB, past which some zip tools can't open the file.
    static final long TOTAL_BYTES = 4_000_000_000L;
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
    private static final Pattern IMAGE = Pattern.compile("images/([0-9a-f-]{36})/(\\d{1,3}\\.(mp4|" + ReaderDocument.IMAGE_TYPES + "))");
    private static final Pattern NOTES = Pattern.compile("notes/([0-9a-f-]{36})\\.json");
    private static final Pattern FIGURE = Pattern.compile("notes/([0-9a-f-]{36})/(\\d{1,3}\\.(" + ReaderDocument.IMAGE_TYPES + "))");

    /** Something past a limit read() holds a backup to. The message says what, for the person backing up. */
    static final class TooBig extends Exception {
        TooBig(String message) { super(message); }
    }

    /**
     * Writes each article read() would accept, with its images, then the highlights with their figure images. Summaries are left out because read()
     * rebuilds them.
     * Throws when the library exceeds read()'s limits, so a backup that reports success can always be restored.
     */
    static int write(File root, OutputStream out) throws Exception {
        return write(root, out, new LinkedHashMap<>());
    }

    static int write(File root, OutputStream out, Map<String, Float> positions) throws Exception {
        ZipOutputStream zip = new ZipOutputStream(out);
        int written = 0;
        int entries = 1;
        long total = 0;
        Set<String> listed = new HashSet<>();
        Deque<File> articles = new ArrayDeque<>();
        list(root, listed, articles);
        for (File article; (article = articles.poll()) != null;) {
            Map<String, InputStream> pictures = new LinkedHashMap<>();
            try {
                byte[] bytes;
                // An update can replace the article and delete its images while the backup runs. One opened here can still be read.
                synchronized (DocumentFiles.changing) {
                    // One you delete while the backup runs is left out, but a new copy may have taken its place.
                    try { bytes = Files.readAllBytes(article.toPath()); } catch (NoSuchFileException gone) { list(root, listed, articles); continue; }
                    File[] files = DocumentFiles.images(article).listFiles();
                    if (files != null) for (File image : files)
                        if (image.isFile() && (ReaderDocument.imageFile(image.getName()) || ReaderDocument.clipFile(image.getName())))
                            pictures.put(image.getName(), new FileInputStream(image));
                }
                if (bytes.length > ARTICLE_BYTES) throw new TooBig("An article is too large to back up.");
                if (parse(new String(bytes, StandardCharsets.UTF_8)) == null) continue;
                total = count(total, bytes.length, TOTAL_BYTES);
                entries = count(entries);
                ZipEntry entry = new ZipEntry("library/" + article.getName());
                long saved = article.lastModified();
                if (saved > 0) entry.setTime(saved);
                put(zip, entry, bytes);
                Float position = positions.get(article.getName());
                if (position != null && position > 0 && position <= 1) {
                    byte[] progress = position.toString().getBytes(StandardCharsets.UTF_8);
                    entries = count(entries);
                    total = count(total, progress.length, TOTAL_BYTES);
                    put(zip, new ZipEntry("position/" + article.getName()), progress);
                }
                for (Map.Entry<String, InputStream> image : pictures.entrySet()) {
                    byte[] picture = readImage(image.getValue());
                    entries = count(entries);
                    total = count(total, picture.length, TOTAL_BYTES);
                    put(zip, Epub.media("images/" + DocumentFiles.images(article).getName() + "/" + image.getKey(), new ByteArrayInputStream(picture)), picture);
                }
                written++;
            } finally {
                for (InputStream picture : pictures.values()) picture.close();
            }
        }
        // Held so a highlight removed meanwhile can't leave the backup naming an image it lacks.
        synchronized (Highlights.class) {
            File[] notes = Highlights.dir(root).listFiles();
            if (notes != null) for (File note : notes) {
                if (!note.isFile() || !NOTES.matcher("notes/" + note.getName()).matches()) continue;
                byte[] bytes = Files.readAllBytes(note.toPath());
                if (bytes.length > ARTICLE_BYTES) throw new TooBig("An article's highlights are too large to back up.");
                if (parse(new String(bytes, StandardCharsets.UTF_8)) == null) continue;
                total = count(total, bytes.length, TOTAL_BYTES);
                entries = count(entries);
                put(zip, new ZipEntry("notes/" + note.getName()), bytes);
                File figures = Highlights.figures(Highlights.dir(root), note.getName());
                File[] files = figures.listFiles();
                if (files != null) for (File image : files) {
                    if (!image.isFile() || !ReaderDocument.imageFile(image.getName())) continue;
                    entries = count(entries);
                    byte[] picture = Files.readAllBytes(image.toPath());
                    if (picture.length > ImageDownloads.MAX_IMAGE_BYTES) throw new TooBig("An image is too large to back up.");
                    total = count(total, picture.length, TOTAL_BYTES);
                    put(zip, Epub.media("notes/" + figures.getName() + "/" + image.getName(), new ByteArrayInputStream(picture)), picture);
                }
            }
        }
        put(zip, new ZipEntry(COMPLETE), new byte[0]);
        zip.finish();
        return written;
    }

    /** Adds the library's articles that aren't in listed yet to both. */
    private static void list(File root, Set<String> listed, Collection<File> articles) {
        synchronized (DocumentFiles.changing) {
            File[] files = new File(root, "library").listFiles();
            if (files != null) for (File file : files)
                if (file.isFile() && ARTICLE.matcher("library/" + file.getName()).matches() && listed.add(file.getName())) articles.add(file);
        }
    }

    /**
     * Imports articles the library lacks, with their images, and highlights it lacks. Returns the number of articles
     * imported.
     */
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

    /** Also puts the backup's reading position for each of its articles now in the library into positions, by file name. */
    static int read(InputStream in, File root, long maxBytes, Map<String, Float> positions) throws Exception {
        File library = new File(root, "library");
        library.mkdirs();
        File stage = new File(root, "restore");
        delete(stage);
        try {
            ZipInputStream zip = new ZipInputStream(in);
            // The library shows each article's file time as its save date and sorts by it, so the backup's time is put back.
            Map<String, Long> articles = new LinkedHashMap<>();
            Map<String, Float> incoming = new LinkedHashMap<>();
            List<String> notes = new ArrayList<>();
            long total = 0;
            int entries = 0;
            boolean complete = false;
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries = count(entries);
                complete = COMPLETE.equals(entry.getName());
                Matcher article = ARTICLE.matcher(entry.getName());
                Matcher image = IMAGE.matcher(entry.getName());
                Matcher position = POSITION.matcher(entry.getName());
                Matcher note = NOTES.matcher(entry.getName());
                Matcher figure = FIGURE.matcher(entry.getName());
                if (position.matches()) {
                    byte[] bytes = ImageDownloads.readLimited(zip, 32, Long.MAX_VALUE);
                    total = count(total, bytes.length, maxBytes);
                    float value = Float.parseFloat(new String(bytes, StandardCharsets.UTF_8));
                    if (value > 0 && value <= 1) incoming.put(position.group(1), value);
                    continue;
                }
                if (note.matches()) {
                    byte[] bytes = ImageDownloads.readLimited(zip, ARTICLE_BYTES, Long.MAX_VALUE);
                    total = count(total, bytes.length, maxBytes);
                    if (parse(new String(bytes, StandardCharsets.UTF_8)) == null) continue;
                    File file = new File(new File(stage, "notes"), note.group(1) + ".json");
                    file.getParentFile().mkdirs();
                    Files.write(file.toPath(), bytes);
                    notes.add(file.getName());
                    continue;
                }
                if (figure.matches()) {
                    byte[] bytes = ImageDownloads.readLimited(zip, ImageDownloads.MAX_IMAGE_BYTES, Long.MAX_VALUE);
                    total = count(total, bytes.length, maxBytes);
                    File file = new File(new File(new File(stage, "notes"), figure.group(1)), figure.group(2));
                    file.getParentFile().mkdirs();
                    Files.write(file.toPath(), bytes);
                    continue;
                }
                if (!article.matches() && !image.matches()) {
                    total = count(total, drain(zip, maxBytes - total), maxBytes);
                    continue;
                }
                byte[] bytes = ImageDownloads.readLimited(zip, article.matches() ? ARTICLE_BYTES : ImageDownloads.MAX_IMAGE_BYTES, Long.MAX_VALUE);
                total = count(total, bytes.length, maxBytes);
                if (article.matches()) {
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    if (parse(text) == null) continue;
                    File file = new File(new File(stage, "library"), article.group(1) + ".json");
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
            try {
                for (String id : articles.keySet()) {
                    File file = new File(library, id + ".json");
                    // A backup can predate edits made since, so the save already on the device wins, as does one in the
                    // trash, which Undo can still bring back with its images.
                    if (file.exists() || new File(new File(root, "trash"), file.getName()).exists()) continue;
                    added.add(file);
                    // The article goes in before its images, so the startup sweep for orphaned images never sees them alone.
                    Files.move(new File(new File(stage, "library"), file.getName()).toPath(), file.toPath());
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
                // Highlights merge by id rather than move in, so one made on either device survives, and a retry adds none twice.
                Highlights.merge(Highlights.dir(root), new File(stage, "notes"), notes);
            } catch (Exception e) {
                // A failed restore adds nothing, so whatever this one already moved in comes back out.
                for (File file : added) {
                    try { DocumentFiles.delete(file); } catch (Exception ignored) { }
                    try { delete(DocumentFiles.images(file)); } catch (Exception ignored) { }
                }
                throw e;
            }
            for (Map.Entry<String, Float> entry : incoming.entrySet()) {
                String name = entry.getKey() + ".json";
                if (new File(library, name).isFile()) positions.put(name, entry.getValue());
            }
            return added.size();
        } finally {
            delete(stage);
        }
    }

    /** Reads past an entry the restore doesn't use, so a zip bomb hidden in one still hits the size limit. */
    private static long drain(InputStream in, long limit) throws Exception {
        byte[] buffer = new byte[8192];
        long size = 0;
        for (int n = in.read(buffer); n != -1; n = in.read(buffer)) {
            if ((size += n) > limit) throw new TooBig("A backup holds up to 4 GB.");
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
        if (entries + 1 > MAX_ENTRIES) throw new TooBig("A backup holds up to 50,000 files.");
        return entries + 1;
    }

    private static long count(long total, long bytes, long max) throws Exception {
        if (total + bytes > max) throw new TooBig("A backup holds up to 4 GB.");
        return total + bytes;
    }

    private static byte[] readImage(InputStream in) throws Exception {
        // Sized for the file, so a large image isn't copied each time the buffer grows.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(in.available());
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) != -1; ) {
            if (bytes.size() + n > ImageDownloads.MAX_IMAGE_BYTES) throw new TooBig("An image is too large to back up.");
            bytes.write(buffer, 0, n);
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, ZipEntry entry, byte[] bytes) throws Exception {
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }
}
