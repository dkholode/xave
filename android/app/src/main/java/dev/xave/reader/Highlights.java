package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Highlights and their notes, one file per article in files/notes. A file keys on the post its source names, since a recapture
 * saves the article under a new name, and on the article's name when it has no source.
 */
final class Highlights {
    private static final int CONTEXT = 32;
    // Chromium cuts a selection's text to this many characters and adds an ellipsis.
    private static final int SELECTION_LIMIT = 1000;
    private static final int TITLE_LIMIT = 120;

    /** files/notes beside files/library. */
    static File dir(File filesDir) {
        return new File(filesDir, "notes");
    }

    /**
     * Places a selection from the reader in passages, as {quote, prefix, suffix, at}, or returns null. The quote is
     * passages' own text. A selection can run into lines the reader shows around the article, such as its title, so when
     * the whole selection isn't there, the longest run of its lines that is wins. Repeats go to the one nearest near.
     */
    static JSONObject anchor(String passages, String selected, float near) {
        if (selected.length() > SELECTION_LIMIT && selected.endsWith("…")) selected = selected.substring(0, selected.length() - 1);
        // The cut can fall inside a character such as an emoji, leaving half of it.
        if (!selected.isEmpty() && Character.isHighSurrogate(selected.charAt(selected.length() - 1))) selected = selected.substring(0, selected.length() - 1);
        Text text = new Text(passages);
        List<String> lines = new ArrayList<>();
        for (String line : selected.split("\n")) {
            String kept = new Text(line).chars;
            if (!kept.isEmpty()) lines.add(kept);
        }
        // A line the article lacks can't be inside a run it has, so runs only span lines it has.
        List<int[]> runs = new ArrayList<>();
        for (int from = 0; from < lines.size(); from++) {
            int length = 0;
            for (int to = from; to < lines.size() && text.chars.contains(lines.get(to)); to++) {
                length += lines.get(to).length();
                runs.add(new int[]{from, to + 1, length});
            }
        }
        Collections.sort(runs, (a, b) -> b[2] - a[2]);
        double target = near * passages.length();
        for (int[] run : runs) {
            StringBuilder needle = new StringBuilder();
            for (int i = run[0]; i < run[1]; i++) needle.append(lines.get(i));
            int best = -1;
            for (int i = text.chars.indexOf(needle.toString()); i >= 0; i = text.chars.indexOf(needle.toString(), i + 1)) {
                if (best < 0 || Math.abs(text.at[i] - target) < Math.abs(text.at[best] - target)) best = i;
            }
            if (best < 0) continue;
            int start = text.at[best];
            int end = text.at[best + needle.length() - 1] + 1;
            Map<String, Object> highlight = new LinkedHashMap<>();
            highlight.put("quote", passages.substring(start, end));
            highlight.put("prefix", passages.substring(Math.max(0, start - CONTEXT), start));
            highlight.put("suffix", passages.substring(end, Math.min(passages.length(), end + CONTEXT)));
            highlight.put("at", start);
            return new JSONObject(highlight);
        }
        return null;
    }

    /**
     * Where a saved highlight is now in passages, or -1. Among several places its quote occurs, the one whose text before
     * and after agrees most with the saved prefix and suffix wins, then the one nearest where it was.
     */
    static int resolve(String passages, JSONObject highlight) {
        int at = highlight.optInt("at", -1);
        String quote = highlight.optString("quote");
        String needle = new Text(quote).chars;
        if (at < 0 || needle.isEmpty()) return -1;
        if (passages.startsWith(quote, at)) return at;
        Text text = new Text(passages);
        String prefix = new Text(highlight.optString("prefix")).chars;
        String suffix = new Text(highlight.optString("suffix")).chars;
        int best = -1;
        int bestScore = -1;
        for (int i = text.chars.indexOf(needle); i >= 0; i = text.chars.indexOf(needle, i + 1)) {
            int score = 0;
            while (score < prefix.length() && i - 1 - score >= 0
                && text.chars.charAt(i - 1 - score) == prefix.charAt(prefix.length() - 1 - score)) score++;
            int after = i + needle.length();
            for (int s = 0; s < suffix.length() && after + s < text.chars.length() && text.chars.charAt(after + s) == suffix.charAt(s); s++) score++;
            int start = text.at[i];
            if (score > bestScore || score == bestScore && Math.abs(start - at) < Math.abs(best - at)) {
                best = start;
                bestScore = score;
            }
        }
        return best;
    }

