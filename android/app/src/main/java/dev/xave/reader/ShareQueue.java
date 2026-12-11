package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** Links shared with "Xave later", one per line, kept until Xave next opens and saves them. */
final class ShareQueue {
    // The share target and the library can both write the file, and they run in one process.
    private static final Object lock = new Object();
    private final File file;

    ShareQueue(File filesDir) {
        file = new File(filesDir, "shared-later.txt");
    }

    /** Queues link, unless a link to the same post is already waiting. Returns whether it was queued. */
    boolean add(String link) throws Exception {
        synchronized (lock) {
            List<String> links = links();
            for (String waiting : links) if (Objects.equals(ReaderDocument.postKey(waiting), ReaderDocument.postKey(link))) return false;
            links.add(link);
            write(links);
            return true;
        }
    }

    List<String> links() throws Exception {
        synchronized (lock) {
            List<String> links = new ArrayList<>();
            if (!file.isFile()) return links;
            for (String line : new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\n")) {
                if (!line.trim().isEmpty()) links.add(line.trim());
            }
            return links;
        }
    }

    void remove(Collection<String> done) throws Exception {
        synchronized (lock) {
            List<String> links = links();
            if (links.removeAll(done)) write(links);
        }
    }

    private void write(List<String> links) throws Exception {
        DocumentFiles.writeAtomic(file, links.isEmpty() ? "" : String.join("\n", links) + "\n");
    }
}
