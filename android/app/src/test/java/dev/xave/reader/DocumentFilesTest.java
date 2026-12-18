package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
        assertEquals("@bob · Article · 1 min read", DocumentFiles.summary(saved).getString("detail"));
        Files.delete(saved.toPath());
        assertEquals("@bob · Article · 1 min read", DocumentFiles.summary(saved).getString("detail"));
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
        assertEquals("data:image/png;base64,iVBORw==", DocumentFiles.dataUrl(stored));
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
}
