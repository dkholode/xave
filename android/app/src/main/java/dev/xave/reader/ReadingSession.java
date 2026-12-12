package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** A set of saved articles that fits a reading time: started ones first, then new ones, each group newest first. */
final class ReadingSession {
    static final int WORDS_PER_MINUTE = 220;
    private static final Pattern WORD = Pattern.compile("\\S+");

    final List<File> items;
    /** The estimated minutes left across items. */
    final int minutes;

    private ReadingSession(List<File> items, int minutes) {
        this.items = Collections.unmodifiableList(items);
        this.minutes = minutes;
    }

    /**
     * Plans a session from files, saved articles newest first, within minutes. positions holds each article's reading
     * position by file name, from 0 to 1. Finished articles and files that can't be read are left out, and an article
     * that doesn't fit the time left is skipped for shorter ones after it.
     */
    static ReadingSession plan(List<File> files, Map<String, Float> positions, int minutes) {
        return plan(files, positions, minutes, WORDS_PER_MINUTE, false);
    }

    static int pace(int previous, int words, long elapsed) {
        if (words < 30 || elapsed < 5000 || elapsed > 180000) return previous;
        float sample = words * 60000f / elapsed;
        if (sample < 60 || sample > 600) return previous;
        return Math.round((previous * 3 + sample) / 4);
    }

    static ReadingSession plan(List<File> files, Map<String, Float> positions, int minutes, int pace, boolean offline) {
        List<File> started = new ArrayList<>(), fresh = new ArrayList<>();
        for (File file : files) {
            String state = ReaderDocument.readState(positions.get(file.getName()));
            if (!"Read".equals(state)) ("New".equals(state) ? fresh : started).add(file);
        }
        started.addAll(fresh);
        List<File> items = new ArrayList<>();
        int total = 0;
        for (File file : started) {
            if (total == minutes) break;
            int words = words(file, offline);
            if (words < 0) continue;
            float unread = 1 - positions.getOrDefault(file.getName(), 0f);
            int need = Math.max(1, (int)Math.ceil(words * unread / pace));
            if (total + need > minutes) continue;
            items.add(file);
            total += need;
        }
        return new ReadingSession(items, total);
    }

    /** The words of file's text a reader reads through, without image descriptions or link blocks, or -1 if it can't be read. */
    private static int words(File file, boolean offline) {
        JSONObject document;
        try {
            document = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (Exception | StackOverflowError unreadable) {
            return -1;
        }
        JSONArray blocks = document.optJSONArray("blocks");
        if (blocks == null || blocks.length() == 0) return -1;
        if (offline) for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || !"image".equals(block.optString("kind"))) continue;
            String name = block.optString("file");
            if (!ReaderDocument.imageFile(name) || !new File(DocumentFiles.images(file), name).isFile()) return -1;
        }
        int count = count(Passages.text(document));
        return count == 0 ? -1 : count;
    }

    static int count(String text) {
        int words = 0;
        for (Matcher word = WORD.matcher(text); word.find(); ) if (!"·".equals(word.group())) words++;
        return words;
    }
}
