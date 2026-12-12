package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SyncEngineTest {
    private static final String X = "11111111-1111-1111-1111-111111111111";
    private static final String Y = "22222222-2222-2222-2222-222222222222";
    private static final String Z = "33333333-3333-3333-3333-333333333333";
    private static final byte[] CODE = SyncCrypto.newSecret();

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final Shared shared = new Shared();

    @Test public void repeatedSavesOfOnePostBringBothNotesAndTheRestOfTheLibrary() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        String copy = "44444444-4444-4444-4444-444444444444";
        phone.save(X, "An essay", "7");
        phone.save(Y, "An essay", "7");
        phone.save(Z, "Another article");
        reader.save(copy, "My copy", "7");
        ReadingNotes.change(new File(phone.root, "library/" + X + ".json"),
            new JSONObject().put("at", 0).put("quote", "An").put("note", "First"), false);
        ReadingNotes.change(new File(phone.root, "library/" + Y + ".json"),
            new JSONObject().put("at", 3).put("quote", "essay").put("note", "Second"), false);
        phone.positions.put(X + ".json", 0.75f);
        phone.positions.put(Y + ".json", 0.25f);
        phone.sync();
        assertEquals(1, reader.sync().added);
        assertTrue(reader.has(Z));
        assertFalse(reader.has(X));
        assertFalse(reader.has(Y));
        List<JSONObject> notes = ReadingNotes.read(new File(reader.root, "library/" + copy + ".json"));
        assertEquals(2, notes.size());
        assertEquals("First", notes.get(0).getString("note"));
        assertEquals("Second", notes.get(1).getString("note"));
        assertEquals(Float.valueOf(0.75f), reader.positions.get(copy + ".json"));
        assertEquals(2, new Device("tablet", CODE).sync().added);
    }

    @Test public void readingFurtherWithinOneFolderTimestampStillReachesTheOtherDevice() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "An essay");
        phone.positions.put(X + ".json", 0.25f);
        phone.sync();
        String progress = SyncEngine.progress("phone");
        shared.times.put(progress, 1700000000000L);
        reader.sync();
        phone.positions.put(X + ".json", 0.75f);
        phone.sync();
        shared.times.put(progress, 1700000000000L);
        reader.sync();
        assertEquals(Float.valueOf(0.75f), reader.positions.get(X + ".json"));
    }

    @Test public void anUnreadablePeerDoesNotBlockReceivingAndPublishingOtherSaves() throws Exception {
        Device broken = new Device("alpha", CODE);
        Device healthy = new Device("beta", CODE);
        Device reader = new Device("reader", CODE);
        broken.save(X, "Incomplete");
        healthy.save(Y, "Complete");
        reader.save(Z, "Local");
        healthy.sync();
        DocumentFiles.writeAtomic(ReadingNotes.file(new File(broken.root, "library/" + X + ".json")), "[{");
        broken.sync();
        reader.sync();
        assertFalse(reader.has(X));
        assertTrue(reader.has(Y));
        assertTrue(shared.files.containsKey(SyncEngine.snapshot("reader")));
    }

    @Test public void anImageFinishedAfterTheFirstSyncArrivesWithoutOverwritingLocalText() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "Story");
        File original = new File(phone.root, "library/" + X + ".json");
        File copy = new File(reader.root, "library/" + X + ".json");
        JSONObject doc = new JSONObject(new String(Files.readAllBytes(original.toPath()), StandardCharsets.UTF_8));
        JSONObject image = new JSONObject().put("kind", "image").put("url", "https://example.org/photo.jpg");
        doc.getJSONArray("blocks").put(image);
        DocumentFiles.writeAtomic(original, doc.toString());
        phone.sync();
        reader.sync();
        DocumentFiles.writeAtomic(copy, new JSONObject(doc.toString()).put("title", "My title").toString());
        DocumentFiles.images(original).mkdirs();
        Files.write(new File(DocumentFiles.images(original), "0.jpg").toPath(), new byte[]{1, 2, 3});
        image.put("file", "0.jpg");
        DocumentFiles.writeAtomic(original, doc.toString());
        phone.sync();
        reader.sync();
        JSONObject saved = new JSONObject(new String(Files.readAllBytes(copy.toPath()), StandardCharsets.UTF_8));
        assertEquals("My title", saved.getString("title"));
        String name = saved.getJSONArray("blocks").getJSONObject(1).optString("file");
        assertFalse(name.isEmpty());
        org.junit.Assert.assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(new File(DocumentFiles.images(copy), name).toPath()));
        phone.sync();
        assertFalse(reader.sync().published);
    }

    @Test public void aFollowedUpdateBringsImagesAndResumesProgressOnTheNewText() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "First", "7");
        reader.save(Y, "First", "7");
        reader.positions.put(Y + ".json", 1f);
        reader.sync();
        phone.sync();
        File original = new File(phone.root, "library/" + X + ".json");
        File copy = new File(reader.root, "library/" + Y + ".json");
        ReadingNotes.change(copy, new JSONObject().put("at", 0).put("quote", "First"), false);
        JSONObject doc = new JSONObject(new String(Files.readAllBytes(original.toPath()), StandardCharsets.UTF_8));
        doc.put("ancestors", new JSONArray().put(DocumentFiles.revision(doc)));
        doc.put("change", 7);
        doc.getJSONArray("blocks").put(new JSONObject().put("kind", "text").put("text", "New reply"))
            .put(new JSONObject().put("kind", "image").put("url", "https://example.org/a.jpg").put("file", "1.jpg"));
        DocumentFiles.images(original).mkdirs();
        Files.write(new File(DocumentFiles.images(original), "1.jpg").toPath(), new byte[]{1, 2, 3});
        DocumentFiles.writeAtomic(original, doc.toString());
        DocumentFiles.writeSummary(original, doc);
        phone.positions.put(X + ".json", 0.5f);
        phone.sync();
        SyncEngine.run(reader.root, shared, reader.state, reader.positions, new File(reader.root, "sync-scratch"),
            () -> false, copy::equals);
        assertEquals("First", Passages.text(new JSONObject(new String(Files.readAllBytes(copy.toPath()), StandardCharsets.UTF_8))));
        assertEquals(Float.valueOf(1f), reader.positions.get(Y + ".json"));
        reader.sync();
        assertEquals("First\n\nNew reply", Passages.text(new JSONObject(new String(Files.readAllBytes(copy.toPath()), StandardCharsets.UTF_8))));
        assertEquals("First", ReadingNotes.read(copy).get(0).getString("quote"));
        org.junit.Assert.assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(new File(DocumentFiles.images(copy), "1.jpg").toPath()));
        assertEquals(Float.valueOf(0.5f), reader.positions.get(Y + ".json"));
        reader.positions.put(Y + ".json", 0.8f);
        reader.sync();
        phone.sync();
        assertEquals(Float.valueOf(0.8f), phone.positions.get(X + ".json"));
        assertFalse(reader.sync().published);

        Device other = new Device("other", CODE);
        other.save(Z, "Independent edition", "7");
        other.sync();
        File local = new File(other.root, "library/" + Z + ".json");
        assertEquals("Independent edition", Passages.text(new JSONObject(new String(Files.readAllBytes(local.toPath()), StandardCharsets.UTF_8))));
    }

    @Test public void progressFromTheOriginalThreadCannotSkipNewReplies() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "First");
        phone.sync();
        reader.sync();
        File article = new File(phone.root, "library/" + X + ".json");
        JSONObject doc = new JSONObject(new String(Files.readAllBytes(article.toPath()), StandardCharsets.UTF_8));
        doc.getJSONArray("blocks").put(new JSONObject().put("kind", "text").put("text", "New reply"));
        doc.put("change", 7);
        DocumentFiles.writeAtomic(article, doc.toString());
        DocumentFiles.writeSummary(article, doc);
        phone.positions.put(X + ".json", 0.4f);
        reader.positions.put(X + ".json", 1f);
        reader.sync();
        phone.sync();
        assertEquals(Float.valueOf(0.4f), phone.positions.get(X + ".json"));
    }

    @Test public void aSelectionAndTheWholeArticleOnAnotherDeviceStaySeparate() throws Exception {
        Device desktop = new Device("desktop", CODE);
        Device reader = new Device("reader", CODE);
        desktop.save(X, "Excerpt", "12");
        File excerpt = new File(desktop.root, "library/" + X + ".json");
        JSONObject doc = new JSONObject(new String(java.nio.file.Files.readAllBytes(excerpt.toPath()),
            java.nio.charset.StandardCharsets.UTF_8)).put("excerpt", true);
        DocumentFiles.writeAtomic(excerpt, doc.toString());
        reader.save(Y, "The full text", "12");
        desktop.sync();
        reader.sync();
        assertTrue(reader.has(X));
        assertTrue(reader.has(Y));
        desktop.sync();
        assertTrue(desktop.has(Y));
    }

    @Test public void recaptureKeepsBothSetsOfHighlightsAndReceivesLaterEdits() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "An essay", "7");
        File old = new File(phone.root, "library/" + X + ".json");
        ReadingNotes.change(old, new JSONObject().put("at", 0).put("quote", "An").put("note", "First"), false);
        phone.sync();
        reader.sync();
        phone.save(Y, "An essay extended", "7");
        File saved = new File(phone.root, "library/" + Y + ".json");
        ReadingNotes.change(saved, new JSONObject().put("at", 9).put("quote", "extended"), false);
        DocumentFiles.replace(old, saved);
        assertFalse(phone.has(X));
        assertEquals(2, ReadingNotes.read(saved).size());
        assertEquals("First", ReadingNotes.read(saved).get(0).getString("note"));
        File peer = new File(reader.root, "library/" + X + ".json");
        ReadingNotes.change(peer, ReadingNotes.read(peer).get(0).put("note", "Edited elsewhere"), false);
        reader.sync();
        phone.sync();
        assertEquals("Edited elsewhere", ReadingNotes.read(saved).get(0).getString("note"));
        assertFalse(phone.has(X));
    }

    @Test public void highlightsFollowTheSamePostAcrossIndependentSavesAndSettle() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "An essay", "7");
        reader.save(Y, "An essay", "7");
        File original = new File(phone.root, "library/" + X + ".json");
        File copy = new File(reader.root, "library/" + Y + ".json");
        phone.sync();
        reader.sync();
        JSONObject note = new JSONObject().put("at", 3).put("quote", "essay").put("note", "Read at lunch");
        ReadingNotes.change(original, note, false);
        phone.sync();
        reader.sync();
        assertEquals(1, ReadingNotes.read(copy).size());
        assertEquals("Read at lunch", ReadingNotes.read(copy).get(0).getString("note"));
        assertFalse(reader.has(X));
        phone.sync();
        assertFalse(reader.sync().published);
        ReadingNotes.change(copy, ReadingNotes.read(copy).get(0), true);
        reader.sync();
        phone.sync();
        assertTrue(ReadingNotes.read(original).isEmpty());
    }

    /** A folder the devices share, which stamps each write with a new time as a synced folder would. */
    private static final class Shared implements SyncEngine.Folder {
        final Map<String, byte[]> files = new TreeMap<>();
        final Map<String, Long> times = new HashMap<>();
        long clock;
        int writes;

        @Override public List<SyncEngine.Entry> list() {
            List<SyncEngine.Entry> entries = new ArrayList<>();
            for (Map.Entry<String, byte[]> file : files.entrySet())
                entries.add(new SyncEngine.Entry(file.getKey(), times.get(file.getKey()), file.getValue().length));
            return entries;
        }

        @Override public InputStream read(String name) { return new ByteArrayInputStream(files.get(name)); }

        @Override public OutputStream write(String name) {
            return new ByteArrayOutputStream() {
                @Override public void close() { put(name, toByteArray()); writes++; }
            };
        }

        @Override public void delete(String name) { files.remove(name); }

        void put(String name, byte[] bytes) {
            files.put(name, bytes);
            times.put(name, ++clock);
        }
    }

    private final class Device {
        final File root;
        final SyncState state = new SyncState();
        final Map<String, Float> positions = new HashMap<>();

        Device(String name, byte[] code) throws Exception {
            root = temporary.newFolder(name);
            state.secret = SyncEngine.hex(code);
            state.device = name;
            state.label = name;
        }

        void save(String id, String title) throws Exception {
            save(id, title, id.substring(0, 1));
        }

        void save(String id, String title, String status) throws Exception {
            File library = new File(root, "library");
            library.mkdirs();
            JSONObject doc = new JSONObject().put("title", title).put("source", "https://x.com/bob/status/" + status)
                .put("blocks", new JSONArray().put(new JSONObject().put("kind", "text").put("text", title)));
            DocumentFiles.writeAtomic(new File(library, id + ".json"), doc.toString());
        }

        boolean has(String id) { return new File(new File(root, "library"), id + ".json").isFile(); }

        SyncEngine.Result sync() throws Exception {
            return SyncEngine.run(root, shared, state, positions, new File(root, "sync-scratch"), () -> false);
        }
    }

    @Test public void devicesEndUpWithEachOthersArticles() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "Saved on the phone");
        reader.save(Y, "Saved on the reader");
        phone.sync();
        assertEquals(1, reader.sync().added);
        assertEquals(1, phone.sync().added);
        assertTrue(phone.has(X) && phone.has(Y) && reader.has(X) && reader.has(Y));
    }

    @Test public void progressMovesForwardOnEveryDeviceAndNeverBack() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "One");
        phone.save(Y, "Two");
        phone.sync();
        reader.sync();
        phone.positions.put(X + ".json", 0.9f);
        reader.positions.put(Y + ".json", 0.6f);
        phone.positions.put(Y + ".json", 0.2f);
        phone.sync();
        assertTrue(reader.sync().progressed);
        phone.sync();
        assertEquals(Float.valueOf(0.9f), reader.positions.get(X + ".json"));
        assertEquals(Float.valueOf(0.6f), reader.positions.get(Y + ".json"));
        assertEquals(Float.valueOf(0.6f), phone.positions.get(Y + ".json"));
    }

    @Test public void devicesSettleAndSyncingAgainWritesNothing() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "One");
        reader.save(Y, "Two");
        phone.positions.put(X + ".json", 0.5f);
        for (int round = 0; round < 3; round++) { phone.sync(); reader.sync(); }
        int writes = shared.writes;
        for (int round = 0; round < 3; round++) {
            SyncEngine.Result first = phone.sync();
            SyncEngine.Result second = reader.sync();
            assertFalse(first.published || second.published || first.progressed || second.progressed);
            assertEquals(0, first.added + second.added);
        }
        assertEquals(writes, shared.writes);
    }

    @Test public void aSnapshotRemovedFromTheFolderIsWrittenAgain() throws Exception {
        Device phone = new Device("phone", CODE);
        phone.save(X, "One");
        phone.sync();
        shared.delete(SyncEngine.snapshot("phone"));
        assertTrue(phone.sync().published);
        assertTrue(shared.files.containsKey(SyncEngine.snapshot("phone")));
    }

    @Test public void anArticleDeletedHereIsNotBroughtBackByAnotherDevice() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "Read and deleted");
        phone.sync();
        reader.sync();
        DocumentFiles.delete(new File(new File(phone.root, "library"), X + ".json"));
        reader.save(Z, "New on the reader");
        reader.sync();
        phone.sync();
        assertFalse(phone.has(X));
        assertTrue(phone.has(Z));
    }

    @Test public void aSnapshotFromAnotherCodeIsLeftOutAndNamed() throws Exception {
        Device phone = new Device("phone", CODE);
        Device stranger = new Device("stranger", SyncCrypto.newSecret());
        stranger.save(Y, "Someone else's");
        stranger.sync();
        phone.save(X, "Mine");
        assertTrue(phone.sync().published);
        assertFalse(phone.has(Y));
        assertEquals(SyncState.WRONG_KEY, phone.state.peers.get(SyncEngine.snapshot("stranger")).problem);
    }

    @Test public void aChangedSnapshotAddsNothingAndIsTakenInOnceWhole() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        reader.save(Y, "Two");
        reader.sync();
        String name = SyncEngine.snapshot("reader");
        byte[] changed = shared.files.get(name).clone();
        changed[changed.length / 2] ^= 1;
        shared.put(name, changed);
        assertEquals(0, phone.sync().added);
        assertFalse(phone.has(Y));
        assertEquals(SyncState.DAMAGED, phone.state.peers.get(name).problem);
        reader.save(Z, "Three");
        reader.sync();
        assertEquals(2, phone.sync().added);
        assertNull(phone.state.peers.get(name).problem);
        assertEquals("reader", phone.state.peers.get(name).label);
    }

    @Test public void aPostSavedOnBothDevicesStaysOneArticleWithTheFurthestProgress() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "Saved on the phone", "5");
        reader.save(Y, "Same post, saved on the reader", "5");
        reader.positions.put(Y + ".json", 0.7f);
        phone.sync();
        reader.sync();
        phone.sync();
        assertFalse(phone.has(Y));
        assertFalse(reader.has(X));
        assertEquals(Float.valueOf(0.7f), phone.positions.get(X + ".json"));
    }

    @Test public void aPostDeletedHereStaysDeletedWhenAnotherDeviceSavedItToo() throws Exception {
        Device phone = new Device("phone", CODE);
        Device tablet = new Device("tablet", CODE);
        phone.save(X, "Read and deleted", "5");
        phone.sync();
        DocumentFiles.delete(new File(new File(phone.root, "library"), X + ".json"));
        tablet.save(Z, "Same post, saved on the tablet", "5");
        tablet.sync();
        phone.sync();
        assertFalse(phone.has(Z));
    }

    @Test public void readingFurtherRewritesOnlyTheProgressFile() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "One");
        phone.sync();
        reader.sync();
        long snapshot = shared.times.get(SyncEngine.snapshot("phone"));
        long progress = shared.times.get(SyncEngine.progress("phone"));
        phone.positions.put(X + ".json", 0.8f);
        assertTrue(phone.sync().published);
        assertEquals(snapshot, (long)shared.times.get(SyncEngine.snapshot("phone")));
        assertTrue(shared.times.get(SyncEngine.progress("phone")) > progress);
        assertTrue(reader.sync().progressed);
        assertEquals(Float.valueOf(0.8f), reader.positions.get(X + ".json"));
    }

    @Test public void progressThatArrivesBeforeItsArticleIsKeptOnceTheArticleArrives() throws Exception {
        Device phone = new Device("phone", CODE);
        Device reader = new Device("reader", CODE);
        phone.save(X, "One");
        phone.positions.put(X + ".json", 0.4f);
        phone.sync();
        String name = SyncEngine.snapshot("phone");
        byte[] snapshot = shared.files.remove(name);
        reader.sync();
        assertNull(reader.positions.get(X + ".json"));
        shared.put(name, snapshot);
        assertEquals(1, reader.sync().added);
        assertEquals(Float.valueOf(0.4f), reader.positions.get(X + ".json"));
    }
}
