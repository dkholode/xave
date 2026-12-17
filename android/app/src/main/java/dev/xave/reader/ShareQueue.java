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
 * in the background has failed, and then with a tab and a file name once its post is stored and its linked pages wait.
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
            Map<String, Entry> waiting = read();
            for (Map.Entry<String, Entry> queued : waiting.entrySet()) {
                if (!Objects.equals(ReaderDocument.postKey(queued.getKey()), ReaderDocument.postKey(link))) continue;
                if (queued.getValue().tries != 0) { queued.getValue().tries = 0; write(waiting); }
                return false;
            }
            waiting.put(link, new Entry(0, null));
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
            for (Map.Entry<String, Entry> queued : read().entrySet()) if (queued.getValue().tries < TRIES) links.add(queued.getKey());
            return links;
        }
    }

    /** Counts a background try that failed for now, such as a page that didn't load. */
    void failed(String link) throws Exception {
        synchronized (lock) {
            Map<String, Entry> waiting = read();
            if (waiting.containsKey(link)) { waiting.get(link).tries++; write(waiting); }
        }
    }

    /** Leaves link for Xave to save when it opens, since trying again in the background wouldn't save it. */
    void giveUp(String link) throws Exception {
        synchronized (lock) {
            Map<String, Entry> waiting = read();
            if (waiting.containsKey(link)) { waiting.get(link).tries = TRIES; write(waiting); }
        }
    }

    /** Notes that link's post is stored as file while its linked pages wait, so it can give way to them once they're tried. */
    void stored(String link, File file) throws Exception {
        synchronized (lock) {
            Map<String, Entry> waiting = read();
            if (waiting.containsKey(link)) { waiting.get(link).post = file.getName(); write(waiting); }
        }
    }

    /** The name of the file a queued link's post was stored as by saving it from the queue, or null. */
    String storedAs(String link) throws Exception {
        synchronized (lock) {
            Entry queued = read().get(link);
            return queued == null ? null : queued.post;
        }
    }

    void remove(Collection<String> done) throws Exception {
        synchronized (lock) {
            Map<String, Entry> waiting = read();
            if (waiting.keySet().removeAll(done)) write(waiting);
        }
    }

    private static final class Entry {
        int tries;
        String post;
        Entry(int tries, String post) { this.tries = tries; this.post = post; }
    }

    /** Each link, in the order shared, with its failed background tries and its stored post. */
    private Map<String, Entry> read() throws Exception {
        Map<String, Entry> waiting = new LinkedHashMap<>();
        if (!file.isFile()) return waiting;
        for (String line : new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\n")) {
            String[] parts = line.split("\t", 3);
            String link = parts[0].trim();
            if (link.isEmpty() || waiting.containsKey(link)) continue;
            int tries;
            try { tries = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 0; } catch (NumberFormatException e) { tries = 0; }
            String post = parts.length > 2 ? parts[2].trim() : "";
            waiting.put(link, new Entry(tries, post.isEmpty() ? null : post));
        }
        return waiting;
    }

    private void write(Map<String, Entry> waiting) throws Exception {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Entry> queued : waiting.entrySet()) {
            Entry entry = queued.getValue();
            text.append(queued.getKey());
            if (entry.tries > 0 || entry.post != null) text.append('\t').append(entry.tries);
            if (entry.post != null) text.append('\t').append(entry.post);
            text.append('\n');
        }
        DocumentFiles.writeAtomic(file, text.toString());
    }
}
