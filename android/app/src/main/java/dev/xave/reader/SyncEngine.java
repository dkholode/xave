package dev.xave.reader;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One sync of the library with the shared folder. Each device keeps two sealed files there: a snapshot of its whole
 * library in LibraryBackup's format, and a small file of its reading progress, so reading further rewrites only the
 * small one. A sync takes in what changed in every other device's files since it last looked, then rewrites this device's
 * files where its own library or progress changed. Taking in only adds articles and moves progress forward, so syncing
 * again changes nothing, and devices settle once each has the others' articles.
 */
final class SyncEngine {
    static final String PREFIX = "xave-";
    static final String SUFFIX = ".xavesync";
    static final String PROGRESS = ".xaveprogress";
    private static final int ABOUT_BYTES = 4096;
    private static final int PROGRESS_BYTES = 16 * 1024 * 1024;
    private static final Pattern ARTICLE = Pattern.compile("[0-9a-f-]{36}\\.json");

    /** The shared folder. Names are plain file names in it. */
    interface Folder {
        List<Entry> list() throws Exception;
        InputStream read(String name) throws Exception;
        /** Replaces the file's content, creating it if needed. */
        OutputStream write(String name) throws Exception;
        void delete(String name) throws Exception;
    }

    static final class Entry {
        final String name;
        final long modified;
        final long size;

        Entry(String name, long modified, long size) {
            this.name = name;
            this.modified = modified;
            this.size = size;
        }

        String stamp() { return modified + ":" + size; }

        // A provider may round dates to seconds or omit them. Each write uses a fresh salt, even at the same size.
        String version(Folder folder, SyncCrypto.Key key) throws Exception {
            if (!isProgress(name) && modified > 0 && modified % 1000 != 0 && size >= 0) return stamp();
            try (InputStream in = folder.read(name)) {
                return hex(SyncCrypto.header(in, key));
            }
        }
    }

    static final class Result {
        int added;
        boolean received;
        boolean progressed;
        boolean published;
    }

    static String snapshot(String device) { return PREFIX + device + SUFFIX; }

    static String progress(String device) { return PREFIX + device + PROGRESS; }

    static boolean isSnapshot(String name) { return name.startsWith(PREFIX) && name.endsWith(SUFFIX); }

    private static boolean isProgress(String name) { return name.startsWith(PREFIX) && name.endsWith(PROGRESS); }

    /**
     * Syncs root's library with folder. positions holds this device's reading progress by article file name; progress taken
     * in from other devices is merged into it. scratch holds temporary files. Throws CancellationException when stopped
     * says to, between steps that leave the library whole.
     */
    static Result run(File root, Folder folder, SyncState state, Map<String, Float> positions, File scratch,
            BooleanSupplier stopped) throws Exception {
        return run(root, folder, state, positions, scratch, stopped, file -> false);
    }

