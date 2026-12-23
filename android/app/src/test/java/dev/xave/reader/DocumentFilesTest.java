package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DocumentFilesTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File root;
    private File library;
    private final JSONObject doc = new JSONObject();

    @Before public void setUp() throws Exception {
        root = folder.getRoot();
        library = folder.newFolder("library");
        doc.put("title", "A saved article").put("source", "https://x.com/bob/status/9")
            .put("blocks", new JSONArray().put(new JSONObject().put("kind", "text").put("text", "Body")));
    }

    private static JSONObject read(File file) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void metadataCanBeRebuiltFromAnIntactArticleWithoutAlteringIt() throws Exception {
        File saved = new File(library, "sample.json");
        DocumentFiles.writeAtomic(saved, doc.toString());
        File meta = new File(saved + ".meta");
        Files.write(meta.toPath(), "{broken".getBytes(StandardCharsets.UTF_8));
        DocumentFiles.writeSummary(saved, read(saved));
        assertEquals("A saved article", read(meta).getString("title"));
        assertEquals(1, read(saved).getJSONArray("blocks").length());
    }

    @Test public void aRowCachedBeforeReadTimesIsRebuiltWithOne() throws Exception {
        File saved = new File(library, "sample.json");
        DocumentFiles.writeAtomic(saved, doc.toString());
        DocumentFiles.writeAtomic(new File(saved + ".meta"),
            new JSONObject().put("title", "A saved article").put("detail", "@bob · Article").put("source", "https://x.com/bob/status/9").toString());
        assertEquals("@bob · 1 min", DocumentFiles.summary(saved).getString("detail"));
        Files.delete(saved.toPath());
        assertEquals("@bob · 1 min", DocumentFiles.summary(saved).getString("detail"));
    }

    @Test public void failedAtomicReplacementKeepsThePreviousCopyAndNoTemporaryFile() throws Exception {
        File saved = new File(library, "sample.json");
        DocumentFiles.writeAtomic(saved, doc.toString());
        byte[] before = Files.readAllBytes(saved.toPath());
        try {
            DocumentFiles.writeAtomic(saved, null);
            fail("Writing null content should fail");
        } catch (Exception expected) { }
        assertArrayEquals(before, Files.readAllBytes(saved.toPath()));
        assertEquals(0, library.listFiles((d,n) -> n.endsWith(".tmp")).length);
    }

    @Test public void storedImagesEmbedInExportsAndLeaveWithTheirArticle() throws Exception {
        File article = new File(library, "pictured.json");
        File stored = new File(DocumentFiles.images(article), "0.png");
        stored.getParentFile().mkdirs();
        Files.write(stored.toPath(), new byte[]{(byte)0x89, 'P', 'N', 'G'});
        DocumentFiles.writeAtomic(article, doc.toString());
        DocumentFiles.writeSummary(article, doc);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        DocumentFiles.writeHtml("<p>Fig. 0.png ü</p><img src=\"token/0.png\"><p>End</p>", "token/", stored.getParentFile(), out);
        assertEquals("<p>Fig. 0.png ü</p><img src=\"data:image/png;base64,iVBORw==\"><p>End</p>", out.toString("UTF-8"));
        DocumentFiles.delete(article);
        assertFalse(article.exists());
        assertFalse(new File(article + ".meta").exists());
        assertFalse(DocumentFiles.images(article).exists());
    }

    @Test public void imagesLeftByAnInterruptedCaptureAreRemovedWhileSavedImagesStay() throws Exception {
        File live = new File(library, "live.json");
        DocumentFiles.writeAtomic(live, doc.toString());
        File liveImage = new File(DocumentFiles.images(live), "0.png");
        File lostImage = new File(DocumentFiles.images(new File(library, "interrupted.json")), "0.png");
        for (File image : new File[]{liveImage, lostImage}) {
            image.getParentFile().mkdirs();
            Files.write(image.toPath(), new byte[]{1});
        }
        DocumentFiles.removeOrphanImages(root);
        assertTrue(liveImage.isFile());
        assertFalse(lostImage.getParentFile().exists());
    }

    @Test public void aTrashedArticleComesBackWithItsImagesUntilTheTrashIsEmptied() throws Exception {
        File article = new File(library, "gone.json");
        DocumentFiles.writeAtomic(article, doc.toString());
        DocumentFiles.writeSummary(article, doc);
        File image = new File(DocumentFiles.images(article), "0.png");
        image.getParentFile().mkdirs();
        Files.write(image.toPath(), new byte[]{1});

        File trashed = DocumentFiles.trash(article);
        assertFalse(article.exists());
        assertFalse(new File(article + ".meta").exists());
        DocumentFiles.removeOrphanImages(root);
        assertTrue(image.isFile());

        DocumentFiles.untrash(trashed, library);
        assertEquals("A saved article", read(article).getString("title"));
        assertEquals("A saved article", read(new File(article + ".meta")).getString("title"));

        DocumentFiles.trash(article);
        assertEquals(java.util.Collections.singletonList("gone.json"), DocumentFiles.emptyTrash(root));
        DocumentFiles.removeOrphanImages(root);
        assertFalse(image.getParentFile().exists());
        assertEquals(java.util.Collections.emptyList(), DocumentFiles.emptyTrash(root));
    }

    @Test public void aSavedPostLeavesWithItsImagesOnlyOnceAnArticleStandsInForIt() throws Exception {
        JSONObject thread = new JSONObject().put("title", "@alice · 1 post").put("source", "https://x.com/alice/status/1")
            .put("blocks", new JSONArray().put(new JSONObject().put("kind", "text").put("text", "Read this").put("runs", new JSONArray()
                .put(new JSONObject().put("text", "example.org/essay").put("url", "https://t.co/abc")))));
        File post = new File(library, "post.json");
        DocumentFiles.writeAtomic(post, thread.toString());
        DocumentFiles.writeSummary(post, thread);
        File image = new File(DocumentFiles.images(post), "0.png");
        image.getParentFile().mkdirs();
        Files.write(image.toPath(), new byte[]{1});
        JSONObject essay = new JSONObject().put("title", "Essay").put("source", "https://example.org/essay").put("blocks", new JSONArray());
        File article = new File(library, "essay.json");
        DocumentFiles.writeAtomic(article, essay.toString());
        DocumentFiles.writeSummary(article, essay);
        assertTrue(article.setLastModified(1_000_000_000_000L));

        assertFalse(DocumentFiles.dropReplaced(post, Collections.singletonList(article)));
        assertTrue(post.isFile());

        DocumentFiles.addFromPost(article, "https://x.com/alice/status/1");
        assertEquals("Standing in moved the article in the library", 1_000_000_000_000L, article.lastModified());
        assertTrue(DocumentFiles.dropReplaced(post, Collections.singletonList(article)));
        assertFalse(post.exists());
        assertFalse(new File(post + ".meta").exists());
        assertFalse(DocumentFiles.images(post).exists());
        assertTrue(ReaderDocument.keys(DocumentFiles.summary(article), false).contains("status:1"));
    }

    @Test public void aPostStaysWhenTheArticleStandingInForItIsntOneItsLinksLedTo() throws Exception {
        JSONObject thread = new JSONObject().put("title", "@alice · 1 post").put("source", "https://x.com/alice/status/1").put("blocks", new JSONArray());
        File post = new File(library, "post.json");
        DocumentFiles.writeAtomic(post, thread.toString());
        DocumentFiles.writeSummary(post, thread);
        JSONObject earlier = new JSONObject().put("title", "Essay").put("source", "https://example.org/essay").put("blocks", new JSONArray())
            .put("fromPosts", new JSONArray().put("https://x.com/alice/status/1"));
        File article = new File(library, "essay.json");
        DocumentFiles.writeAtomic(article, earlier.toString());
        DocumentFiles.writeSummary(article, earlier);
        JSONObject repo = new JSONObject().put("title", "repo").put("source", "https://github.com/owner/repo").put("blocks", new JSONArray());
        File linked = new File(library, "repo.json");
        DocumentFiles.writeAtomic(linked, repo.toString());
        DocumentFiles.writeSummary(linked, repo);

        assertFalse(DocumentFiles.dropReplaced(post, Collections.singletonList(linked)));
        assertTrue(post.isFile());
    }

    @Test public void standingInAgainRepairsARowThatMissedThePost() throws Exception {
        JSONObject essay = new JSONObject().put("title", "Essay").put("source", "https://example.org/essay").put("blocks", new JSONArray());
        File article = new File(library, "essay.json");
        DocumentFiles.writeSummary(article, essay);
        DocumentFiles.writeAtomic(article, new JSONObject(essay.toString())
            .put("fromPosts", new JSONArray().put("https://x.com/alice/status/1")).toString());
        assertFalse(ReaderDocument.keys(DocumentFiles.summary(article), false).contains("status:1"));

        DocumentFiles.addFromPost(article, "https://x.com/alice/status/1");
        assertTrue(ReaderDocument.keys(DocumentFiles.summary(article), false).contains("status:1"));
    }

    @Test public void undoLeavesAnArticleSavedUnderTheSameNameSince() throws Exception {
        File article = new File(library, "same.json");
        DocumentFiles.writeAtomic(article, doc.toString());
        File trashed = DocumentFiles.trash(article);
        JSONObject since = new JSONObject(doc.toString()).put("title", "Saved since");
        DocumentFiles.writeAtomic(article, since.toString());

        try {
            DocumentFiles.untrash(trashed, library);
            fail("Undo replaced the article saved since");
        } catch (java.nio.file.FileAlreadyExistsException expected) { }
        assertEquals("Saved since", read(article).getString("title"));
        assertTrue(trashed.isFile());
    }

    @Test public void anExportHoldsTheWholeOfALargeImage() throws Exception {
        byte[] picture = new byte[200_000];
        new java.util.Random(7).nextBytes(picture);
        Files.write(new File(root, "0.jpg").toPath(), picture);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        DocumentFiles.writeHtml("token/0.jpg", "token/", root, out);
        String url = out.toString("UTF-8");
        assertTrue(url.startsWith("data:image/jpeg;base64,"));
        assertArrayEquals(picture, java.util.Base64.getDecoder().decode(url.substring("data:image/jpeg;base64,".length())));
    }

    private static JSONObject image(String url, String file) throws Exception {
        JSONObject block = new JSONObject().put("kind", "image").put("url", url);
        return file == null ? block : block.put("file", file);
    }

    @Test public void anUpdateKeepsTheSavedCopyOfAnImageThatDidNotDownloadAgain() throws Exception {
        for (String name : new String[]{"0.png", "1.png", "2.mp4"}) Files.write(new File(root, name).toPath(), new byte[]{1});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/a.png", "0.png"))
            .put(image("https://example.org/b.png", "1.png")).put(image("https://example.org/gone.png", "7.png"))
            .put(image("https://example.org/gif.png", "8.png").put("video", "https://example.org/c.mp4").put("clip", "2.mp4")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/new.png", null))
            .put(image("https://example.org/b.png", null)).put(image("https://example.org/a.png", "999.png"))
            .put(image("https://example.org/gone.png", null))
            .put(image("https://example.org/gif.png", "998.png").put("video", "https://example.org/c.mp4")));
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("1.png", "2.mp4")), DocumentFiles.keepImages(old, fresh, root, 100, false));
        JSONArray blocks = fresh.getJSONArray("blocks");
        assertFalse(blocks.getJSONObject(0).has("file"));
        assertEquals("1.png", blocks.getJSONObject(1).getString("file"));
        assertEquals("999.png", blocks.getJSONObject(2).getString("file"));
        assertFalse(blocks.getJSONObject(3).has("file"));
        assertEquals("2.mp4", blocks.getJSONObject(4).getString("clip"));
    }

    @Test public void anUpdateKeepsTheSmallPictureWhenTheLargeOneDoesNotDownload() throws Exception {
        Files.write(new File(root, "0.jpg").toPath(), new byte[]{1});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://pbs.twimg.com/media/CHART?format=jpg&name=small", "0.jpg")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://pbs.twimg.com/media/CHART?format=jpg&name=large", null)));
        assertEquals(java.util.Collections.singleton("0.jpg"), DocumentFiles.keepImages(old, fresh, root, 100, false));
    }

    @Test public void anUpdateIsRefusedWhenTheSavedImagesItKeepsDoNotFit() throws Exception {
        for (String name : new String[]{"0.png", "1.png"}) Files.write(new File(root, name).toPath(), new byte[6]);
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/a.png", "0.png"))
            .put(image("https://example.org/b.png", "1.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/a.png", null))
            .put(image("https://example.org/a.png", null)).put(image("https://example.org/b.png", null)));
        // The first image shows twice and is stored once.
        assertEquals(2, DocumentFiles.keepImages(old, new JSONObject(fresh.toString()), root, 12, false).size());
        assertNull(DocumentFiles.keepImages(old, fresh, root, 11, false));
    }

    @Test public void anUpdateWithAFailedDownloadNeverDropsASavedImage() throws Exception {
        for (String name : new String[]{"0.png", "1.png"}) Files.write(new File(root, name).toPath(), new byte[]{1});
        String chart = "https://example.org/chart.png", loading = "https://example.org/loading.png", photo = "https://example.org/photo.png";
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image(chart, "0.png")).put(image(loading, "1.png")));
        // The chart hasn't loaded in the page this time, so its slot shows the placeholder.
        JSONObject bothLoading = new JSONObject().put("blocks", new JSONArray().put(image(loading, null)).put(image(loading, null)));
        assertNull(DocumentFiles.keepImages(old, bothLoading, root, 100, false));
        JSONObject photoLoaded = new JSONObject().put("blocks", new JSONArray().put(image(loading, null)).put(image(photo, "999.png")));
        assertNull(DocumentFiles.keepImages(old, photoLoaded, root, 100, false));
        // With every image downloaded, the author took the chart out.
        JSONObject chartGone = new JSONObject().put("blocks", new JSONArray().put(image(loading, "998.png")).put(image(photo, "999.png")));
        assertEquals(java.util.Collections.emptySet(), DocumentFiles.keepImages(old, chartGone, root, 100, true));
    }

    @Test public void anUpdateWithoutASavedInlineImageWaitsUnlessTheAuthorRemovedIt() throws Exception {
        for (String name : new String[]{"0.png", "1.png"}) Files.write(new File(root, name).toPath(), new byte[]{1});
        // A stored inline image has no link.
        JSONObject inline = new JSONObject().put("kind", "image").put("file", "0.png");
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(inline).put(image("https://example.org/b.png", "1.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "text").put("text", "New"))
            .put(new JSONObject().put("kind", "image").put("file", "999.png")).put(image("https://example.org/b.png", null)));
        assertEquals(java.util.Collections.singleton("1.png"), DocumentFiles.keepImages(old, fresh, root, 100, false));
        assertFalse(fresh.getJSONArray("blocks").getJSONObject(0).has("file"));
        // Neither a page without it nor one whose inline image didn't save, such as a placeholder, has the stored one.
        JSONObject without = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/b.png", null)));
        assertNull(DocumentFiles.keepImages(old, without, root, 100, false));
        JSONObject unsaved = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image"))
            .put(image("https://example.org/b.png", null)));
        assertNull(DocumentFiles.keepImages(old, unsaved, root, 100, false));
        // It can also fail alone, when the page's other images fill the space.
        JSONObject noRoom = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image"))
            .put(image("https://example.org/b.png", "999.png")));
        assertNull(DocumentFiles.keepImages(old, noRoom, root, 100, true));
        // A new inline image that saved doesn't make up for one that didn't.
        JSONObject another = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image"))
            .put(new JSONObject().put("kind", "image").put("file", "998.png")).put(image("https://example.org/b.png", "999.png")));
        assertNull(DocumentFiles.keepImages(old, another, root, 100, true));
        JSONObject removed = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/b.png", "999.png")));
        assertEquals(java.util.Collections.emptySet(), DocumentFiles.keepImages(old, removed, root, 100, true));
    }

    @Test public void anInlineImageThatNeverSavesDoesNotHoldUpdatesBack() throws Exception {
        for (String name : new String[]{"0.png", "1.png"}) Files.write(new File(root, name).toPath(), new byte[]{1});
        JSONObject placeholder = new JSONObject().put("kind", "image"), link = image("https://example.org/b.png", null);
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image").put("file", "0.png"))
            .put(placeholder).put(image("https://example.org/b.png", "1.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image").put("file", "999.png"))
            .put(placeholder).put(link));
        assertEquals(java.util.Collections.singleton("1.png"), DocumentFiles.keepImages(old, fresh, root, 100, false));
        // The author took the stored inline image out, and everything else downloaded.
        JSONObject removed = new JSONObject().put("blocks", new JSONArray().put(placeholder).put(image("https://example.org/b.png", "998.png")));
        assertEquals(java.util.Collections.emptySet(), DocumentFiles.keepImages(old, removed, root, 100, true));
    }

    @Test public void aRecaptureLacksASavedImageOnlyWhenItShowsOneItDidNotSave() throws Exception {
        for (String name : new String[]{"0.png", "1.png", "1.mp4"}) Files.write(new File(root, name).toPath(), new byte[]{1});
        String photo = "https://example.org/photo.png", gif = "https://example.org/gif.png", clip = "https://example.org/gif.mp4", gone = "https://example.org/gone.png";
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image(photo, "0.png"))
            .put(image(gif, "1.png").put("video", clip).put("clip", "1.mp4")).put(image(gone, null)));
        JSONObject savedGif = image(gif, "1.png").put("video", clip).put("clip", "1.mp4");
        JSONObject unsavedPhoto = new JSONObject().put("blocks", new JSONArray().put(image(photo, null)).put(savedGif).put(image("https://example.org/new.png", "2.png")));
        assertTrue(DocumentFiles.lacksSaved(old, unsavedPhoto, root));
        // Asking leaves the capture as it is.
        assertFalse(unsavedPhoto.getJSONArray("blocks").getJSONObject(0).has("file"));
        assertTrue(DocumentFiles.lacksSaved(old, new JSONObject().put("blocks", new JSONArray().put(image(photo, "0.png"))
            .put(image(gif, "1.png").put("video", clip))), root));
        // The photo's link changed, and the image that didn't save may be it.
        assertTrue(DocumentFiles.lacksSaved(old, new JSONObject().put("blocks", new JSONArray().put(image(photo + "?v=2", null)).put(savedGif)), root));
        assertFalse(DocumentFiles.lacksSaved(old, new JSONObject().put("blocks", new JSONArray().put(image(photo + "?v=2", "0.png")).put(savedGif)), root));
        // Neither copy has the last image, and the new one is missing one of its own.
        assertFalse(DocumentFiles.lacksSaved(old, new JSONObject().put("blocks", new JSONArray().put(image(photo, "0.png")).put(savedGif)
            .put(image(gone, null)).put(image("https://example.org/new.png", null))), root));
        assertFalse(DocumentFiles.lacksSaved(old, new JSONObject().put("blocks", new JSONArray().put(savedGif)), root));
    }

    @Test public void aSavedImageStandsInForOnlyOneImage() throws Exception {
        Files.write(new File(root, "0.png").toPath(), new byte[]{1});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/a.png", "0.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/a.png", null))
            .put(image("https://example.org/a.png", null)));
        DocumentFiles.keepImages(old, fresh, root, 100, false);
        assertEquals("0.png", fresh.getJSONArray("blocks").getJSONObject(0).getString("file"));
        assertFalse(fresh.getJSONArray("blocks").getJSONObject(1).has("file"));
    }

    @Test public void anUpdatedPictureKeepsTheNameItsHighlightKnowsItBy() throws Exception {
        File root = folder.newFolder(), images = new File(root, "images"), staging = new File(root, "staging");
        images.mkdirs();
        String chart = "data:image/png;base64,iVBORw==", note = "data:image/gif;base64,R0lGOA==", other = "data:image/png;base64,iVBORwE=";
        Files.write(new File(images, "0.png").toPath(), java.util.Base64.getDecoder().decode("iVBORw=="));
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image").put("file", "0.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image(note, null).put("aside", true)).put(image(chart, null)));
        assertEquals(java.util.Arrays.asList("0.png", "1.gif"), update(old, fresh, staging, images));
        assertEquals("0.png", fresh.getJSONArray("blocks").getJSONObject(1).getString("file"));
        // Another picture in its place must not overwrite the one the saved article shows until the update is whole.
        JSONObject swapped = new JSONObject().put("blocks", new JSONArray().put(image(other, null)));
        assertEquals(java.util.Arrays.asList("999.png"), update(old, swapped, new File(root, "second"), images));
        assertEquals("999.png", swapped.getJSONArray("blocks").getJSONObject(0).getString("file"));
        // X's larger size of a picture replaces the smaller one saved before it.
        String photo = "https://pbs.twimg.com/media/PHOTO?format=png&name=";
        old = new JSONObject().put("blocks", new JSONArray().put(image(photo + "small", "0.png")));
        fresh = new JSONObject().put("blocks", new JSONArray().put(image(photo + "large", "0.png")));
        Files.write(new File(staging, "0.png").toPath(), new byte[]{1, 2, 3});
        assertEquals(java.util.Arrays.asList("0.png"), DocumentFiles.newNames(old, fresh, staging, images, java.util.Arrays.asList("0.png")));
    }

    @Test public void aChangedPictureAtTheSameAddressWaitsUnderAnotherName() throws Exception {
        // An update stopped halfway must not leave yesterday's words with today's chart.
        File root = folder.newFolder(), images = new File(root, "images"), staging = new File(root, "staging");
        images.mkdirs(); staging.mkdirs();
        Files.write(new File(images, "0.png").toPath(), new byte[]{1});
        Files.write(new File(staging, "0.png").toPath(), new byte[]{2});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/latest.png", "0.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/latest.png", "0.png")));
        assertEquals(java.util.Arrays.asList("999.png"), DocumentFiles.newNames(old, fresh, staging, images, java.util.Arrays.asList("0.png")));
        assertEquals("999.png", fresh.getJSONArray("blocks").getJSONObject(0).getString("file"));
        // Its next one can be of another type, and each needs a number of its own.
        Files.write(new File(images, "998.gif").toPath(), new byte[]{3});
        Files.write(new File(staging, "0.png").toPath(), new byte[]{2});
        fresh.getJSONArray("blocks").getJSONObject(0).put("file", "0.png");
        Files.write(new File(images, "999.gif").toPath(), new byte[]{4});
        fresh.getJSONArray("blocks").put(image("https://example.org/failed.png", null).put("stem", "997"));
        assertEquals(java.util.Arrays.asList("996.png"), DocumentFiles.newNames(old, fresh, staging, images, java.util.Arrays.asList("0.png")));
        // A file no saved picture uses was left by an update that stopped, so it holds no name back.
        Files.write(new File(staging, "0.png").toPath(), new byte[]{2});
        fresh.getJSONArray("blocks").getJSONObject(0).put("file", "0.png");
        assertEquals(java.util.Arrays.asList("0.png"), DocumentFiles.newNames(new JSONObject().put("blocks", new JSONArray()), fresh, staging, images, java.util.Arrays.asList("0.png")));
    }

    @Test public void aPictureShownTwiceKeepsBothItsFilesWhenOneFailsToDownload() throws Exception {
        for (int i = 0; i < 2; i++) Files.write(new File(root, i + ".png").toPath(), new byte[]{1});
        String link = "https://example.org/a.png";
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image(link, "1.png")).put(image(link, "0.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image(link, null).put("stem", "0")).put(image(link, "1.png")));
        DocumentFiles.keepImages(old, fresh, root, 100, false);
        assertEquals("0.png", fresh.getJSONArray("blocks").getJSONObject(0).getString("file"));
    }

    @Test public void aPictureMovedByOneAtItsOldAddressKeepsItsName() throws Exception {
        File root = folder.newFolder(), images = new File(root, "images"), staging = new File(root, "staging");
        images.mkdirs(); staging.mkdirs();
        String first = "https://example.org/fig1.png", second = "https://example.org/fig2.png";
        Files.write(new File(images, "0.png").toPath(), new byte[]{1});
        Files.write(new File(staging, "0.png").toPath(), new byte[]{2});
        Files.write(new File(staging, "1.png").toPath(), new byte[]{1});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image(first, "0.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image(first, "0.png")).put(image(second, "1.png")));
        assertEquals(java.util.Arrays.asList("2.png", "0.png"), DocumentFiles.matchNames(old, fresh, staging, images, java.util.Arrays.asList("0.png", "1.png")));
        assertEquals("0.png", fresh.getJSONArray("blocks").getJSONObject(1).getString("file"));
    }

    @Test public void anotherPictureWithTheSameFileNameDoesNotTakeTheName() throws Exception {
        File root = folder.newFolder(), images = new File(root, "images"), staging = new File(root, "staging");
        images.mkdirs(); staging.mkdirs();
        Files.write(new File(images, "0.png").toPath(), new byte[]{1});
        Files.write(new File(staging, "0.png").toPath(), new byte[]{2});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/may/chart.png", "0.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/june/chart.png", "0.png")));
        assertEquals(java.util.Arrays.asList("1.png"), DocumentFiles.matchNames(old, fresh, staging, images, java.util.Arrays.asList("0.png")));
    }

    @Test public void aPictureAtANewAddressKeepsItsName() throws Exception {
        File root = folder.newFolder(), images = new File(root, "images"), staging = new File(root, "staging");
        images.mkdirs(); staging.mkdirs();
        for (int i = 0; i < 2; i++) Files.write(new File(images, i + ".png").toPath(), new byte[]{(byte)i});
        // The new capture's first picture is new, and the two saved ones follow it in the other order.
        for (int i = 0; i < 3; i++) Files.write(new File(staging, i + ".png").toPath(), new byte[]{(byte)(2 - i)});
        JSONObject old = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/a.png?sig=1", "0.png")).put(image("https://example.org/b.png?sig=1", "1.png")));
        JSONObject fresh = new JSONObject().put("blocks", new JSONArray().put(image("https://example.org/c.png", "0.png"))
            .put(image("https://example.org/b.png?sig=2", "1.png")).put(image("https://example.org/a.png?sig=2", "2.png")));
        assertEquals(java.util.Arrays.asList("3.png", "1.png", "0.png"),
            DocumentFiles.matchNames(old, fresh, staging, images, java.util.Arrays.asList("0.png", "1.png", "2.png")));
        String[] names = {"3.png", "1.png", "0.png"};
        for (int i = 0; i < 3; i++) {
            assertEquals(names[i], fresh.getJSONArray("blocks").getJSONObject(i).getString("file"));
            assertArrayEquals(new byte[]{(byte)(2 - i)}, Files.readAllBytes(new File(staging, names[i]).toPath()));
        }
    }

    private static java.util.List<String> update(JSONObject old, JSONObject fresh, File staging, File images) throws Exception {
        ImageDownloads.plan(fresh, old);
        java.util.List<String> names = ImageDownloads.save(fresh, java.util.Collections.emptyMap(), "test", java.util.Collections.emptyMap(), staging, (done, count) -> { });
        names = DocumentFiles.newNames(old, fresh, staging, images, DocumentFiles.matchNames(old, fresh, staging, images, names));
        java.util.Collections.sort(names);
        return names;
    }
}
