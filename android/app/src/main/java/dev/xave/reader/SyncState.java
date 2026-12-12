package dev.xave.reader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * This device's sync settings and what it remembers between syncs. It lives outside backups, since a copy restored onto
 * another phone would have two devices write one snapshot.
 */
final class SyncState {
    /** The sync code's secret, as hex. */
    String secret;
    /** Names this device's snapshot in the folder. */
    String device;
    String label;
    /** The folder, as the Storage Access Framework tree URI you chose. */
    String tree;
    String folder;
    boolean paused;
    long synced;
    /** Why the last sync failed, in words to show, or null after one that finished. */
    String error;
    /** Whether a notice about the current problem has been shown, so it shows once. */
    boolean noticed;
    /** What the library looked like when this device last wrote its snapshot. */
    String published;
    /** The folder's stamp on this device's snapshot after that write, which tells when it has been replaced or removed. */
    String own;
    /** The same two for this device's progress file. */
    String publishedProgress;
    String ownProgress;
    /** Each other snapshot's stamp when this device last took it in. */
    final Map<String, String> seen = new LinkedHashMap<>();
    /** Every article this device has held while syncing, so one deleted here isn't brought back by another device's copy. */
    final Set<String> known = new TreeSet<>();
    /** The posts those articles saved, by ReaderDocument.postKey, so one deleted here stays deleted when another device saved it too. */
    final Set<String> knownPosts = new TreeSet<>();
    final Map<String, Peer> peers = new LinkedHashMap<>();

    static final class Peer {
        String label;
        long written;
        /** WRONG_KEY or DAMAGED when this device couldn't take the snapshot in, or null. */
        String problem;
    }

    static final String WRONG_KEY = "wrong-key";
    static final String DAMAGED = "damaged";

    /** Returns null when sync isn't set up. */
    static SyncState load(File file) throws Exception {
        if (!file.isFile()) return null;
        JSONObject json = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        SyncState state = new SyncState();
        state.secret = json.getString("secret");
        state.device = json.getString("device");
        state.label = json.optString("label", "");
        state.tree = json.getString("tree");
        state.folder = json.optString("folder", "");
        state.paused = json.optBoolean("paused");
        state.synced = json.optLong("synced");
        state.error = json.has("error") ? json.getString("error") : null;
        state.noticed = json.optBoolean("noticed");
        state.published = json.has("published") ? json.getString("published") : null;
        state.own = json.has("own") ? json.getString("own") : null;
        state.publishedProgress = json.has("publishedProgress") ? json.getString("publishedProgress") : null;
        state.ownProgress = json.has("ownProgress") ? json.getString("ownProgress") : null;
        JSONObject seen = json.optJSONObject("seen");
        if (seen != null) for (Iterator<String> names = seen.keys(); names.hasNext();) {
            String name = names.next();
            state.seen.put(name, seen.getString(name));
        }
        JSONArray known = json.optJSONArray("known");
        if (known != null) for (int i = 0; i < known.length(); i++) state.known.add(known.getString(i));
        JSONArray posts = json.optJSONArray("knownPosts");
        if (posts != null) for (int i = 0; i < posts.length(); i++) state.knownPosts.add(posts.getString(i));
        JSONObject peers = json.optJSONObject("peers");
        if (peers != null) for (Iterator<String> names = peers.keys(); names.hasNext();) {
            String name = names.next();
            JSONObject about = peers.getJSONObject(name);
            Peer peer = new Peer();
            peer.label = about.optString("label", "");
            peer.written = about.optLong("written");
            peer.problem = about.has("problem") ? about.getString("problem") : null;
            state.peers.put(name, peer);
        }
        return state;
    }

    void save(File file) throws Exception {
        JSONObject json = new JSONObject().put("secret", secret).put("device", device).put("label", label).put("tree", tree)
            .put("folder", folder).put("paused", paused).put("synced", synced).put("noticed", noticed);
        if (error != null) json.put("error", error);
        if (published != null) json.put("published", published);
        if (own != null) json.put("own", own);
        if (publishedProgress != null) json.put("publishedProgress", publishedProgress);
        if (ownProgress != null) json.put("ownProgress", ownProgress);
        JSONObject seen = new JSONObject();
        for (Map.Entry<String, String> entry : this.seen.entrySet()) seen.put(entry.getKey(), entry.getValue());
        json.put("seen", seen);
        JSONArray known = new JSONArray();
        for (String name : this.known) known.put(name);
        json.put("known", known);
        JSONArray posts = new JSONArray();
        for (String post : knownPosts) posts.put(post);
        json.put("knownPosts", posts);
        JSONObject peers = new JSONObject();
        for (Map.Entry<String, Peer> entry : this.peers.entrySet()) {
            JSONObject about = new JSONObject().put("label", entry.getValue().label).put("written", entry.getValue().written);
            if (entry.getValue().problem != null) about.put("problem", entry.getValue().problem);
            peers.put(entry.getKey(), about);
        }
        json.put("peers", peers);
        file.getParentFile().mkdirs();
        DocumentFiles.writeAtomic(file, json.toString());
    }
}