    /** End offset in passages of the quote resolve found at start, whose spacing there can differ from the saved quote's. */
    static int end(String passages, int start, JSONObject highlight) {
        String quote = highlight.optString("quote");
        if (passages.startsWith(quote, start)) return start + quote.length();
        Text text = new Text(passages);
        int i = 0;
        while (text.at[i] < start) i++;
        return text.at[i + new Text(highlight.optString("quote")).chars.length() - 1] + 1;
    }

    /** The passage, or a figure's caption, your note, then what it's from and its link. */
    static String shareText(JSONObject group, JSONObject highlight) {
        List<String> parts = new ArrayList<>();
        String quote = highlight.optString("quote");
        if (!figure(highlight)) parts.add("\"" + quote + "\"");
        else if (!quote.isEmpty()) parts.add(quote);
        String note = highlight.optString("note");
        if (!note.isEmpty()) parts.add(note);
        String source = group.optString("source");
        parts.add(from(group) + (source.isEmpty() ? "" : "\n" + source));
        return String.join("\n\n", parts);
    }

    /** Several of an article's highlights: what they're from once at the top, each passage with any note, the link at the end. */
    static String shareText(JSONObject group, List<JSONObject> highlights) {
        if (highlights.size() == 1) return shareText(group, highlights.get(0));
        StringBuilder text = new StringBuilder(from(group));
        for (JSONObject highlight : highlights) {
            String quote = highlight.optString("quote");
            text.append("\n\n").append(!figure(highlight) ? "\"" + quote + "\"" : quote.isEmpty() ? "[Figure]" : "[Figure] " + quote);
            String note = highlight.optString("note");
            if (!note.isEmpty()) text.append("\nNote: ").append(note);
        }
        String source = group.optString("source");
        return source.isEmpty() ? text.toString() : text.append("\n\n").append(source).toString();
    }

    private static boolean figure(JSONObject highlight) {
        return "figure".equals(highlight.optString("kind"));
    }

    /** A post's @handle, since a thread's title is its first post, or else the article's title. */
    private static String from(JSONObject group) {
        java.util.regex.Matcher thread = ReaderDocument.THREAD_TITLE.matcher(group.optString("detail"));
        String title = thread.lookingAt() ? "@" + thread.group(1) : group.optString("title");
        return title.length() > TITLE_LIMIT ? title.substring(0, TITLE_LIMIT - 1) + "…" : title;
    }

    /** The opening words of a quote, which the reader's Find can match: its first paragraph, cut at a word by 60 chars. */
    static String findable(String quote) {
        String line = quote.trim().split("\n", 2)[0].trim();
        if (line.length() <= 60) return line;
        int cut = line.lastIndexOf(' ', 60);
        return line.substring(0, cut > 20 ? cut : 60);
    }

