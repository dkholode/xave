package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class LibraryBackupTest {
    private static final String A = "11111111-1111-1111-1111-111111111111";
    private static final String B = "22222222-2222-2222-2222-222222222222";
    private static final String C = "33333333-3333-3333-3333-333333333333";

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static JSONObject doc(String title) throws Exception {
        return new JSONObject().put("title", title).put("source", "https://x.com/bob/status/9")
            .put("blocks", new JSONArray().put(new JSONObject().put("kind", "text").put("text", "Body")));
    }

    private static String text(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws Exception {
        entry(zip, name, text.getBytes(StandardCharsets.UTF_8));
    }

    private static ByteArrayInputStream asInput(ByteArrayOutputStream backup) {
        return new ByteArrayInputStream(backup.toByteArray());
    }

    @Test public void aRestoreReportsTheBackupsReadingPositionsForNewAndExistingArticles() throws Exception {
        File library = folder.newFolder("phone", "library");
        DocumentFiles.writeAtomic(new File(library, A + ".json"), doc("One").toString());
        DocumentFiles.writeAtomic(new File(library, B + ".json"), doc("Two").toString());
        DocumentFiles.writeAtomic(new File(library, C + ".json"), doc("Three").toString());
        Map<String, Float> phone = new HashMap<>();
        phone.put(A + ".json", 0.25f);
        phone.put(B + ".json", 0.75f);
        phone.put(C + ".json", 0f);
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup, phone);
        File reader = folder.newFolder("reader", "library");
        DocumentFiles.writeAtomic(new File(reader, B + ".json"), doc("Two").toString());
        Map<String, Float> progress = new HashMap<>();
        assertEquals(2, LibraryBackup.read(asInput(backup), reader.getParentFile(), 4096, progress));
        Map<String, Float> expected = new HashMap<>();
        expected.put(A + ".json", 0.25f);
        expected.put(B + ".json", 0.75f);
        assertEquals(expected, progress);
    }

    @Test public void aBackupRestoresArticlesAndTheirImagesIntoAnEmptyLibrary() throws Exception {
        File library = folder.newFolder("source", "library");
        File first = new File(library, A + ".json");
        DocumentFiles.writeAtomic(first, doc("First article").toString());
        DocumentFiles.writeSummary(first, doc("First article"));
        DocumentFiles.writeAtomic(new File(library, B + ".json"), doc("Second article").toString());
        File images = DocumentFiles.images(first);
        images.mkdirs();
        Files.write(new File(images, "0.jpg").toPath(), new byte[]{1, 2, 3});
        Files.write(new File(images, "1.png").toPath(), new byte[]{4, 5});
        Files.write(new File(images, "1.mp4").toPath(), new byte[]{6});

        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        assertEquals(2, LibraryBackup.write(library.getParentFile(), backup));
        File restored = folder.newFolder("restored");
        assertEquals(2, LibraryBackup.read(asInput(backup), restored));

        File restoredLibrary = new File(restored, "library");
        File restoredFirst = new File(restoredLibrary, A + ".json");
        assertEquals(text(first), text(restoredFirst));
        assertEquals(text(new File(library, B + ".json")), text(new File(restoredLibrary, B + ".json")));
        assertEquals("First article", new JSONObject(text(new File(restoredFirst + ".meta"))).getString("title"));
        assertEquals("Second article", new JSONObject(text(new File(restoredLibrary, B + ".json.meta"))).getString("title"));
        File restoredImages = DocumentFiles.images(restoredFirst);
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(new File(restoredImages, "0.jpg").toPath()));
        assertArrayEquals(new byte[]{4, 5}, Files.readAllBytes(new File(restoredImages, "1.png").toPath()));
        assertArrayEquals(new byte[]{6}, Files.readAllBytes(new File(restoredImages, "1.mp4").toPath()));
    }

    @Test public void aBackupCompressesDrawingsButNotPhotos() throws Exception {
        File library = folder.newFolder("source", "library");
        File article = new File(library, A + ".json");
        DocumentFiles.writeAtomic(article, doc("Article").toString());
        File images = DocumentFiles.images(article);
        images.mkdirs();
        Files.write(new File(images, "0.jpg").toPath(), new byte[1000]);
        Files.write(new File(images, "1.svg").toPath(), new byte[1000]);
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);

        Map<String, Integer> methods = new HashMap<>();
        ZipInputStream zip = new ZipInputStream(asInput(backup));
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) methods.put(new File(entry.getName()).getName(), entry.getMethod());
        assertEquals(ZipEntry.STORED, (int) methods.get("0.jpg"));
        assertEquals(ZipEntry.DEFLATED, (int) methods.get("1.svg"));
    }

    @Test public void anArticleUpdatedDuringABackupIsBackedUpWithTheImagesItNames() throws Exception {
        File library = folder.newFolder("source", "library");
        File article = new File(library, A + ".json");
        JSONObject before = doc("Article");
        before.getJSONArray("blocks").put(new JSONObject().put("kind", "image").put("file", "0.png"));
        DocumentFiles.writeAtomic(article, before.toString());
        File images = DocumentFiles.images(article);
        images.mkdirs();
        Files.write(new File(images, "0.png").toPath(), new byte[]{1, 2, 3});

        ByteArrayOutputStream backup = new ByteArrayOutputStream() {
            private boolean updated;

            @Override public synchronized void write(byte[] bytes, int offset, int length) {
                super.write(bytes, offset, length);
                if (updated) return;
                updated = true;
                // The backup has begun writing the article, and an update replaces it.
                try {
                    JSONObject after = doc("Article");
                    after.getJSONArray("blocks").put(new JSONObject().put("kind", "image").put("file", "999.png"));
                    Files.write(new File(images, "999.png").toPath(), new byte[]{4});
                    DocumentFiles.writeAtomic(article, after.toString());
                    Files.delete(new File(images, "0.png").toPath());
                } catch (Exception e) { throw new AssertionError(e); }
            }
        };
        LibraryBackup.write(library.getParentFile(), backup);

        File restored = folder.newFolder("restored");
        assertEquals(1, LibraryBackup.read(asInput(backup), restored));
        File copy = new File(restored, "library/" + A + ".json");
        assertEquals(before.toString(), text(copy));
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(new File(DocumentFiles.images(copy), "0.png").toPath()));
    }

    @Test public void articlesCapturedAgainDuringABackupAreNotLeftOut() throws Exception {
        File library = folder.newFolder("source", "library");
        DocumentFiles.writeAtomic(new File(library, A + ".json"), doc("One").toString());
        DocumentFiles.writeAtomic(new File(library, B + ".json"), doc("Two").toString());
        ByteArrayOutputStream backup = new ByteArrayOutputStream() {
            private boolean replaced;

            @Override public synchronized void write(byte[] bytes, int offset, int length) {
                super.write(bytes, offset, length);
                if (replaced) return;
                replaced = true;
                // The backup has read one article, and new copies replace both.
                try {
                    DocumentFiles.writeAtomic(new File(library, C + ".json"), doc("One").toString());
                    DocumentFiles.writeAtomic(new File(library, "44444444-4444-4444-4444-444444444444.json"), doc("Two").toString());
                    DocumentFiles.delete(new File(library, A + ".json"));
                    DocumentFiles.delete(new File(library, B + ".json"));
                } catch (Exception e) { throw new AssertionError(e); }
            }
        };
        LibraryBackup.write(library.getParentFile(), backup);

        File restored = folder.newFolder("restored");
        LibraryBackup.read(asInput(backup), restored);
        java.util.Set<String> titles = new java.util.HashSet<>();
        for (File copy : new File(restored, "library").listFiles((dir, name) -> name.endsWith(".json")))
            titles.add(new JSONObject(text(copy)).getString("title"));
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("One", "Two")), titles);
    }

    @Test public void aBackupRestoresHighlightsIntoAnEmptyLibrary() throws Exception {
        File library = folder.newFolder("source", "library");
        DocumentFiles.writeAtomic(new File(library, A + ".json"), doc("Article").toString());
        File notes = Highlights.dir(library.getParentFile());
        String group = Highlights.add(notes, doc("Article"), A + ".json", new JSONObject().put("quote", "Body").put("at", 0));
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);

        String id = new JSONObject(text(new File(notes, group))).getJSONArray("highlights").getJSONObject(0).getString("id");
        File restored = folder.newFolder("restored");
        LibraryBackup.read(asInput(backup), restored);
        JSONObject highlight = new JSONObject(text(new File(Highlights.dir(restored), group))).getJSONArray("highlights").getJSONObject(0);
        assertEquals(id, highlight.getString("id"));
        assertEquals("Body", highlight.getString("quote"));
    }

    @Test public void restoringHighlightsOntoAnArticleYouHighlightedAddsOnlyTheOnesYouLack() throws Exception {
        File library = folder.newFolder("source", "library");
        File notes = Highlights.dir(library.getParentFile());
        String group = Highlights.add(notes, doc("Article"), A + ".json", new JSONObject().put("quote", "First").put("at", 0));
        Highlights.add(notes, doc("Article"), A + ".json", new JSONObject().put("quote", "Second").put("at", 10));
        JSONArray backedUp = new JSONObject(text(new File(notes, group))).getJSONArray("highlights");
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);

        File device = folder.newFolder("device");
        File mine = new File(Highlights.dir(device), C + ".json");
        mine.getParentFile().mkdirs();
        JSONObject first = new JSONObject(backedUp.getJSONObject(0).toString()).put("note", "Mine");
        DocumentFiles.writeAtomic(mine, new JSONObject().put("source", doc("Article").getString("source"))
            .put("highlights", new JSONArray().put(first)).toString());
        LibraryBackup.read(asInput(backup), device);
        LibraryBackup.read(asInput(backup), device);

        assertEquals(java.util.Arrays.asList(C + ".json"), java.util.Arrays.asList(Highlights.dir(device).list()));
        JSONArray merged = new JSONObject(text(mine)).getJSONArray("highlights");
        Map<String, String> byId = new HashMap<>();
        for (int i = 0; i < merged.length(); i++) byId.put(merged.getJSONObject(i).getString("id"), merged.getJSONObject(i).optString("note"));
        Map<String, String> expected = new HashMap<>();
        expected.put(backedUp.getJSONObject(0).getString("id"), "Mine");
        expected.put(backedUp.getJSONObject(1).getString("id"), "");
        assertEquals(expected, byId);
    }

    private static JSONObject figure(String caption) throws Exception {
        return new JSONObject().put("kind", "figure").put("file", "2.png").put("quote", caption).put("at", 0);
    }

    private static JSONObject captioned(File notes, String group, String caption) throws Exception {
        JSONArray highlights = new JSONObject(text(new File(notes, group))).getJSONArray("highlights");
        for (int i = 0; i < highlights.length(); i++) {
            if (caption.equals(highlights.getJSONObject(i).optString("quote"))) return highlights.getJSONObject(i);
        }
        return null;
    }

    @Test public void aBackupRestoresAFigureAndItsImageIntoAnEmptyLibrary() throws Exception {
        File source = folder.newFolder("source");
        File image = folder.newFile("2.png");
        Files.write(image.toPath(), new byte[]{7, 8});
        String group = Highlights.addFigure(Highlights.dir(source), doc("Article"), A + ".json", figure("Chart"), image);
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(source, backup);

        File restored = folder.newFolder("restored");
        LibraryBackup.read(asInput(backup), restored);
        File notes = Highlights.dir(restored);
        File copy = Highlights.image(notes, group, captioned(notes, group, "Chart"));
        assertArrayEquals(new byte[]{7, 8}, Files.readAllBytes(copy.toPath()));
    }

    @Test public void aFigureRestoredOntoTheSameArticleUnderAnotherFileJoinsThatFilesImages() throws Exception {
        File source = folder.newFolder("source");
        File image = folder.newFile("2.png");
        Files.write(image.toPath(), new byte[]{7, 8});
        Highlights.addFigure(Highlights.dir(source), doc("Article"), A + ".json", figure("Theirs"), image);
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(source, backup);

        File device = folder.newFolder("device");
        File notes = Highlights.dir(device);
        File mine = new File(notes, C + ".json");
        notes.mkdirs();
        File myImage = new File(Highlights.figures(notes, mine.getName()), "0.png");
        myImage.getParentFile().mkdirs();
        Files.write(myImage.toPath(), new byte[]{1});
        DocumentFiles.writeAtomic(mine, new JSONObject().put("source", doc("Article").getString("source")).put("highlights",
            new JSONArray().put(figure("Mine").put("id", "mine").put("image", "0.png"))).toString());
        LibraryBackup.read(asInput(backup), device);

        assertEquals(java.util.Arrays.asList(C, C + ".json"), sorted(notes.list()));
        File theirs = Highlights.image(notes, mine.getName(), captioned(notes, mine.getName(), "Theirs"));
        assertArrayEquals(new byte[]{7, 8}, Files.readAllBytes(theirs.toPath()));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(myImage.toPath()));
    }

    @Test public void aFigureWhoseImageTheBackupLacksIsNotRestored() throws Exception {
        JSONArray highlights = new JSONArray()
            .put(figure("Chart").put("id", "figure").put("image", "0.png"))
            .put(new JSONObject().put("id", "text").put("quote", "Body").put("at", 0));
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "notes/" + A + ".json", new JSONObject().put("source", "https://x.com/bob/status/9").put("highlights", highlights).toString());
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        File root = folder.newFolder("restored");
        LibraryBackup.read(asInput(backup), root);
        JSONArray restored = new JSONObject(text(new File(Highlights.dir(root), A + ".json"))).getJSONArray("highlights");
        assertEquals(1, restored.length());
        assertEquals("text", restored.getJSONObject(0).getString("id"));
    }

    private static List<String> sorted(String[] names) {
        List<String> list = new ArrayList<>(java.util.Arrays.asList(names));
        java.util.Collections.sort(list);
        return list;
    }

    @Test public void restoringKeepsArticlesYouAlreadyHave() throws Exception {
        File restoredLibrary = folder.newFolder("restored", "library");
        File mine = new File(restoredLibrary, A + ".json");
        String keep = doc("Mine").toString();
        DocumentFiles.writeAtomic(mine, keep);

        File library = folder.newFolder("source", "library");
        File theirs = new File(library, A + ".json");
        DocumentFiles.writeAtomic(theirs, doc("Theirs").toString());
        File theirImages = DocumentFiles.images(theirs);
        theirImages.mkdirs();
        Files.write(new File(theirImages, "0.jpg").toPath(), new byte[]{9});
        DocumentFiles.writeAtomic(new File(library, B + ".json"), doc("Second article").toString());
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);

        assertEquals(1, LibraryBackup.read(asInput(backup), restoredLibrary.getParentFile()));
        assertEquals(keep, text(mine));
        assertFalse("Mixed the backup's images into the save already here", DocumentFiles.images(mine).exists());
        assertTrue(new File(restoredLibrary, B + ".json").isFile());
    }

    @Test public void anArticleInTheTrashIsNotRestoredOverTheImagesUndoBringsBack() throws Exception {
        File library = folder.newFolder("device", "library");
        File article = new File(library, A + ".json");
        DocumentFiles.writeAtomic(article, doc("Newer").toString());
        File images = DocumentFiles.images(article);
        images.mkdirs();
        Files.write(new File(images, "0.jpg").toPath(), new byte[]{1});

        File elsewhere = folder.newFolder("elsewhere", "library");
        File older = new File(elsewhere, A + ".json");
        DocumentFiles.writeAtomic(older, doc("Older").toString());
        DocumentFiles.images(older).mkdirs();
        Files.write(new File(DocumentFiles.images(older), "0.jpg").toPath(), new byte[]{2});
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(elsewhere.getParentFile(), backup);

        File trashed = DocumentFiles.trash(article);
        assertEquals(0, LibraryBackup.read(asInput(backup), library.getParentFile()));
        DocumentFiles.untrash(trashed, library);
        assertEquals("Newer", new JSONObject(text(article)).getString("title"));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(new File(images, "0.jpg").toPath()));
    }

    @Test public void entriesOutsideTheLibraryLayoutAreIgnored() throws Exception {
        File root = folder.newFolder("restored");
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(backup);
        entry(zip, "../evil.json", doc("Evil").toString());
        entry(zip, "library/../../evil.json", doc("Evil").toString());
        entry(zip, "library/not-a-uuid.json", doc("Evil").toString());
        entry(zip, "images/" + A + "/../../x.png", new byte[]{1});
        entry(zip, "library/" + B + ".json", "not json");
        entry(zip, "library/" + C + ".json", doc("Valid article").toString());
        entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        zip.close();

        assertEquals(1, LibraryBackup.read(asInput(backup), root));
        assertFalse(new File(folder.getRoot(), "evil.json").exists());
        assertFalse(new File(root, "evil.json").exists());
        assertFalse(new File(root, "x.png").exists());
        assertFalse(new File(root, "library/not-a-uuid.json").exists());
        assertFalse(new File(root, "library/" + B + ".json").exists());
        assertTrue(new File(root, "library/" + C + ".json").isFile());
    }

    @Test public void imagesWithoutAnArticleAreNotKept() throws Exception {
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(backup);
        entry(zip, "images/" + C + "/0.jpg", new byte[]{1, 2, 3});
        entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        zip.close();

        File root = folder.newFolder("restored");
        assertEquals(0, LibraryBackup.read(asInput(backup), root));
        assertFalse(new File(root, "images/" + C).exists());
    }

    @Test public void onlyArticlesARestoreCanReadArePartOfTheBackup() throws Exception {
        File library = folder.newFolder("source", "library");
        File article = new File(library, A + ".json");
        DocumentFiles.writeAtomic(article, doc("First article").toString());
        DocumentFiles.writeSummary(article, doc("First article"));
        DocumentFiles.writeAtomic(new File(library, "notes.json"), doc("Not named by the app").toString());

        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        assertEquals(1, LibraryBackup.write(library.getParentFile(), backup));

        List<String> names = new ArrayList<>();
        ZipInputStream zip = new ZipInputStream(asInput(backup));
        ZipEntry entry = zip.getNextEntry();
        while (entry != null) {
            names.add(entry.getName());
            entry = zip.getNextEntry();
        }
        assertEquals(java.util.Arrays.asList("library/" + A + ".json", LibraryBackup.COMPLETE), names);
    }

    @Test public void aRestoreThatFailsPartWayLeavesTheLibraryAsItWas() throws Exception {
        File root = folder.newFolder("restored");
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "library/" + A + ".json", doc("First article").toString());
            entry(zip, "images/" + A + "/0.jpg", new byte[ImageDownloads.MAX_IMAGE_BYTES + 1]);
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        try {
            LibraryBackup.read(asInput(backup), root);
            org.junit.Assert.fail("Restored a backup with an oversized image");
        } catch (Exception expected) { }
        assertFalse(new File(root, "library/" + A + ".json").exists());
        assertEquals(java.util.Arrays.asList("library"), java.util.Arrays.asList(root.list()));
    }

    @Test public void entriesARestoreSkipsStillCountTowardItsSizeLimit() throws Exception {
        File root = folder.newFolder("restored");
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "unrelated.bin", new byte[2000]);
            entry(zip, "library/" + A + ".json", doc("First article").toString());
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        try {
            LibraryBackup.read(asInput(backup), root, 1000);
            org.junit.Assert.fail("Expanded a skipped entry past the size limit");
        } catch (Exception expected) { }
        assertFalse(new File(root, "library/" + A + ".json").exists());
    }

    @Test public void aBackupARestoreCouldNotReadFailsInsteadOfReportingSuccess() throws Exception {
        File library = folder.newFolder("source", "library");
        char[] body = new char[8 * 1024 * 1024];
        java.util.Arrays.fill(body, 'x');
        DocumentFiles.writeAtomic(new File(library, A + ".json"), doc(new String(body)).toString());
        try {
            LibraryBackup.write(library.getParentFile(), new ByteArrayOutputStream());
            org.junit.Assert.fail("Wrote an article too large to restore");
        } catch (Exception expected) { }
    }

    @Test public void aRestoreThatFailsWhilePublishingTakesBackWhatItAdded() throws Exception {
        File root = folder.newFolder("restored");
        File blocked = new File(root, "library/" + B + ".json.meta");
        assertTrue(new File(blocked, "in-the-way").mkdirs());
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "library/" + A + ".json", doc("First").toString());
            entry(zip, "images/" + A + "/0.jpg", new byte[]{1});
            entry(zip, "library/" + B + ".json", doc("Second").toString());
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        try {
            LibraryBackup.read(asInput(backup), root);
            org.junit.Assert.fail("Reported a restore that could not write a summary");
        } catch (Exception expected) { }
        assertFalse(new File(root, "library/" + A + ".json").exists());
        assertFalse(new File(root, "library/" + B + ".json").exists());
        assertFalse(new File(root, "images/" + A).exists());
    }

    @Test public void anArticleNestedDeeperThanAnyCaptureIsNotRestored() throws Exception {
        Object title = "Deep";
        for (int i = 0; i < 40; i++) title = new JSONArray().put(title);
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "library/" + A + ".json", doc("Fine").put("title", title).toString());
            entry(zip, "library/" + B + ".json", doc("Fine").toString());
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        File root = folder.newFolder("restored");
        assertEquals(1, LibraryBackup.read(asInput(backup), root));
        assertFalse(new File(root, "library/" + A + ".json").exists());
        assertTrue(new File(root, "library/" + B + ".json").isFile());
    }

    @Test public void anArticleHoldingMoreValuesThanAnyCaptureIsNotRestored() throws Exception {
        StringBuilder blocks = new StringBuilder();
        for (int i = 0; i < 600_000; i++) blocks.append("{},");
        String article = "{\"title\":\"t\",\"source\":\"https://x.com/a/status/1\",\"blocks\":[" + blocks + "{}]}";
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "library/" + A + ".json", article);
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        File root = folder.newFolder("restored");
        assertEquals(0, LibraryBackup.read(asInput(backup), root));
        assertEquals(0, new File(root, "library").list().length);
    }

    @Test public void anArticleHidingValuesBehindASingleQuotedKeyIsNotRestored() throws Exception {
        StringBuilder blocks = new StringBuilder();
        for (int i = 0; i < 600_000; i++) blocks.append("{},");
        String article = "{'\"':1,\"title\":\"t\",\"source\":\"https://x.com/a/status/1\",\"blocks\":[" + blocks + "{}]}";
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            entry(zip, "library/" + A + ".json", article);
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        File root = folder.newFolder("restored");
        assertEquals(0, LibraryBackup.read(asInput(backup), root));
    }

    @Test public void aBackupCutOffBetweenEntriesRestoresNothing() throws Exception {
        File library = folder.newFolder("source", "library");
        DocumentFiles.writeAtomic(new File(library, A + ".json"), doc("First article").toString());
        DocumentFiles.writeAtomic(new File(library, B + ".json"), doc("Second article").toString());
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);
        byte[] whole = backup.toByteArray();
        int second = -1;
        for (int i = 1; i + 3 < whole.length && second < 0; i++) {
            if (whole[i] == 'P' && whole[i + 1] == 'K' && whole[i + 2] == 3 && whole[i + 3] == 4) second = i;
        }
        assertTrue(second > 0);

        File root = folder.newFolder("restored");
        try {
            LibraryBackup.read(new ByteArrayInputStream(java.util.Arrays.copyOf(whole, second + 10)), root);
            org.junit.Assert.fail("Restored part of a backup that was cut off");
        } catch (Exception expected) { }
        assertEquals(0, new File(root, "library").list().length);
    }

    @Test public void aBackupWithTooManyFilesIsRefused() throws Exception {
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(backup)) {
            for (int i = 0; i < LibraryBackup.MAX_ENTRIES; i++) entry(zip, "unrelated/" + i, new byte[0]);
            entry(zip, LibraryBackup.COMPLETE, new byte[0]);
        }
        try {
            LibraryBackup.read(asInput(backup), folder.newFolder("restored"));
            org.junit.Assert.fail("Read a backup with more files than any library holds");
        } catch (Exception expected) { }
    }

    @Test public void aRestoredArticleKeepsTheDateItWasSaved() throws Exception {
        File library = folder.newFolder("source", "library");
        File article = new File(library, A + ".json");
        DocumentFiles.writeAtomic(article, doc("Saved last year").toString());
        long savedAt = 1736942400000L;
        assertTrue(article.setLastModified(savedAt));
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);

        File root = folder.newFolder("restored");
        LibraryBackup.read(asInput(backup), root);
        long restoredAt = new File(root, "library/" + A + ".json").lastModified();
        assertTrue("Restored with time " + restoredAt, Math.abs(restoredAt - savedAt) <= 2000);
    }

    @Test public void aBackupRestoresEveryImageFormatASaveCanHold() throws Exception {
        File library = folder.newFolder("source", "library");
        File article = new File(library, A + ".json");
        DocumentFiles.writeAtomic(article, doc("Pictured").toString());
        File images = DocumentFiles.images(article);
        images.mkdirs();
        String[] names = {"0.png", "1.jpg", "2.gif", "3.webp", "4.avif", "5.svg", "6.mp4"};
        for (String name : names) Files.write(new File(images, name).toPath(), name.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        LibraryBackup.write(library.getParentFile(), backup);

        File root = folder.newFolder("restored");
        LibraryBackup.read(asInput(backup), root);
        for (String name : names) assertEquals(name, text(new File(root, "images/" + A + "/" + name)));
    }
}