    static Result run(File root, Folder folder, SyncState state, Map<String, Float> positions, File scratch,
            BooleanSupplier stopped, Predicate<File> inUse) throws Exception {
        SyncCrypto.Key key = new SyncCrypto.Key(hex(state.secret));
        Result result = new Result();
        Map<String, Float> before = new HashMap<>(positions);
        scratch.mkdirs();
        File plain = new File(scratch, "incoming.zip");
        File sealed = new File(scratch, "outgoing" + SUFFIX);
        try {
            Map<String, Entry> files = new TreeMap<>();
            for (Entry entry : folder.list()) if (isSnapshot(entry.name) || isProgress(entry.name)) files.put(entry.name, entry);
            Entry mine = files.remove(snapshot(state.device));
            Entry mineProgress = files.remove(progress(state.device));
            Set<String> deferred = new HashSet<>();

            for (Entry entry : files.values()) {
                if (!isSnapshot(entry.name)) continue;
                check(stopped);
                SyncState.Peer peer = state.peers.get(entry.name);
                if (peer == null) state.peers.put(entry.name, peer = new SyncState.Peer());
                try {
                    String stamp = entry.version(folder, key);
                    if (stamp.equals(state.seen.get(entry.name))) continue;
                    JSONObject about = take(folder, entry.name, key, plain, stopped);
                    synchronized (DocumentFiles.changing) {
                        try (InputStream in = new FileInputStream(plain)) {
                            result.added += LibraryBackup.read(in, root, LibraryBackup.TOTAL_BYTES, positions,
                                destinations(root, state), file -> {
                                    if (!inUse.test(file)) return false;
                                    deferred.add(entry.name);
                                    return true;
                                });
                        }
                    }
                    result.received = true;
                    peer.label = about.optString("label", "");
                    peer.written = about.optLong("written");
                    peer.problem = null;
                    if (!deferred.contains(entry.name)) state.seen.put(entry.name, stamp);
                } catch (SyncCrypto.WrongKey e) {
                    peer.problem = SyncState.WRONG_KEY;
                    state.seen.remove(entry.name);
                } catch (CancellationException | SecurityException e) {
                    throw e;
                } catch (Exception e) {
                    // A broken or partially transferred peer must not block other devices or our own upload.
                    peer.problem = SyncState.DAMAGED;
                }
            }
            Map<String, String> revisions = new TreeMap<>();
            Map<String, String> postsByName = new TreeMap<>();
            Map<String, String> local = posts(root, revisions, postsByName);
            for (Entry entry : files.values()) {
                // Progress read before its article arrived was passed over, so new articles mean reading it all again.
                if (!isProgress(entry.name)) continue;
                check(stopped);
                try {
                    String stamp = entry.version(folder, key);
                    if (!result.received && stamp.equals(state.seen.get(entry.name))) continue;
                    merge(root, readProgress(folder, entry.name, key), positions, local, revisions);
                    state.seen.put(entry.name, stamp);
                } catch (CancellationException | SecurityException e) {
                    throw e;
                } catch (Exception e) {
                    state.seen.remove(entry.name);
                }
            }
            result.progressed = !positions.equals(before);
            state.seen.keySet().retainAll(files.keySet());
            state.peers.keySet().retainAll(files.keySet());
            String[] names = new File(root, "library").list();
            if (names != null) for (String name : names) if (ARTICLE.matcher(name).matches()) state.known.add(name);
            state.knownPosts.addAll(local.keySet());

            check(stopped);
            String library = fingerprint(root);
            if (!library.equals(state.published) || mine == null || !mine.stamp().equals(state.own)) {
                try (OutputStream out = SyncCrypto.seal(new FileOutputStream(sealed), key)) {
                    byte[] about = new JSONObject().put("label", state.label).put("written", System.currentTimeMillis())
                        .toString().getBytes(StandardCharsets.UTF_8);
                    DataOutputStream header = new DataOutputStream(out);
                    header.writeInt(about.length);
                    header.write(about);
                    LibraryBackup.write(root, out, Collections.emptyMap());
                }
                check(stopped);
                // A copy cut off here reads as incomplete on other devices until the next sync writes it whole.
                try (InputStream in = new FileInputStream(sealed); OutputStream out = folder.write(snapshot(state.device))) {
                    copy(in, out, Long.MAX_VALUE, stopped);
                }
                state.published = library;
                state.own = stamp(folder, snapshot(state.device));
                result.published = true;
            }

            Map<String, Float> reading = new TreeMap<>();
            for (Map.Entry<String, Float> position : positions.entrySet()) {
                Float value = position.getValue();
                if (value != null && value > 0 && value <= 1 && new File(new File(root, "library"), position.getKey()).isFile())
                    reading.put(position.getKey(), value);
            }
            String progress = hex(MessageDigest.getInstance("SHA-256").digest(
                (reading + "\n" + postsByName + "\n" + revisions).getBytes(StandardCharsets.UTF_8)));
            if (!progress.equals(state.publishedProgress) || mineProgress == null || !mineProgress.stamp().equals(state.ownProgress)) {
                JSONObject values = new JSONObject();
                for (Map.Entry<String, Float> position : reading.entrySet()) values.put(position.getKey(), (double)position.getValue());
                JSONObject posts = new JSONObject();
                for (Map.Entry<String, String> post : postsByName.entrySet()) posts.put(post.getKey(), post.getValue());
                byte[] json = new JSONObject().put("positions", values).put("posts", posts)
                    .put("revisions", new JSONObject(revisions)).toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = SyncCrypto.seal(folder.write(progress(state.device)), key)) { out.write(json); }
                state.publishedProgress = progress;
                state.ownProgress = stamp(folder, progress(state.device));
                result.published = true;
            }
            return result;
        } finally {
            Files.deleteIfExists(plain.toPath());
            Files.deleteIfExists(sealed.toPath());
        }
    }

    private static String stamp(Folder folder, String name) throws Exception {
        for (Entry entry : folder.list()) if (entry.name.equals(name)) return entry.stamp();
        return null;
    }

    private static BiFunction<String, JSONObject, String> destinations(File root, SyncState state) {
        File library = new File(root, "library");
        Map<String, String> local = posts(root, null, null);
        Set<String> deletedPosts = new HashSet<>(state.knownPosts);
        deletedPosts.removeAll(local.keySet());
        return (name, doc) -> {
            if (new File(library, name).isFile()) return name;
            String post = doc.optBoolean("excerpt") ? null : ReaderDocument.postKey(doc.optString("source"));
            // A recapture replaces the filename, but peers still send notes under the previous name.
            if (state.known.contains(name)) return post == null ? null : local.get(post);
            if (post == null) return name;
            if (deletedPosts.contains(post)) return null;
            return local.computeIfAbsent(post, ignored -> name);
        };
    }

    // Authenticate the whole snapshot before opening the backup. Keep its original file names until restore.
    private static JSONObject take(Folder folder, String name, SyncCrypto.Key key, File plain, BooleanSupplier stopped) throws Exception {
        JSONObject about;
        try (InputStream raw = folder.read(name); InputStream in = SyncCrypto.open(raw, key)) {
            DataInputStream header = new DataInputStream(in);
            int length = header.readInt();
            if (length < 0 || length > ABOUT_BYTES) throw new SyncCrypto.Damaged("Snapshot is malformed");
            byte[] bytes = new byte[length];
            header.readFully(bytes);
            about = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            try (OutputStream out = new FileOutputStream(plain)) {
                // Allow the zip headers and central directory in addition to the expanded backup limit.
                copy(in, out, LibraryBackup.TOTAL_BYTES + 256L * LibraryBackup.MAX_ENTRIES, stopped);
            }
        }
        return about;
    }

    private static JSONObject readProgress(Folder folder, String name, SyncCrypto.Key key) throws Exception {
        try (InputStream raw = folder.read(name); InputStream in = SyncCrypto.open(raw, key)) {
            return new JSONObject(new String(ImageDownloads.readLimited(in, PROGRESS_BYTES, Long.MAX_VALUE), StandardCharsets.UTF_8));
        }
    }

    /**
     * Moves positions forward to another device's progress. An article that device saved under another name than this
     * one's, because each saved the post on its own, is matched by its post.
     */
    private static void merge(File root, JSONObject progress, Map<String, Float> positions,
            Map<String, String> local, Map<String, String> revisions) throws JSONException {
        JSONObject values = progress.optJSONObject("positions");
        JSONObject posts = progress.optJSONObject("posts");
        if (values == null) return;
        JSONObject remote = progress.getJSONObject("revisions");
        for (Iterator<String> names = values.keys(); names.hasNext();) {
            String name = names.next();
            float value = (float)values.optDouble(name, 0);
            if (!(value > 0 && value <= 1)) continue;
            String target = ARTICLE.matcher(name).matches() && new File(new File(root, "library"), name).isFile() ? name
                : posts == null || !posts.has(name) ? null : local.get(posts.getString(name));
            // Refreshing a followed thread moves the reader to the first change. An old 100% must not erase it.
            if (target != null && revisions.getOrDefault(target, "").equals(remote.optString(name)))
                positions.merge(target, value, Math::max);
        }
    }

    /** This device's articles by the post each saved. */
    private static Map<String, String> posts(File root, Map<String, String> revisions, Map<String, String> byName) {
        Map<String, String> posts = new HashMap<>();
        File[] articles = new File(root, "library").listFiles();
        if (articles != null) for (File article : articles) {
            if (!ARTICLE.matcher(article.getName()).matches()) continue;
            File summary = new File(article + ".meta");
            try {
                JSONObject doc = new JSONObject(new String(Files.readAllBytes((summary.isFile() ? summary : article).toPath()), StandardCharsets.UTF_8));
                if (revisions != null) {
                    String revision = doc.has("change") ? DocumentFiles.revision(doc) : doc.optString("revision");
                    if (!revision.isEmpty()) revisions.put(article.getName(), revision);
                }
                String post = doc.optBoolean("excerpt") ? null : ReaderDocument.postKey(doc.optString("source"));
                if (post != null) {
                    posts.put(post, article.getName());
                    if (byName != null) byName.put(article.getName(), post);
                }
            } catch (Exception | StackOverflowError ignored) { }
        }
        return posts;
    }

    private static void copy(InputStream in, OutputStream out, long limit, BooleanSupplier stopped) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        long size = 0;
        for (int n = in.read(buffer); n != -1; n = in.read(buffer)) {
            if ((size += n) > limit) throw new Exception("Snapshot exceeds size limit");
            out.write(buffer, 0, n);
            check(stopped);
        }
    }

    private static void check(BooleanSupplier stopped) {
        if (stopped.getAsBoolean()) throw new CancellationException();
    }

    /**
     * Stands for what this device's snapshot would hold, read from file names, sizes, and times rather than contents, so
     * an unchanged library can be told apart without writing a snapshot.
     */
    static String fingerprint(File root) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        File[] articles = new File(root, "library").listFiles();
        if (articles != null) {
            Arrays.sort(articles);
            for (File article : articles) {
                if (!article.isFile() || !ARTICLE.matcher(article.getName()).matches()) continue;
                digest.update((article.getName() + " " + article.length() + " " + article.lastModified() + "\n").getBytes(StandardCharsets.UTF_8));
                File notes = ReadingNotes.file(article);
                if (notes.isFile()) digest.update(Files.readAllBytes(notes.toPath()));
                File[] images = DocumentFiles.images(article).listFiles();
                if (images == null) continue;
                Arrays.sort(images);
                for (File image : images) digest.update((image.getName() + " " + image.length() + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }
        return hex(digest.digest());
    }

    static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) text.append(String.format("%02x", b));
        return text.toString();
    }

    static byte[] hex(String text) {
        byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte)Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        return bytes;
    }
}
