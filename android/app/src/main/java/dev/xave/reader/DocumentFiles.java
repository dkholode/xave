package dev.xave.reader;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;

final class DocumentFiles {
    static final Object changing = new Object();

    static void writeAtomic(File file, String content) throws Exception {
        File temporary = File.createTempFile(file.getName() + ".", ".tmp", file.getParentFile());
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary)) {
                stream.write(content.getBytes(StandardCharsets.UTF_8));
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
        JSONObject summary = ReaderDocument.summary(document);
        if (document.has("change")) summary.put("revision", revision(document));
        writeAtomic(new File(file + ".meta"), summary.toString());
    }

    static String revision(JSONObject document) throws Exception {
        byte[] text = Passages.text(document).getBytes(StandardCharsets.UTF_8);
        return Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(text));
    }

    /** An article's images live in a folder named after it, beside the library folder. */
    static File images(File article) {
        File root = article.getParentFile().getParentFile();
        return new File(new File(root, "images"), article.getName().replaceFirst("\\.json$", ""));
    }

    static String dataUrl(File image) throws Exception {
        return "data:" + ReaderDocument.fileType(image.getName()) + ";base64,"
            + Base64.getEncoder().encodeToString(Files.readAllBytes(image.toPath()));
    }

    // A new revision must never overwrite the images the current article still references.
    static List<String> newNames(JSONObject doc, File staging, File images, List<String> names) throws Exception {
        List<String> renamed = new ArrayList<>();
        int n = 999;
        org.json.JSONArray blocks = doc.getJSONArray("blocks");
        for (String name : names) {
            if (!new File(images, name).exists()) {
                renamed.add(name);
                continue;
            }
            String next;
            do {
                if (n < 0) throw new java.io.IOException();
                next = n-- + name.substring(name.lastIndexOf('.'));
            } while (new File(images, next).exists() || names.contains(next));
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

    static void replace(File old, File saved) throws Exception {
        synchronized (changing) {
            if (!saved.isFile()) return;
            File notes = ReadingNotes.file(old);
            if (notes.isFile()) {
                String combined = ReadingNotes.combined(saved, Files.readAllBytes(notes.toPath()));
                if (combined != null) writeAtomic(ReadingNotes.file(saved), combined);
            }
            delete(old);
        }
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

    private static void removeUnusedImages(File root, String name) throws Exception {
        File article = new File(new File(root, "library"), name);
        if (article.exists() || new File(new File(root, "trash"), name).exists()) return;
        Files.deleteIfExists(ReadingNotes.file(article).toPath());
        File images = images(article);
        File[] files = images.listFiles();
        if (files != null) for (File image : files) Files.deleteIfExists(image.toPath());
        Files.deleteIfExists(images.toPath());
    }
}