    /**
     * How many times words show on the reader's page above a highlight at in passages: in the title, the text before it,
     * and the captions and links between, which passages leave out. For a figure, file is its image, where counting stops.
     */
    static int findSteps(JSONObject doc, String passages, int at, String file, String words) {
        java.util.regex.Matcher thread = ReaderDocument.THREAD_TITLE.matcher(doc.optString("title"));
        int steps = occurrences(thread.matches() ? "@" + thread.group(1) : doc.optString("title"), words)
            + occurrences(passages.substring(0, at), words);
        JSONArray blocks = doc.optJSONArray("blocks");
        int[] starts = Passages.starts(doc);
        // Captions and links seen since the last passage, which are above the highlight once a passage at or before it follows.
        int between = 0;
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null) continue;
            String kind = block.optString("kind");
            if (file != null && "image".equals(kind) && file.equals(block.optString("file"))) return steps + between;
            if (starts[i] >= 0) {
                if (starts[i] > at) break;
                steps += between;
                between = 0;
            } else if ("image".equals(kind) && !"Image".equals(block.optString("text"))) {
                between += occurrences(block.optString("text"), words);
            } else if ("link".equals(kind) && !thread.matches() && ReaderDocument.webUrl(block.optString("url"))) {
                between += occurrences(ReaderDocument.plainText(block), words);
            }
        }
        return steps;
    }

    /** How many times words occur in text, ignoring case as the reader's Find does. */
    static int occurrences(String text, String words) {
        String haystack = text.toLowerCase(java.util.Locale.ROOT), needle = words.toLowerCase(java.util.Locale.ROOT);
        int count = 0;
        if (!needle.isEmpty()) for (int at = haystack.indexOf(needle); at >= 0; at = haystack.indexOf(needle, at + 1)) count++;
        return count;
    }

    /** The highlight in group, which may be null, with the same quote at the same place as highlight, or null. */
    static JSONObject same(JSONObject group, JSONObject highlight) {
        JSONArray highlights = group == null ? null : group.optJSONArray("highlights");
        for (int i = 0; highlights != null && i < highlights.length(); i++) {
            JSONObject stored = highlights.optJSONObject(i);
            if (stored != null && stored.optInt("at", -1) == highlight.optInt("at", -1)
                && stored.optString("quote").equals(highlight.optString("quote"))) return stored;
        }
        return null;
    }

    /** Adds highlight to the article's file, made if it has none, and returns the file's name. */
    static synchronized String add(File dir, JSONObject doc, String articleName, JSONObject highlight) throws Exception {
        JSONObject group = group(dir, doc, articleName);
        return add(dir, group != null ? group : newGroup(), doc, articleName, highlight);
    }

    /**
     * Adds a figure highlight with its own copy of image, so the figure outlives the article being refreshed or deleted.
     * The copy is made before the file names it, so the file never points at a missing image.
     */
    static synchronized String addFigure(File dir, JSONObject doc, String articleName, JSONObject highlight, File image) throws Exception {
        JSONObject group = group(dir, doc, articleName);
        if (group == null) group = newGroup();
        File copy = copy(image, figures(dir, group.getString("name")));
        try {
            return add(dir, group, doc, articleName, highlight.put("image", copy.getName()));
        } catch (Exception e) {
            Files.deleteIfExists(copy.toPath());
            throw e;
        }
    }

    /** A figure highlight's copy of its image, or null for a text highlight. */
    static File image(File dir, String group, JSONObject highlight) {
        String image = highlight.optString("image");
        return ReaderDocument.imageFile(image) ? new File(figures(dir, group), image) : null;
    }

    /** The folder of a file's figure images, named after it. */
    static File figures(File dir, String group) {
        return new File(dir, group.replaceFirst("\\.json$", ""));
    }

    private static JSONObject newGroup() throws JSONException {
        return new JSONObject().put("name", UUID.randomUUID() + ".json").put("highlights", new JSONArray());
    }

    /** Copies image into folder under the lowest free name, keeping its extension. */
    private static File copy(File image, File folder) throws Exception {
        String name = image.getName();
        String extension = name.substring(name.lastIndexOf('.') + 1);
        if (!extension.matches(ReaderDocument.IMAGE_TYPES)) throw new IllegalArgumentException("Not an image: " + name);
        folder.mkdirs();
        for (int n = 0; n < 1000; n++) {
            File copy = new File(folder, n + "." + extension);
            if (copy.exists()) continue;
            Files.copy(image.toPath(), copy.toPath());
            return copy;
        }
        throw new java.io.IOException("No free image name in " + folder);
    }

    private static String add(File dir, JSONObject group, JSONObject doc, String articleName, JSONObject highlight) throws Exception {
        String name = (String) group.remove("name");
        JSONObject summary = ReaderDocument.summary(doc);
        group.put("source", doc.optString("source")).put("article", articleName)
            .put("title", summary.optString("title")).put("detail", summary.optString("detail"));
        group.getJSONArray("highlights").put(highlight.put("id", UUID.randomUUID().toString()).put("created", System.currentTimeMillis()));
        dir.mkdirs();
        DocumentFiles.writeAtomic(new File(dir, name), group.toString());
        return name;
    }

    /** Sets a highlight's note, or with "" clears it. */
    static synchronized void setNote(File dir, String group, String id, String note) throws Exception {
        File file = new File(dir, group);
        JSONObject stored = new JSONObject(read(file));
        JSONArray highlights = stored.getJSONArray("highlights");
        for (int i = 0; i < highlights.length(); i++) {
            JSONObject highlight = highlights.optJSONObject(i);
            if (highlight == null || !id.equals(highlight.optString("id"))) continue;
            if (note.isEmpty()) highlight.remove("note");
            else highlight.put("note", note);
            DocumentFiles.writeAtomic(file, stored.toString());
            return;
        }
    }

    /** Removes a highlight with its figure image, and the file with its figures folder once it holds none. */
    static synchronized void remove(File dir, String group, String id) throws Exception {
        File file = new File(dir, group);
        JSONObject stored = new JSONObject(read(file));
        JSONArray highlights = stored.getJSONArray("highlights");
        List<File> images = new ArrayList<>();
        for (int i = 0; i < highlights.length(); i++) {
            JSONObject highlight = highlights.optJSONObject(i);
            if (highlight == null || !id.equals(highlight.optString("id"))) continue;
            File image = image(dir, group, highlight);
            if (image != null) images.add(image);
            highlights.remove(i--);
        }
        if (highlights.length() == 0) {
            Files.deleteIfExists(file.toPath());
            File[] files = figures(dir, group).listFiles();
            if (files != null) for (File image : files) Files.deleteIfExists(image.toPath());
            Files.deleteIfExists(figures(dir, group).toPath());
            return;
        }
        DocumentFiles.writeAtomic(file, stored.toString());
        for (File image : images) Files.deleteIfExists(image.toPath());
    }

    /** The article's highlights with the file's "name", matched by its source, or by its name when it has none. */
    static JSONObject group(File dir, JSONObject doc, String articleName) {
        return new Index(stored(dir)).match(doc.optString("source"), articleName);
    }

    /** Highlight files read once, to look up an article's in. The first one added wins. */
    private static final class Index {
        final Map<String, JSONObject> names = new HashMap<>(), sources = new HashMap<>(), articles = new HashMap<>(), posts = new HashMap<>();
        // Working out a post's key is slow, so those of the files here wait for a source that none of them has.
        final List<JSONObject> unkeyed = new ArrayList<>();

        Index(List<JSONObject> groups) {
            for (JSONObject group : groups) add(group);
        }

        void add(JSONObject group) {
            names.putIfAbsent(group.optString("name"), group);
            sources.putIfAbsent(group.optString("source"), group);
            articles.putIfAbsent(group.optString("article"), group);
            unkeyed.add(group);
        }

        /** The one with this source, or else with another link to the same post, or, without a source, of this article. */
        JSONObject match(String source, String article) {
            if (source.isEmpty()) return article.isEmpty() ? null : articles.get(article);
            if (sources.containsKey(source)) return sources.get(source);
            for (JSONObject group : unkeyed) {
                String key = ReaderDocument.postKey(group.optString("source"));
                if (key != null) posts.putIfAbsent(key, group);
            }
            unkeyed.clear();
            return posts.get(ReaderDocument.postKey(source));
        }
    }

    /**
     * Every article's highlights with the file's "name", most recently highlighted first. Each lists its highlights in
     * reading order, then the ones that couldn't be placed in the order they were made.
     */
    static List<JSONObject> groups(File dir) {
        List<JSONObject> groups = new ArrayList<>();
        for (JSONObject group : stored(dir)) {
            JSONArray highlights = group.optJSONArray("highlights");
            if (highlights == null) continue;
            List<JSONObject> ordered = new ArrayList<>();
            for (int i = 0; i < highlights.length(); i++) if (highlights.optJSONObject(i) != null) ordered.add(highlights.optJSONObject(i));
            Collections.sort(ordered, (a, b) -> {
                int x = a.optInt("at", -1);
                int y = b.optInt("at", -1);
                if ((x < 0) != (y < 0)) return x < 0 ? 1 : -1;
                return x >= 0 ? Integer.compare(x, y) : Long.compare(a.optLong("created"), b.optLong("created"));
            });
            try { groups.add(group.put("highlights", new JSONArray(ordered))); } catch (JSONException unreadable) { }
        }
        Collections.sort(groups, (a, b) -> Long.compare(newest(b), newest(a)));
        return groups;
    }

    /**
     * Adds the highlights in from, the notes folder a backup was unpacked into, that aren't here yet, by id. Each named
     * file joins the file here with its name, its source, or, without a source, its article, or else becomes its own file.
     * A figure gets a copy of its image under a free name, and one whose image the backup lacks or another figure already
     * took is left out. If any file fails, nothing here changes. The caller has checked the files and images are within a
     * restore's limits.
     */
    static synchronized void merge(File dir, File from, List<String> names) throws Exception {
        // Each changed file's bytes before the restore, or null for a file the restore made.
        Map<File, byte[]> before = new LinkedHashMap<>();
        List<File> copies = new ArrayList<>();
        Set<File> used = new HashSet<>();
        try {
            Index here = new Index(stored(dir));
            for (String name : names) merge(here, dir, name, new JSONObject(read(new File(from, name))), from, before, copies, used);
        } catch (Exception e) {
            for (File copy : copies) {
                Files.deleteIfExists(copy.toPath());
                String[] left = copy.getParentFile().list();
                if (left != null && left.length == 0) Files.deleteIfExists(copy.getParentFile().toPath());
            }
            for (Map.Entry<File, byte[]> file : before.entrySet()) {
                if (file.getValue() == null) Files.deleteIfExists(file.getKey().toPath());
                else DocumentFiles.writeAtomic(file.getKey(), new String(file.getValue(), StandardCharsets.UTF_8));
            }
            throw e;
        }
    }

    private static void merge(Index here, File dir, String name, JSONObject backup, File from, Map<File, byte[]> before,
            List<File> copies, Set<File> used) throws Exception {
        JSONArray incoming = backup.optJSONArray("highlights");
        if (incoming == null) return;
        String source = backup.optString("source"), article = backup.optString("article");
        JSONObject group = here.names.get(name);
        if (group == null) group = here.match(source, article);
        boolean fresh = group == null;
        if (fresh) group = backup.put("name", name).put("highlights", new JSONArray());
        JSONArray highlights = group.getJSONArray("highlights");
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < highlights.length(); i++) {
            JSONObject highlight = highlights.optJSONObject(i);
            if (highlight != null) ids.add(highlight.optString("id"));
        }
        String target = (String) group.remove("name");
        boolean added = false;
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject highlight = incoming.optJSONObject(i);
            if (highlight == null || highlight.optString("id").isEmpty() || ids.contains(highlight.optString("id"))) continue;
            if (figure(highlight) || highlight.has("image")) {
                // Numbers are reused once a figure is removed, so the backup's name can belong to another image here.
                File image = image(from, name, highlight);
                if (image == null || !image.isFile() || !used.add(image)) continue;
                File copy = copy(image, figures(dir, target));
                copies.add(copy);
                highlight.put("image", copy.getName());
            }
            ids.add(highlight.optString("id"));
            highlights.put(highlight);
            added = true;
        }
        if (!added) {
            group.put("name", target);
            return;
        }
        File file = new File(dir, target);
        if (!before.containsKey(file)) before.put(file, file.isFile() ? Files.readAllBytes(file.toPath()) : null);
        dir.mkdirs();
        DocumentFiles.writeAtomic(file, group.toString());
        group.put("name", target);
        if (fresh) here.add(group);
    }

    private static long newest(JSONObject group) {
        long newest = 0;
        JSONArray highlights = group.optJSONArray("highlights");
        for (int i = 0; highlights != null && i < highlights.length(); i++) {
            JSONObject highlight = highlights.optJSONObject(i);
            if (highlight != null) newest = Math.max(newest, highlight.optLong("created"));
        }
        return newest;
    }

    /** Each readable file in dir, with its "name". */
    private static List<JSONObject> stored(File dir) {
        List<JSONObject> groups = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) {
            if (!file.isFile() || !file.getName().endsWith(".json")) continue;
            try { groups.add(new JSONObject(read(file)).put("name", file.getName())); } catch (Exception unreadable) { }
        }
        return groups;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * Text without its whitespace or Passages' " · " cell separators, and where in the original each char it kept sits.
     * The reader's selection spaces paragraphs and table cells unlike Passages, so matching happens here.
     */
    private static final class Text {
        final String chars;
        final int[] at;

        Text(String text) {
            StringBuilder kept = new StringBuilder();
            at = new int[text.length()];
            for (int i = 0; i < text.length(); i++) {
                if (space(text, i)) continue;
                at[kept.length()] = i;
                kept.append(text.charAt(i));
            }
            chars = kept.toString();
        }

        private static boolean space(String text, int i) {
            char c = text.charAt(i);
            if (c != '·') return blank(c);
            return i > 0 && i + 1 < text.length() && blank(text.charAt(i - 1)) && blank(text.charAt(i + 1));
        }

        // Character.isWhitespace leaves out the no-break spaces a web page is full of.
        private static boolean blank(char c) {
            return Character.isWhitespace(c) || Character.isSpaceChar(c);
        }
    }
}
