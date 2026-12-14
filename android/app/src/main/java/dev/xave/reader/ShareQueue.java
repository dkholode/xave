package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.json.JSONObject;

/**
 * Links shared with "Xave later", one per line, kept until they save. A line ends with a tab and a count once saving it
 * in the background has failed.
 */
final class ShareQueue {
    /** Failed background tries after which a link waits for Xave to open, which shows why it didn't save. */
    static final int TRIES = 3;
    // The share target, the library, and the background capture can all write the file, and they run in one process.
    private static final Object lock = new Object();
    private final File file;

    ShareQueue(File filesDir) {
        file = new File(filesDir, "shared-later.txt");
    }

    /**
     * Queues link, unless a link to the same post is already waiting, which the background then tries again. Returns
     * whether it was queued.
     */
    boolean add(String link) throws Exception {
        synchronized (lock) {
            Map<String, Integer> waiting = read();
            for (Map.Entry<String, Integer> queued : waiting.entrySet()) {
                if (!Objects.equals(ReaderDocument.postKey(queued.getKey()), ReaderDocument.postKey(link))) continue;
                if (queued.setValue(0) != 0) write(waiting);
                return false;
            }
            waiting.put(link, 0);
            write(waiting);
            return true;
        }
    }

    /** A stored post stays queued until its linked pages have been tried and their writes have finished. */
    static List<String> finishedPosts(List<JSONObject> items, int tried, boolean writing, boolean discard) {
        List<String> done = new ArrayList<>();
        for (int i = 0; i < items.size();) {
            JSONObject post = items.get(i++);
            while (i < items.size() && items.get(i).optBoolean("linked")) i++;
            if (i > tried ? discard : !writing && post.optBoolean("stored")) done.add(post.optString("url"));
        }
        return done;
    }

    List<String> links() throws Exception {
        synchronized (lock) {
            return new ArrayList<>(read().keySet());
        }
    }

    /** The links the background still tries: those that failed fewer than TRIES times there. */
    List<String> retryable() throws Exception {
        synchronized (lock) {
            List<String> links = new ArrayList<>();
            for (Map.Entry<String, Integer> queued : read().entrySet()) if (queued.getValue() < TRIES) links.add(queued.getKey());
            return links;
        }
    }

    /** Counts a background try that failed for now, such as a page that didn't load. */
    void failed(String link) throws Exception {
        synchronized (lock) {
            Map<String, Integer> waiting = read();
            if (waiting.containsKey(link)) { waiting.put(link, waiting.get(link) + 1); write(waiting); }
        }
    }

    /** Leaves link for Xave to save when it opens, since trying again in the background wouldn't save it. */
    void giveUp(String link) throws Exception {
        synchronized (lock) {
            Map<String, Integer> waiting = read();
            if (waiting.containsKey(link)) { waiting.put(link, TRIES); write(waiting); }
        }
    }

    void remove(Collection<String> done) throws Exception {
        synchronized (lock) {
            Map<String, Integer> waiting = read();
            if (waiting.keySet().removeAll(done)) write(waiting);
        }
    }

    /** Each link, in the order shared, with its failed background tries. */
    private Map<String, Integer> read() throws Exception {
        Map<String, Integer> waiting = new LinkedHashMap<>();
        if (!file.isFile()) return waiting;
        for (String line : new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\n")) {
            String[] parts = line.split("\t", 2);
            String link = parts[0].trim();
            if (link.isEmpty() || waiting.containsKey(link)) continue;
            int tries;
            try { tries = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 0; } catch (NumberFormatException e) { tries = 0; }
            waiting.put(link, tries);
        }
        return waiting;
    }

    private void write(Map<String, Integer> waiting) throws Exception {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Integer> queued : waiting.entrySet()) {
            text.append(queued.getKey());
            if (queued.getValue() > 0) text.append('\t').append(queued.getValue());
            text.append('\n');
        }
        DocumentFiles.writeAtomic(file, text.toString());
    }
}
