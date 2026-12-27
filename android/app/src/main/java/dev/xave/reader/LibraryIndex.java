package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONObject;

/** Saved items' rows, link keys and text, kept in memory so a search or link lookup needn't read the library again. */
final class LibraryIndex {
    // About how many bytes of memory rows and text may take. Those past it are read from storage for each search.
    private final long room;

    /** Takes up to an eighth of the memory Android gives Xave, such as 32 MB of 256. */
    LibraryIndex() { this(Runtime.getRuntime().maxMemory() / 8); }

    LibraryIndex(long room) { this.room = room; }

    /** A file's contents, with the date and length it had before it was read, so one replaced meanwhile is read again. */
    private static final class Kept<T> {
        final long modified, length;
        T value;
        long size;

        Kept(File file) { modified = file.lastModified(); length = file.length(); }

        boolean current(File file) { return modified == file.lastModified() && length == file.length(); }
    }

    private static final class Row {
        final JSONObject summary;
        // Built when first asked for, since link lookups don't need the line, and searches don't need the keys.
        private String line;
        private Set<String> keys, shortKeys;

        Row(JSONObject summary) { this.summary = summary; }

        /** Title and author in lower case, on a line each, so a match never runs from one into the other. */
        synchronized String line() {
            if (line == null) line = (summary.optString("title") + "\n" + ReaderDocument.searchableDetail(summary)).toLowerCase(Locale.ROOT);
            return line;
        }

        synchronized Set<String> keys(boolean shortLink) {
            if (keys == null) {
                keys = ReaderDocument.keys(summary, false);
                shortKeys = summary.has("linkedFrom") ? ReaderDocument.keys(summary, true) : keys;
            }
            return shortLink ? shortKeys : keys;
        }
    }

    private final Map<String, Kept<Row>> rows = new ConcurrentHashMap<>();
    private final Map<String, Kept<List<String>>> texts = new ConcurrentHashMap<>();
    private final AtomicLong held = new AtomicLong();

    /** The item's stored summary, not to be changed, or null when it has none that can be read. */
    JSONObject summary(File article) {
        Row row = row(article);
        return row == null ? null : row.summary;
    }

    /** Whether the item's title, first post, or author holds query. */
    boolean titled(File article, String query) {
        Row row = row(article);
        return row != null && row.line().contains(query.toLowerCase(Locale.ROOT));
    }

    /** ReaderDocument.keys for a saved item, not to be changed. It rebuilds a summary that DocumentFiles.summary would. */
    Set<String> keys(File article, boolean shortLink) throws Exception {
        Row row = row(article);
        if (row == null || !ReaderDocument.currentSummary(row.summary)) row = new Row(DocumentFiles.summary(article));
        return row.keys(shortLink);
    }

    private Row row(File article) {
        File file = new File(article + ".meta");
        Kept<Row> kept = rows.get(article.getName());
        if (kept != null && kept.current(file)) return kept.value;
        try {
            Kept<Row> fresh = new Kept<>(file);
            fresh.value = new Row(new JSONObject(read(file)));
            // In memory a row takes about 1000 bytes more than its file.
            keep(rows, article.getName(), kept, fresh, fresh.length + 1000);
            return fresh.value;
        } catch (Exception e) { return null; }
    }

    /** ReaderDocument.findText for a saved item. */
    String find(File article, String query) throws Exception {
        Kept<List<String>> kept = texts.get(article.getName());
        if (kept != null && kept.current(article)) return ReaderDocument.findText(kept.value, query);
        Kept<List<String>> fresh = new Kept<>(article);
        fresh.value = ReaderDocument.searchable(new JSONObject(read(article)));
        keep(texts, article.getName(), kept, fresh, size(fresh.value));
        return ReaderDocument.findText(fresh.value, query);
    }

    /** Puts fresh, which takes size bytes, in the place of stale, if there is room. */
    private <T> void keep(Map<String, Kept<T>> all, String name, Kept<T> stale, Kept<T> fresh, long size) {
        fresh.size = size;
        if (stale != null && all.remove(name, stale)) held.addAndGet(-stale.size);
        if (held.get() + size > room) return;
        Kept<T> old = all.put(name, fresh);
        held.addAndGet(size - (old == null ? 0 : old.size));
    }

    void clear() {
        clear(rows);
        clear(texts);
    }

    private <T> void clear(Map<String, Kept<T>> all) {
        for (String name : all.keySet()) {
            Kept<T> gone = all.remove(name);
            if (gone != null) held.addAndGet(-gone.size);
        }
    }

    /** Android keeps a string in one byte a character when all are ASCII and else in two, plus about 32 for the string itself. */
    private static long size(List<String> text) {
        long size = 0;
        for (String part : text) size += 32 + (part.chars().allMatch(c -> c < 0x80) ? part.length() : 2L * part.length());
        return size;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
