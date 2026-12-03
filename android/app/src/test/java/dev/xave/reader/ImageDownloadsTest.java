package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ImageDownloadsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static JSONObject capture(String imageUrl) throws Exception {
        return new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "text").put("text", "A post"))
            .put(new JSONObject().put("kind", "image").put("url", imageUrl).put("text", "A diagram")));
    }

    @Test public void inlineImageIsSavedAsAFileAndItsPayloadLeavesTheArticle() throws Exception {
        JSONObject doc = capture("data:image/png;base64,iVBORw==");
        File images = new File(folder.getRoot(), "images");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), images, (done, count) -> { });
        JSONObject image = doc.getJSONArray("blocks").getJSONObject(1);
        assertEquals("0.png", image.getString("file"));
        assertFalse(image.has("url"));
        assertArrayEquals(new byte[]{(byte)0x89, 'P', 'N', 'G'}, Files.readAllBytes(new File(images, "0.png").toPath()));
    }

    @Test public void insecureImageUrlIsNotFetchedAndStaysAPlaceholder() throws Exception {
        JSONObject doc = capture("http://example.org/a.png");
        File images = new File(folder.getRoot(), "images");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), images, (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(1).has("file"));
        assertEquals(0, images.listFiles().length);
    }

    @Test public void savingAgainDownloadsOnlyTheImagesStillMissing() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("url", "data:image/gif;base64,R0lGOA==")));
        File staging = new File(folder.getRoot(), "staging");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 3L), staging, (done, count) -> { });
        JSONArray blocks = doc.getJSONArray("blocks");
        assertEquals("0.jpg", blocks.getJSONObject(0).getString("file"));
        assertFalse(new File(staging, "0.png").exists());
        assertEquals("1.gif", blocks.getJSONObject(1).getString("file"));
        assertArrayEquals(new byte[]{'G', 'I', 'F', '8'}, Files.readAllBytes(new File(staging, "1.gif").toPath()));
    }

    @Test public void imagesAlreadySavedCountTowardTheSizeLimit() throws Exception {
        // A capture keeps at most 16 MB of images, and this one already has all of it.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "http://example.org/a.jpg").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 16L * 1024 * 1024),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(1).has("file"));
    }

    @Test public void aFileSharedByImagesCountsOnceTowardTheSizeLimit() throws Exception {
        // Four images name one 4 MB file, which leaves 12 MB of the 16 MB limit.
        JSONArray blocks = new JSONArray();
        for (int i=0; i<4; i++) blocks.put(new JSONObject().put("kind", "image").put("file", "0.jpg"));
        blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw=="));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 4L * 1024 * 1024),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertTrue(doc.getJSONArray("blocks").getJSONObject(4).has("file"));
    }

    @Test public void aStoredFileTheSaveDoesNotNameCountsTowardTheSizeLimit() throws Exception {
        // A capture stopped by Android after writing 16 MB of images but before naming them in the save.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("7.jpg", 16L * 1024 * 1024),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(0).has("file"));
    }

    @Test public void aDownloadReplacingALeftoverFileDoesNotCountItTwice() throws Exception {
        // A capture stopped by Android left four 4 MB files unnamed; downloading the first image again replaces one.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        Map<String, Long> stored = new HashMap<>();
        for (int i=0; i<4; i++) stored.put(i + ".png", 4L * 1024 * 1024);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", stored, new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertEquals("0.png", doc.getJSONArray("blocks").getJSONObject(0).getString("file"));
    }

    @Test public void anImageTooBigForWhatIsLeftDoesNotUseUpTheLimit() throws Exception {
        // 4 bytes are left. Three 6-byte images take every download thread first, then a 3-byte one still fits.
        JSONArray blocks = new JSONArray().put(new JSONObject().put("kind", "image").put("file", "0.jpg"));
        for (int i=0; i<3; i++) blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw0K"));
        blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/gif;base64,R0lG"));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 16L * 1024 * 1024 - 4),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertTrue(doc.getJSONArray("blocks").getJSONObject(4).has("file"));
    }

    @Test public void onlyMissingImagesWithALinkCanBeRetried() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "text").put("text", "A post"))
            .put(new JSONObject().put("kind", "image").put("url", "https://pbs.twimg.com/media/a.jpg").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("url", "https://pbs.twimg.com/media/b.jpg"))
            .put(new JSONObject().put("kind", "image").put("text", "An inline image whose payload was dropped")));
        assertEquals(1, ImageDownloads.retryable(doc, Collections.singleton("0.jpg")::contains));
    }

    @Test public void eachMissingFileOrGifClipCanBeRetried() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "https://pbs.twimg.com/media/a.jpg").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("url", "https://pbs.twimg.com/media/b.jpg").put("file", "1.jpg")
                .put("video", "https://video.twimg.com/tweet_video/b.mp4"))
            .put(new JSONObject().put("kind", "image").put("url", "https://pbs.twimg.com/media/c.jpg")
                .put("video", "https://video.twimg.com/tweet_video/c.mp4")));
        // The first image's file is named but absent, as in a backup missing it. The second GIF has its poster but not
        // its clip, and the third has neither.
        assertEquals(4, ImageDownloads.retryable(doc, Collections.singleton("1.jpg")::contains));
    }

    @Test public void aFileTheSaveNamesButLacksIsDownloadedAgain() throws Exception {
        JSONObject doc = capture("data:image/png;base64,iVBORw==");
        doc.getJSONArray("blocks").getJSONObject(1).put("file", "0.png");
        File staging = new File(folder.getRoot(), "staging");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), staging, (done, count) -> { });
        String name = doc.getJSONArray("blocks").getJSONObject(1).getString("file");
        assertArrayEquals(new byte[]{(byte)0x89, 'P', 'N', 'G'}, Files.readAllBytes(new File(staging, name).toPath()));
    }

    @Test public void aDownloadNeverTakesTheNameOfAnotherImagesFile() throws Exception {
        // A restored save whose first image owns the name the second would get from its position.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "1.png"))
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        File staging = new File(folder.getRoot(), "staging");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("1.png", 3L), staging, (done, count) -> { });
        JSONArray blocks = doc.getJSONArray("blocks");
        assertEquals("1.png", blocks.getJSONObject(0).getString("file"));
        String name = blocks.getJSONObject(1).getString("file");
        assertNotEquals("1.png", name);
        assertArrayEquals(new byte[]{(byte)0x89, 'P', 'N', 'G'}, Files.readAllBytes(new File(staging, name).toPath()));
    }

    @Test public void saveReturnsOnlyTheFilesItWrote() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw=="))
            .put(new JSONObject().put("kind", "image").put("url", "http://example.org/b.jpg").put("file", "1.jpg")));
        assertEquals(Collections.singletonList("0.png"),
            ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), new File(folder.getRoot(), "staging"), (done, count) -> { }));
    }

    @Test public void aDownloadGetsANameTheReaderAccepts() throws Exception {
        // A restored save of 1,000 images whose second image owns the name the first would get from its position.
        JSONArray blocks = new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw=="))
            .put(new JSONObject().put("kind", "image").put("file", "0.jpg"));
        for (int i=2; i<1000; i++) blocks.put(new JSONObject().put("kind", "image"));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 3L),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertTrue(ReaderDocument.imageFile(doc.getJSONArray("blocks").getJSONObject(0).getString("file")));
    }

    @Test public void readLimitedStopsAtTheSizeLimit() throws Exception {
        byte[] ten = new byte[10];
        assertEquals(10, ImageDownloads.readLimited(new ByteArrayInputStream(ten), 10, Long.MAX_VALUE).length);
        try {
            ImageDownloads.readLimited(new ByteArrayInputStream(ten), 9, Long.MAX_VALUE);
            fail("Read past the size limit");
        } catch (Exception expected) { }
    }
}
