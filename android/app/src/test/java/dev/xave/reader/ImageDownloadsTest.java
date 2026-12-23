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
import java.util.ArrayList;
import java.util.Base64;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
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

    private static final String PNG = "data:image/png;base64,iVBORw==", GIF = "data:image/gif;base64,R0lGOA==";

    private static JSONObject picture(String url) throws Exception { return new JSONObject().put("kind", "image").put("url", url); }
    private static JSONObject pictures(JSONObject... images) throws Exception { return new JSONObject().put("blocks", new JSONArray(Arrays.asList(images))); }

    /** Saves fresh over before and returns each picture's name, or the empty string for one that has no file. */
    private List<String> recapture(JSONObject before, JSONObject fresh) throws Exception {
        if (before != null) ImageDownloads.plan(fresh, before);
        ImageDownloads.save(fresh, Collections.emptyMap(), "test", Collections.emptyMap(), folder.newFolder(), (done, count) -> { });
        List<String> names = new ArrayList<>();
        for (int i = 0; i < fresh.getJSONArray("blocks").length(); i++) names.add(fresh.getJSONArray("blocks").getJSONObject(i).optString("file"));
        return names;
    }

    @Test public void aRecapturedImageKeepsTheNameItsHighlightKnowsItBy() throws Exception {
        // Saved inline images have no address left, so they match in order, apart from those in asides.
        JSONObject chart = new JSONObject().put("kind", "image").put("file", "0.png");
        assertEquals(Arrays.asList("1.gif", "0.png"), recapture(pictures(chart), pictures(picture(GIF).put("aside", true), picture(PNG))));
        // Unreachable addresses, so both fail, and a new image between them must not take either's name.
        String one = "https://localhost:1/one.png", two = "https://localhost:1/two.png";
        JSONObject saved = pictures(picture(one).put("file", "0.png"), picture(two).put("file", "1.png"));
        JSONObject failed = pictures(picture(GIF).put("aside", true), picture(one), picture(two));
        assertEquals(Arrays.asList("2.gif", "", ""), recapture(saved, failed));
        // The retry finds the images there again.
        for (int i = 1; i < 3; i++) failed.getJSONArray("blocks").getJSONObject(i).put("url", PNG);
        ImageDownloads.save(failed, Collections.emptyMap(), "test", Collections.singletonMap("2.gif", 4L), folder.newFolder(), (done, count) -> { });
        assertEquals("0.png", failed.getJSONArray("blocks").getJSONObject(1).getString("file"));
        assertEquals("1.png", failed.getJSONArray("blocks").getJSONObject(2).getString("file"));
    }

    @Test public void aQuotesImageComesAfterTheAuthorsOwn() throws Exception {
        // Kept beside the saved copy, whose highlights it shares, a new copy names the author's images as that one did.
        assertEquals(Arrays.asList("1.gif", "0.png"), recapture(null, pictures(picture(GIF).put("ofQuote", true), picture(PNG))));
        JSONObject doc = pictures(picture(GIF).put("ofQuote", true));
        for (int i = 0; i < 200; i++) doc.getJSONArray("blocks").put(picture(PNG));
        List<String> names = recapture(null, doc);
        assertEquals("", names.get(0));
        assertEquals("199.png", names.get(200));
        // The one past the limit isn't an image to try again.
        doc.getJSONArray("blocks").getJSONObject(0).put("url", "https://example.org/quote.png");
        assertEquals(0, ImageDownloads.retryable(doc, name -> true));
    }

    @Test public void aNewImageDoesNotTakeTheNameOfOneThatIsGone() throws Exception {
        JSONObject saved = pictures(picture("https://localhost:1/one.png").put("file", "0.png"), picture("https://localhost:1/gone.png").put("file", "1.png"));
        assertEquals(Arrays.asList("2.gif", ""), recapture(saved, pictures(picture(GIF).put("aside", true), picture("https://localhost:1/one.png"))));
    }

    @Test public void anImageAtARenewedAddressKeepsItsNameThroughARetry() throws Exception {
        JSONObject saved = pictures(picture("https://localhost:1/a.png?sig=1").put("file", "0.png"), picture("https://localhost:1/x/b.png").put("file", "1.png"));
        JSONObject fresh = pictures(picture("https://localhost:1/new.png"), picture("https://localhost:1/y/b.png"), picture("https://localhost:1/a.png?sig=2"));
        assertEquals(Arrays.asList("", "", ""), recapture(saved, fresh));
        for (int i = 0; i < 3; i++) fresh.getJSONArray("blocks").getJSONObject(i).put("url", PNG);
        ImageDownloads.save(fresh, Collections.emptyMap(), "test", Collections.emptyMap(), folder.newFolder(), (done, count) -> { });
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 3; i++) names.add(fresh.getJSONArray("blocks").getJSONObject(i).getString("file"));
        assertEquals(Arrays.asList("2.png", "1.png", "0.png"), names);
    }

    @Test public void aGifKeepsItsNumberWhenOnlyItsClipSaved() throws Exception {
        JSONObject gif = picture(PNG).put("video", "https://localhost:1/a.mp4").put("clip", "1.mp4").put("stem", "1");
        ImageDownloads.save(pictures(gif), Collections.emptyMap(), "test", Collections.singletonMap("1.mp4", 4L), folder.newFolder(), (done, count) -> { });
        assertEquals("1.png", gif.getString("file"));
        // Nor does a new picture take the number of a clip saved without its still.
        JSONObject still = picture("https://localhost:1/a.png").put("video", "https://localhost:1/a.mp4");
        JSONObject fresh = pictures(picture(PNG), new JSONObject(still.toString()));
        assertEquals("1.png", recapture(pictures(still.put("clip", "0.mp4")), fresh).get(0));
    }

    @Test public void aCopyStoredBeforeItsImagesDownloadAlreadyKnowsTheirNames() throws Exception {
        JSONObject saved = pictures(picture("https://localhost:1/one.png").put("file", "0.png"), picture("https://localhost:1/two.png").put("file", "1.png"));
        JSONObject fresh = pictures(picture("https://localhost:1/new.png"), picture("https://localhost:1/two.png"));
        ImageDownloads.plan(fresh, saved);
        // Android closes Xave here, and the images download from the stored text on a retry.
        JSONObject stored = new JSONObject(fresh.toString());
        for (int i = 0; i < 2; i++) stored.getJSONArray("blocks").getJSONObject(i).put("url", PNG);
        ImageDownloads.save(stored, Collections.emptyMap(), "test", Collections.emptyMap(), folder.newFolder(), (done, count) -> { });
        assertEquals("2.png", stored.getJSONArray("blocks").getJSONObject(0).getString("file"));
        assertEquals("1.png", stored.getJSONArray("blocks").getJSONObject(1).getString("file"));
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
        // A capture keeps at most 32 MB of images, and this one already has all of it.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "http://example.org/a.jpg").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 32L * 1024 * 1024),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(1).has("file"));
    }

    @Test public void aFileSharedByImagesCountsOnceTowardTheSizeLimit() throws Exception {
        // Eight images name one 4 MB file, which leaves 28 MB of the 32 MB limit.
        JSONArray blocks = new JSONArray();
        for (int i=0; i<8; i++) blocks.put(new JSONObject().put("kind", "image").put("file", "0.jpg"));
        blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw=="));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 4L * 1024 * 1024),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertTrue(doc.getJSONArray("blocks").getJSONObject(8).has("file"));
    }

    @Test public void aStoredFileTheSaveDoesNotNameCountsTowardTheSizeLimit() throws Exception {
        // A capture stopped by Android after writing 32 MB of images but before naming them in the save.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("7.jpg", 32L * 1024 * 1024),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(0).has("file"));
    }

    @Test public void aDownloadReplacingALeftoverFileDoesNotCountItTwice() throws Exception {
        // A capture stopped by Android left eight 4 MB files unnamed; downloading the first image again replaces one.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw==")));
        Map<String, Long> stored = new HashMap<>();
        for (int i=0; i<8; i++) stored.put(i + ".png", 4L * 1024 * 1024);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", stored, new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertEquals("0.png", doc.getJSONArray("blocks").getJSONObject(0).getString("file"));
    }

    @Test public void anImageTooBigForWhatIsLeftDoesNotUseUpTheLimit() throws Exception {
        // 4 bytes are left. Three 6-byte images take every download thread first, then a 3-byte one still fits.
        JSONArray blocks = new JSONArray().put(new JSONObject().put("kind", "image").put("file", "0.jpg"));
        for (int i=0; i<3; i++) blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw0K"));
        blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/gif;base64,R0lG"));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 32L * 1024 * 1024 - 4),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        assertTrue(doc.getJSONArray("blocks").getJSONObject(4).has("file"));
    }

    private static final int MB = 1024 * 1024;

    // An inline GIF of the given size; only its length matters to the downloader.
    private static JSONObject gifOf(int bytes) throws Exception {
        byte[] data = new byte[bytes];
        data[0] = 'G'; data[1] = 'I'; data[2] = 'F';
        return new JSONObject().put("kind", "image").put("url", "data:image/gif;base64," + Base64.getEncoder().encodeToString(data));
    }

    @Test public void anImageUpToFifteenMegabytesSaves() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray().put(gifOf(15 * MB)));
        File images = new File(folder.getRoot(), "images");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), images, (done, count) -> { });
        assertEquals(15 * MB, new File(images, doc.getJSONArray("blocks").getJSONObject(0).getString("file")).length());
    }

    @Test public void anImageOverFifteenMegabytesStaysMissingWithoutLeavingPartOfIt() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray().put(gifOf(15 * MB + 1)));
        File images = new File(folder.getRoot(), "images");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), images, (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(0).has("file"));
        assertEquals(0, images.listFiles().length);
    }

    @Test public void anImageThatOutgrowsTheRoomLeftStaysMissingWithoutLeavingPartOfIt() throws Exception {
        // 1 MB is left, so the 2 MB image stops partway through writing.
        JSONObject doc = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "image").put("file", "0.jpg")).put(gifOf(2 * MB)));
        File images = new File(folder.getRoot(), "images");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("0.jpg", 31L * MB), images, (done, count) -> { });
        assertFalse(doc.getJSONArray("blocks").getJSONObject(1).has("file"));
        assertEquals(0, images.listFiles().length);
    }

    @Test public void ordinaryImagesSaveBeforeALargeOneTakesTheRoom() throws Exception {
        // 29 MB are left. A GIF just over 4 MB comes first in the post, then seven images just under 4 MB: those fit,
        // then the GIF doesn't. Saved in one round, the GIF would finish with the first of them and take a later one's room.
        JSONArray blocks = new JSONArray().put(new JSONObject().put("kind", "image").put("file", "9.jpg")).put(gifOf(4 * MB + 1));
        for (int i=0; i<7; i++) blocks.put(gifOf(4 * MB - 1024));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.singletonMap("9.jpg", 3L * MB),
            new File(folder.getRoot(), "staging"), (done, count) -> { });
        for (int i=2; i<9; i++) assertTrue("Image " + i + " lost its room", doc.getJSONArray("blocks").getJSONObject(i).has("file"));
        assertFalse("The large image took room it didn't have", doc.getJSONArray("blocks").getJSONObject(1).has("file"));
    }

    @Test public void aLargeImageSavesWithTheRoomLeftAfterTheOthers() throws Exception {
        JSONArray blocks = new JSONArray().put(gifOf(10 * MB));
        for (int i=0; i<5; i++) blocks.put(gifOf(MB));
        JSONObject doc = new JSONObject().put("blocks", blocks);
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), new File(folder.getRoot(), "staging"), (done, count) -> { });
        for (int i=0; i<6; i++) assertTrue("Image " + i + " missing", doc.getJSONArray("blocks").getJSONObject(i).has("file"));
    }

    @Test public void progressCountsEachDownloadOnceIncludingOnesThatWaitForTheSecondRound() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray().put(gifOf(5 * MB)).put(gifOf(MB)).put(gifOf(16 * MB)));
        List<int[]> calls = Collections.synchronizedList(new ArrayList<>());
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), new File(folder.getRoot(), "staging"),
            (done, count) -> calls.add(new int[]{done, count}));
        assertEquals(3, calls.size());
        for (int[] call : calls) assertEquals(3, call[1]);
        assertEquals(3, calls.stream().mapToInt(c -> c[0]).max().getAsInt());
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
        assertEquals(java.util.Arrays.asList("https://pbs.twimg.com/media/a.jpg", "https://video.twimg.com/tweet_video/b.mp4",
            "https://pbs.twimg.com/media/c.jpg", "https://video.twimg.com/tweet_video/c.mp4"),
            ImageDownloads.missing(doc, Collections.singleton("1.jpg")::contains));
    }

    @Test public void anUpdateMayLackOnlyWhatTheSavedCopyLacked() throws Exception {
        String photo = "https://example.org/photo.jpg", placeholder = "https://example.org/loading.gif";
        JSONObject saved = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("url", photo).put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("url", placeholder)));
        List<String> before = ImageDownloads.missing(saved, "0.jpg"::equals);
        assertTrue(ImageDownloads.lacksOnly(before, before));
        assertTrue(ImageDownloads.lacksOnly(Collections.emptyList(), before));
        assertFalse(ImageDownloads.lacksOnly(Collections.singletonList(photo), before));
        // The photo's slot now shows the placeholder too.
        assertFalse(ImageDownloads.lacksOnly(java.util.Arrays.asList(placeholder, placeholder), before));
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

    @Test public void anInlineSvgSavesAsAFile() throws Exception {
        JSONObject doc = capture("data:image/svg+xml;base64,PHN2Zy8+");
        File images = new File(folder.getRoot(), "images");
        ImageDownloads.save(doc, Collections.emptyMap(), "test", Collections.emptyMap(), images, (done, count) -> { });
        assertEquals("0.svg", doc.getJSONArray("blocks").getJSONObject(1).getString("file"));
        assertArrayEquals("<svg/>".getBytes("UTF-8"), Files.readAllBytes(new File(images, "0.svg").toPath()));
    }

    @Test public void anArticleSavesItsHundredthImage() throws Exception {
        JSONArray blocks = new JSONArray();
        for (int i = 0; i < 100; i++) blocks.put(new JSONObject().put("kind", "image").put("url", "data:image/png;base64,iVBORw=="));
        ImageDownloads.save(new JSONObject().put("blocks", blocks), Collections.emptyMap(), "test", Collections.emptyMap(),
            new File(folder.getRoot(), "images"), (done, count) -> { });
        assertEquals("99.png", blocks.getJSONObject(99).getString("file"));
    }

    @Test public void anImageRedirectLeadsOnlyToAnotherSecureWebAddress() {
        String link = "https://example.org/images/a.png";
        assertEquals("https://cdn.example.net/a.png", ImageDownloads.redirected(link, "https://cdn.example.net/a.png"));
        assertEquals("https://example.org/b.png", ImageDownloads.redirected(link, "/b.png"));
        for (String refused : new String[]{null, "http://example.org/b.png", "file:///data/a.png", "https://bob:secret@example.org/b.png"})
            assertEquals(refused, null, ImageDownloads.redirected(link, refused));
    }
}
