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
    // Rows and text past this are read from storage for each search or link lookup. Link keys aren't counted, being small
    // beside their rows.
    private static final long MAX_TEXT = 8_000_000;

    /** A file's contents, with the date and length it had before it was read, so one replaced meanwhile is read again. */
    private static final class Kept<T> {
        final long modified, length;
        T value;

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
            if (kept != null && rows.remove(article.getName(), kept)) held.addAndGet(-kept.length);
            if (held.get() + fresh.length <= MAX_TEXT) {
                Kept<Row> old = rows.put(article.getName(), fresh);
                held.addAndGet(fresh.length - (old == null ? 0 : old.length));
            }
            return fresh.value;
        } catch (Exception e) { return null; }
    }

    /** ReaderDocument.findText for a saved item. */
    String find(File article, String query) throws Exception {
        Kept<List<String>> kept = texts.get(article.getName());
        if (kept != null && kept.current(article)) return ReaderDocument.findText(kept.value, query);
        Kept<List<String>> fresh = new Kept<>(article);
        fresh.value = ReaderDocument.searchable(new JSONObject(read(article)));
        if (kept != null && texts.remove(article.getName(), kept)) held.addAndGet(-size(kept.value));
        if (held.get() + size(fresh.value) <= MAX_TEXT) {
            Kept<List<String>> old = texts.put(article.getName(), fresh);
            held.addAndGet(size(fresh.value) - (old == null ? 0 : size(old.value)));
        }
        return ReaderDocument.findText(fresh.value, query);
    }

    void clear() {
        for (String name : rows.keySet()) {
            Kept<Row> gone = rows.remove(name);
            if (gone != null) held.addAndGet(-gone.length);
        }
        for (String name : texts.keySet()) {
            Kept<List<String>> gone = texts.remove(name);
            if (gone != null) held.addAndGet(-size(gone.value));
        }
    }

    private static long size(List<String> text) {
        long size = 0;
        for (String part : text) size += part.length();
        return size;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
