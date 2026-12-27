package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;

public final class ReaderDocumentTest {
    @Test public void quotedTextKeepsItsOwnAuthorAndCannotInjectMarkup() throws Exception {
        JSONObject doc = article().put("quotes", new JSONArray().put(new JSONObject()
            .put("author", "other").put("text", "Separate <script>words</script>")));
        doc.getJSONArray("blocks").put(text("[Quoted post — see original]").put("quote", 0)
            .put("url", "https://x.com/other/status/2"));
        String html = ReaderDocument.html(doc, name -> null);
        assertTrue(html.contains("@other"));
        assertTrue(html.contains("Separate &lt;script&gt;words&lt;/script&gt;"));
        assertTrue(html.contains("https://x.com/other/status/2"));
        assertFalse(html.contains("<script>"));
    }

    @Test public void aQuotedPostsPictureShowsInTheQuoteAndThePostsOwnDoesNot() throws Exception {
        JSONObject own = new JSONObject().put("kind", "image").put("text", "Own chart");
        JSONObject quoted = new JSONObject().put("kind", "image").put("text", "Quoted chart").put("ofQuote", true);
        JSONObject doc = article().put("quotes", new JSONArray().put(new JSONObject().put("author", "other").put("text", "Quoted words")))
            .put("blocks", new JSONArray().put(own).put(text("[Quoted post — see original]").put("quote", 0)).put(quoted).put(text("After the quote")));
        String html = ReaderDocument.html(doc, name -> null);
        int open = html.indexOf("<blockquote>"), close = html.indexOf("</blockquote>");
        assertEquals("Drew two boxes for one quote", open, html.lastIndexOf("<blockquote>"));
        assertTrue(html.contains("Own chart") && html.indexOf("Own chart") < open);
        assertTrue(open < html.indexOf("Quoted words") && html.indexOf("Quoted words") < html.indexOf("Quoted chart"));
        assertTrue(html.indexOf("Quoted chart") < close && close < html.indexOf("After the quote"));
    }

    @Test public void anAsidesImageAtARenewedAddressStillCounts() throws Exception {
        JSONObject image = new JSONObject().put("kind", "image").put("aside", true);
        JSONObject saved = new JSONObject().put("blocks", new JSONArray().put(new JSONObject(image.toString()).put("url", "https://example.org/a.png?sig=1")));
        assertEquals(1, ReaderDocument.imageCount(new JSONObject().put("blocks", new JSONArray().put(new JSONObject(image.toString()).put("url", "https://example.org/a.png?sig=2"))), saved));
        assertEquals(0, ReaderDocument.imageCount(new JSONObject().put("blocks", new JSONArray().put(new JSONObject(image.toString()).put("url", "https://example.org/b.png"))), saved));
    }

    @Test public void theOnlyPictureOfAQuoteWithoutWordsIsStillInAQuote() throws Exception {
        JSONObject doc = article().put("blocks", new JSONArray().put(text("[Quoted post — see original]"))
            .put(new JSONObject().put("kind", "image").put("text", "Quoted chart").put("ofQuote", true)));
        String html = ReaderDocument.html(doc, name -> null);
        int open = html.indexOf("<blockquote>"), picture = html.indexOf("Quoted chart");
        assertTrue(open >= 0 && open < picture && picture < html.indexOf("</blockquote>"));
        // Its author's name goes above it when the page gave one.
        doc.put("quotes", new JSONArray().put(new JSONObject().put("author", "june").put("text", ""))).getJSONArray("blocks").getJSONObject(0).put("quote", 0);
        html = ReaderDocument.html(doc, name -> null);
        assertTrue(html.indexOf("<blockquote>") < html.indexOf("@june") && html.indexOf("@june") < html.indexOf("Quoted chart"));
    }

    @Test public void savedArticleKeepsTheShortLinkThatOpenedItFromAThread() throws Exception {
        JSONObject doc = article().put("source", "https://example.org/post").put("linkedFrom", "https://t.co/abc123");
        JSONObject summary = ReaderDocument.summary(doc);
        assertEquals("https://example.org/post", summary.getString("source"));
        assertEquals("https://t.co/abc123", summary.optString("linkedFrom"));
    }

    @BeforeClass public static void fixClockAndLocale() {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    private static String marked(JSONObject doc, int start, int end) {
        return ReaderDocument.html(doc, false, false, name -> null, Collections.singletonList(new int[] {start, end}), Collections.emptySet());
    }

    private static JSONObject text(String text) throws Exception { return new JSONObject().put("kind", "text").put("text", text); }
    private static JSONObject link(String text, String url) throws Exception { return new JSONObject().put("kind", "link").put("text", text).put("url", url); }

    /** An X Article opened from a share link, so its source names no author. */
    private static JSONObject article() throws Exception {
        JSONArray runs = new JSONArray()
            .put(new JSONObject().put("text", "Read "))
            .put(new JSONObject().put("text", "this important").put("bold", true))
            .put(new JSONObject().put("text", " sentence with "))
            .put(new JSONObject().put("text", "a reference").put("url", "https://example.org/reference?x=1&y=2"))
            .put(new JSONObject().put("text", " here."));
        JSONArray blocks = new JSONArray().put(new JSONObject().put("kind", "text").put("runs", runs))
            .put(new JSONObject().put("kind", "heading").put("level", 3).put("text", "Keep the useful structure"))
            .put(new JSONObject().put("kind", "listItem").put("depth", 1).put("marker", "3.").put("text", "A numbered step"))
            .put(new JSONObject().put("kind", "listItem").put("depth", 2).put("marker", "•").put("text", "A nested detail"))
            .put(new JSONObject().put("kind", "quote").put("text", "A clearly separated quotation."))
            .put(new JSONObject().put("kind", "code").put("text", "  if (offline) {\n    read();\n  }"));
        for (int i=0; i<12; i++) blocks.put(text("Paragraph " + i + ". The reader keeps the article in focus."));
        return new JSONObject().put("title", "A calmer offline reading experience")
            .put("source", "https://x.com/i/article/1234").put("savedAt", "Oct 21, 2026")
            .put("blocks", blocks);
    }

    /** Two posts in the shape capture.js emits: an ISO time from a signed-in page, visible text from an anonymous one. */
    private static JSONObject thread() throws Exception {
        JSONArray blocks = new JSONArray()
            .put(text("I rebuilt our build pipeline\nthree times this year."))
            .put(link("2026-10-19T12:40:11.000Z", "https://x.com/alice/status/1"))
            .put(new JSONObject().put("kind", "divider"))
            .put(text("1. Caching the dependency step."))
            .put(text("[Quoted post — see original]"))
            .put(link("6:21 PM · Oct 7, 2026", "https://x.com/alice/status/2"));
        return new JSONObject().put("title", "@alice · 2 posts").put("source", "https://x.com/alice/status/1")
            .put("savedAt", "Oct 21, 2026 8:40 PM").put("blocks", blocks);
    }

    @Test public void paragraphsLinksEmphasisHeadingsListsQuotesAndCodeRenderTogether() throws Exception {
        String html = ReaderDocument.html(article(), false, name -> null);
        assertTrue("Fragmented paragraph or missing inline formatting",
            html.contains("Read <strong>this important</strong> sentence with <a href=\"https://example.org/reference?x=1&amp;y=2\">a reference</a> here.</p>"));
        assertTrue("Lost block formatting", html.contains("<h3>") && html.contains("<blockquote>")
            && html.contains("<ol><li value=\"3\">A numbered step<ul><li>A nested detail</li></ul></li></ol>"));
        assertTrue("Lost code indentation", html.contains("<pre>  if (offline)"));
        assertTrue("Lost the final paragraph", html.contains("Paragraph 11"));
    }

    @Test public void hostileRunsAndRemoteImageSourcesStayInert() throws Exception {
        JSONObject hostile = new JSONObject().put("title", "<script>alert(1)</script>").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "text").put("runs", new JSONArray()
                .put(new JSONObject().put("text", "<img src=x onerror=alert(1)>").put("bold", true).put("url", "javascript:alert(1)"))
                .put(new JSONObject().put("text", "private").put("url", "https://name:secret@example.org/"))))
            .put(new JSONObject().put("kind", "image").put("url", "https://example.org/tracking.png").put("text", "\" onerror=alert(1)")));
        String safe = ReaderDocument.html(hostile, false, name -> null);
        assertTrue("Active content survived", !safe.contains("<script>") && !safe.contains("javascript:") && !safe.contains("src=\"https://"));
        assertFalse("Credential link survived", safe.contains("href=\"https://name:"));
        assertTrue("Missing escaping or CSP", safe.contains("&lt;img") && safe.contains("Content-Security-Policy"));
    }

    @Test public void threadsReadAsNumberedPostsWithReadableDatesThatLinkToEachPost() throws Exception {
        String reading = ReaderDocument.html(thread(), false, name -> null);
        assertTrue("Thread header lost its author or post count", reading.contains("<h1>@alice</h1>") && reading.contains("<p class='byline'>2 posts · <a href=\""));
        assertFalse("Merged same-author posts were called a thread", reading.contains("class='byline'>Thread"));
        assertTrue("Posts lost their number, date, or link",
            reading.contains("<a href=\"https://x.com/alice/status/1\"><span>1 / 2</span><span>Oct 19, 2026</span></a>")
            && reading.contains("<a href=\"https://x.com/alice/status/2\"><span>2 / 2</span><span>6:21 PM · Oct 7, 2026</span></a>"));
        assertFalse("Raw timestamp is still shown", reading.contains("2026-10-19T12:40"));
    }

    @Test public void placeholdersRenderAsNotesNotBracketedText() throws Exception {
        String reading = ReaderDocument.html(thread(), false, name -> null);
        assertTrue(reading.contains("<p class='note'>Quoted post — see original</p>"));
        assertFalse(reading.contains("[Quoted post"));
    }

    @Test public void quotedPostNoteLinksToTheQuotedPost() throws Exception {
        JSONObject linked = new JSONObject().put("kind", "text").put("text", "[Quoted post — see original]").put("url", "https://x.com/bob/status/3");
        String reading = ReaderDocument.html(new JSONObject().put("blocks", new JSONArray().put(linked)), false, name -> null);
        assertTrue(reading.contains("<p class='note'><a href=\"https://x.com/bob/status/3\">Quoted post — see original</a></p>"));

        JSONObject unsafe = new JSONObject().put("kind", "text").put("text", "[Quoted post — see original]").put("url", "javascript:alert(1)");
        String plain = ReaderDocument.html(new JSONObject().put("blocks", new JSONArray().put(unsafe)), false, name -> null);
        assertTrue(plain.contains("<p class='note'>Quoted post — see original</p>"));
        assertFalse("Unsafe link became an href", plain.contains("<a href"));
    }

    @Test public void aListThatStartsDeeperStillNestsInsideListItems() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "listItem").put("depth", 2).put("marker", "•").put("text", "Nested only"))
            .put(new JSONObject().put("kind", "listItem").put("depth", 1).put("marker", "-1.").put("text", "Below zero")));
        String html = ReaderDocument.html(doc, false, name -> null);
        assertTrue(html, html.contains("<ul><li><ul><li>Nested only</li></ul></li></ul><ol><li value=\"-1\">Below zero</li></ol>"));
    }

    @Test public void listItemsInATableOfDepthsNestAndClose() throws Exception {
        JSONArray blocks = new JSONArray()
            .put(new JSONObject().put("kind", "listItem").put("depth", 1).put("marker", "•").put("text", "One"))
            .put(new JSONObject().put("kind", "listItem").put("depth", 1).put("marker", "•").put("text", "Two"))
            .put(new JSONObject().put("kind", "listItem").put("depth", 2).put("marker", "1.").put("text", "Two point one"))
            .put(text("After"));
        String html = ReaderDocument.html(new JSONObject().put("blocks", blocks), false, name -> null);
        assertTrue(html.contains("<ul><li>One</li><li>Two<ol><li value=\"1\">Two point one</li></ol></li></ul><p>After</p>"));
    }

    @Test public void aHighlightAcrossABoldRunMarksInsideTheStrongTag() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray().put(new JSONObject("{kind:'text',runs:[{text:'Read '},{text:'this important',bold:true},{text:' now.'}]}")));
        String html = marked(doc, 2, 9);
        assertTrue(html, html.contains("<p>Re<mark>ad </mark><strong><mark>this</mark> important</strong> now.</p>"));
    }

    @Test public void aHighlightSkipsTheLeadingSpaceThePassageTextTrims() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray().put(new JSONObject("{kind:'text',runs:[{text:'\\n  Hello '},{text:'world',italic:true}]}")));
        String html = marked(doc, 6, 11);
        assertTrue(html, html.contains("Hello <em><mark>world</mark></em>"));
    }

    @Test public void highlightedTextIsEscapedWhole() throws Exception {
        String html = marked(new JSONObject().put("blocks", new JSONArray().put(text("Use A & B daily."))), 4, 9);
        assertTrue(html, html.contains("<p>Use <mark>A &amp; B</mark> daily.</p>"));
    }

    @Test public void aHighlightAcrossParagraphsMarksTheEndOfOneAndTheStartOfTheNext() throws Exception {
        String html = marked(new JSONObject().put("blocks", new JSONArray().put(text("First one.")).put(text("Second one."))), 6, 18);
        assertTrue(html, html.contains("<p>First <mark>one.</mark></p><p><mark>Second</mark> one.</p>"));
    }

    @Test public void highlightsReachCodeAndQuotedPosts() throws Exception {
        JSONObject code = new JSONObject().put("blocks", new JSONArray().put(new JSONObject().put("kind", "code").put("text", "  run();\n  stop();")));
        String html = marked(code, 9, 15);
        assertTrue(html, html.contains("<pre>  run();\n  <mark>stop()</mark>;</pre>"));
        JSONObject quoted = new JSONObject().put("quotes", new JSONArray().put(new JSONObject().put("author", "other").put("text", "Cats & dogs")))
            .put("blocks", new JSONArray().put(text("Intro.")).put(text("[Quoted post — see original]").put("quote", 0)));
        html = marked(quoted, 15, 19);
        assertTrue(html, html.contains("<blockquote>@other\n<mark>Cats</mark> &amp; dogs"));
    }

    @Test public void onlyHighlightedFiguresAreMarked() throws Exception {
        JSONObject doc = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "1.jpg")).put(new JSONObject().put("kind", "image").put("file", "2.jpg")));
        String html = ReaderDocument.html(doc, false, false, name -> new ReaderDocument.Picture("images/" + name, 0, 0, 1),
            Collections.emptyList(), Collections.singleton("1.jpg"));
        assertTrue(html, html.contains("<figure class='marked'><a href=\"images/1.jpg\">"));
        assertTrue(html, html.contains("<figure><a href=\"images/2.jpg\">"));
    }

    @Test public void aHighlightInAThreadLandsInTheRightPost() throws Exception {
        String html = marked(thread(), 56, 63);
        assertTrue(html, html.contains("<p>1. <mark>Caching</mark> the dependency step.</p>"));
        assertEquals(html, html.indexOf("<mark>"), html.lastIndexOf("<mark>"));
    }

    @Test public void saveConfirmationNamesThePostCountAndAuthorOrTheArticle() throws Exception {
        assertEquals("Saved 2 posts by @alice", ReaderDocument.savedMessage(thread()));
        assertEquals("Saved 1 post by @bob", ReaderDocument.savedMessage(new JSONObject().put("title", "@bob · 1 post")));
        assertEquals("Saved X Article by @bob", ReaderDocument.savedMessage(
            new JSONObject().put("title", "Why e-ink finally works").put("source", "https://x.com/bob/status/9")));
        assertEquals("Saved X Article", ReaderDocument.savedMessage(article()));
        assertEquals("Saved article from seangoedecke.com", ReaderDocument.savedMessage(
            new JSONObject().put("title", "AI mathematics").put("source", "https://www.seangoedecke.com/ai-mathematics/")));
    }

    @Test public void saveConfirmationCountsImagesThatDidNotDownload() throws Exception {
        JSONObject oneMissing = new JSONObject().put("title", "@alice · 2 posts").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image")));
        assertEquals("Saved 2 posts by @alice · 1 image not saved", ReaderDocument.savedMessage(oneMissing));

        JSONObject allSaved = new JSONObject().put("title", "@alice · 2 posts").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "0.jpg")));
        assertEquals("Saved 2 posts by @alice", ReaderDocument.savedMessage(allSaved));

        JSONObject threeMissing = new JSONObject().put("title", "Why e-ink finally works").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image"))
            .put(new JSONObject().put("kind", "image"))
            .put(new JSONObject().put("kind", "image")));
        assertEquals("Saved X Article · 3 images not saved", ReaderDocument.savedMessage(threeMissing));
    }

    @Test public void whileImagesSaveTheConfirmationCountsDownloadsInsteadOfMissingImages() throws Exception {
        JSONObject downloading = new JSONObject().put("title", "@alice · 2 posts").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image"))
            .put(new JSONObject().put("kind", "image")));
        assertEquals("Saved 2 posts by @alice · Saving images…", ReaderDocument.savingMessage(downloading, 0, 0));
        assertEquals("Saved 2 posts by @alice · Saving images 1/2", ReaderDocument.savingMessage(downloading, 1, 2));
    }

    @Test public void aTableKeepsItsCaptionHeaderCellsSpansAndLinks() throws Exception {
        JSONArray rows = new JSONArray()
            .put(new JSONArray().put(new JSONObject().put("text", "Model").put("header", true)).put(new JSONObject().put("text", "Score").put("header", true)))
            .put(new JSONArray().put(new JSONObject().put("text", "Small").put("rowspan", 2))
                .put(new JSONObject().put("text", "71%").put("runs", new JSONArray().put(new JSONObject().put("text", "71%").put("url", "https://example.org/small")))))
            .put(new JSONArray().put(new JSONObject().put("text", "69%")))
            .put(new JSONArray().put(new JSONObject().put("text", "No <large> run").put("colspan", 2)));
        JSONObject doc = new JSONObject().put("title", "Benchmarks").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "table").put("caption", "Results & runs").put("rows", rows).put("text", "Results & runs\nModel\tScore")
                .put("captionRuns", new JSONArray().put(new JSONObject().put("text", "Results & ")).put(new JSONObject().put("text", "runs").put("url", "https://example.org/runs")))));
        String shown = ReaderDocument.html(doc, false, name -> null);
        assertTrue(shown, shown.contains("<div class='table'><table><caption>Results &amp; <a href=\"https://example.org/runs\">runs</a></caption><tr><th>Model</th><th>Score</th></tr>"
            + "<tr><td rowspan=\"2\">Small</td><td><a href=\"https://example.org/small\">71%</a></td></tr><tr><td>69%</td></tr>"
            + "<tr><td colspan=\"2\">No &lt;large&gt; run</td></tr></table></div>"));
    }

    @Test public void aRowSpanCoversEveryRowItSpans() throws Exception {
        JSONObject doc = new JSONObject().put("title", "Season").put("blocks", new JSONArray().put(new JSONObject().put("kind", "table").put("text", "Team")
            .put("rows", new JSONArray().put(new JSONArray().put(new JSONObject().put("text", "Team").put("rowspan", 52)).put(new JSONObject().put("text", "W1"))))));
        assertTrue(ReaderDocument.html(doc, false, name -> null).contains("<td rowspan=\"52\">Team</td>"));
    }

    @Test public void anEpubChapterIsWellFormedXhtmlWithItsImagesButNotItsClips() throws Exception {
        JSONObject doc = new JSONObject().put("title", "@alice · 2 posts").put("source", "https://x.com/alice/status/1").put("savedAt", "Dec 11, 2026")
            .put("blocks", new JSONArray()
                .put(text("Fish & chips\u0001 <b>"))
                .put(new JSONObject().put("kind", "image").put("text", "A chart").put("file", "0.jpg"))
                .put(new JSONObject().put("kind", "divider"))
                .put(new JSONObject().put("kind", "image").put("text", "GIF").put("file", "1.png").put("clip", "1.mp4"))
                .put(new JSONObject().put("kind", "listItem").put("depth", 1).put("marker", "1.").put("text", "Step")));
        String chapter = ReaderDocument.xhtml(doc, name -> new ReaderDocument.Picture("images/1/" + name, 640, 480, 1));
        javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        org.w3c.dom.Document parsed = factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new java.io.StringReader(chapter)));
        String xhtml = "http://www.w3.org/1999/xhtml";
        assertEquals(xhtml, parsed.getDocumentElement().getNamespaceURI());
        org.w3c.dom.NodeList images = parsed.getElementsByTagNameNS(xhtml, "img");
        assertEquals(2, images.getLength());
        assertEquals("images/1/0.jpg", ((org.w3c.dom.Element) images.item(0)).getAttribute("src"));
        assertEquals("images/1/1.png", ((org.w3c.dom.Element) images.item(1)).getAttribute("src"));
        assertEquals(0, parsed.getElementsByTagNameNS(xhtml, "video").getLength());
        assertTrue(parsed.getDocumentElement().getTextContent().contains("Fish & chips <b>"));
    }

    @Test public void imagesStillDownloadingHoldTheirSpaceInsteadOfShowingAsUnavailable() throws Exception {
        JSONObject downloading = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("text", "A chart").put("width", 1200).put("height", 559))
            .put(new JSONObject().put("kind", "image").put("text", "Unsized")));
        String shown = ReaderDocument.html(downloading, false, true, name -> null);
        assertTrue("Sized image space and caption not reserved", shown.contains("<figure><div class='pending' style='width:1200px;aspect-ratio:1200/559'>Saving image…</div><figcaption>A chart</figcaption></figure>"));
        assertTrue("Unsized image not marked as saving", shown.contains("<p class='note'>Saving image…</p>"));
        assertFalse("Downloading image shown as unavailable", shown.contains("unavailable offline"));
    }

    @Test public void exportsCarryTheSaveDateAndSource() throws Exception {
        String exported = ReaderDocument.html(thread(), name -> null);
        assertTrue(exported.contains("Saved Oct 21, 2026 8:40 PM") && exported.contains("https://x.com/alice/status/1"));
    }

    @Test public void libraryRowsShowTheFirstPostOrArticleTitleWithAuthorAndPostCount() throws Exception {
        JSONObject threadRow = ReaderDocument.summary(thread());
        assertEquals("I rebuilt our build pipeline three times this year.", threadRow.getString("title"));
        assertEquals("@alice · 2 posts", threadRow.getString("detail"));
        JSONObject articleRow = ReaderDocument.summary(new JSONObject().put("title", "Why e-ink finally works").put("source", "https://x.com/bob/status/9"));
        assertEquals("Why e-ink finally works", articleRow.getString("title"));
        assertEquals("@bob", articleRow.getString("detail"));
        JSONObject blogRow = ReaderDocument.summary(new JSONObject().put("title", "Productive friction").put("source", "https://writer.substack.com/p/productive-friction"));
        assertEquals("writer", blogRow.getString("detail"));
        JSONObject siteRow = ReaderDocument.summary(new JSONObject().put("title", "Notes").put("source", "https://www.example.org/notes"));
        assertEquals("example.org", siteRow.getString("detail"));
        JSONObject localRow = ReaderDocument.summary(new JSONObject().put("title", "Scanned letter").put("source", ""));
        assertEquals("", localRow.getString("detail"));
    }

    private static JSONArray words(int count, String word) throws Exception {
        return new JSONArray().put(text(String.join(" ", Collections.nCopies(count, word))));
    }

    @Test public void libraryRowsShowTheReadTimeAPublisherStatesOverAnEstimate() throws Exception {
        JSONObject post = new JSONObject().put("title", "Productive friction").put("source", "https://writer.substack.com/p/productive-friction")
            .put("blocks", words(1000, "word"));
        assertEquals("writer · 3 min", ReaderDocument.summary(new JSONObject(post.toString()).put("readMinutes", 3)).getString("detail"));
    }

    @Test public void libraryRowsEstimateAnUnstatedReadTimeAtTwoHundredWordsAMinute() throws Exception {
        JSONObject post = new JSONObject().put("title", "Essay").put("source", "https://example.org/essay");
        assertEquals("example.org · 5 min", ReaderDocument.summary(new JSONObject(post.toString()).put("blocks", words(1000, "word"))).getString("detail"));
        assertEquals("example.org · 1 min", ReaderDocument.summary(new JSONObject(post.toString()).put("blocks", words(20, "word"))).getString("detail"));
        JSONArray bulleted = words(400, "word").put(text(String.join(" ", Collections.nCopies(400, "•"))));
        assertEquals("example.org · 2 min", ReaderDocument.summary(new JSONObject(post.toString()).put("blocks", bulleted)).getString("detail"));
        assertEquals("example.org", ReaderDocument.summary(post).getString("detail"));
    }

    @Test public void threadRowsShowAReadTimeOnlyPastAMinute() throws Exception {
        assertEquals("@alice · 2 posts", ReaderDocument.summary(thread()).getString("detail"));
        JSONObject longThread = thread().put("blocks", thread().getJSONArray("blocks").put(text(String.join(" ", Collections.nCopies(600, "word")))));
        assertEquals("@alice · 2 posts · 3 min", ReaderDocument.summary(longThread).getString("detail"));
    }

    @Test public void searchMatchesWhoARowIsByWithoutItsReadTime() throws Exception {
        JSONObject post = new JSONObject().put("title", "Essay").put("source", "https://writer.substack.com/p/essay").put("readMinutes", 16);
        assertEquals("writer", ReaderDocument.searchableDetail(ReaderDocument.summary(post)));
        assertEquals("@alice · 2 posts", ReaderDocument.searchableDetail(ReaderDocument.summary(thread().put("readMinutes", 3))));
        JSONObject older = new JSONObject().put("title", "Essay").put("detail", "writer.substack.com · Article · 16 min read")
            .put("source", "https://writer.substack.com/p/essay").put("version", 1);
        assertEquals("writer", ReaderDocument.searchableDetail(older));
        JSONObject olderThread = new JSONObject().put("title", "First post").put("detail", "@alice · 2 posts · 3 min read").put("source", "https://x.com/alice/status/1");
        assertEquals("@alice · 2 posts", ReaderDocument.searchableDetail(olderThread));
        assertEquals("@bob", ReaderDocument.searchableDetail(new JSONObject().put("title", "Essay").put("detail", "@bob · Article")));
        assertEquals("", ReaderDocument.searchableDetail(new JSONObject().put("title", "Essay").put("detail", "Article")));
        JSONObject admin = new JSONObject().put("title", "Notes").put("source", "https://admin.example.org/notes");
        assertEquals("admin.example.org", ReaderDocument.searchableDetail(ReaderDocument.summary(admin)));
    }

    @Test public void aTableCountsTowardTheReadTimeOnce() throws Exception {
        String half = String.join(" ", Collections.nCopies(200, "cell"));
        JSONObject table = new JSONObject().put("kind", "table").put("text", half + "\t" + half)
            .put("rows", new JSONArray().put(new JSONArray().put(new JSONObject().put("text", half)).put(new JSONObject().put("text", half))));
        JSONObject post = new JSONObject().put("title", "Tables").put("source", "https://example.org/tables").put("blocks", new JSONArray().put(table));
        assertEquals("example.org · 2 min", ReaderDocument.summary(post).getString("detail"));
    }

    @Test public void libraryRowsKeepTheSourceLink() throws Exception {
        assertEquals("https://x.com/alice/status/1", ReaderDocument.summary(thread()).getString("source"));
        assertEquals("https://x.com/i/article/1234", ReaderDocument.summary(article()).getString("source"));
    }

    @Test public void captureSizeCountsThreadPostsAndImages() throws Exception {
        assertEquals(2, ReaderDocument.postCount(thread()));
        assertEquals(0, ReaderDocument.postCount(article()));
        assertEquals(0, ReaderDocument.imageCount(thread()));
        JSONObject pictured = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image"))
            .put(text("Between the pictures."))
            .put(new JSONObject().put("kind", "image")));
        assertEquals(2, ReaderDocument.imageCount(pictured));
    }

    @Test public void anArticleTitledLikeAHugeThreadCountsAsNoPosts() throws Exception {
        assertEquals(0, ReaderDocument.postCount(new JSONObject().put("title", "@alice · 2147483648 posts")));
    }

    @Test public void genericArticleTitleIsReplacedByTheLineAfterTheAuthorsHandle() throws Exception {
        JSONObject conversation = new JSONObject().put("title", "Conversation").put("source", "https://x.com/bob/status/9")
            .put("blocks", new JSONArray().put(text("@bob")).put(text("Why e-ink finally works for reading")));
        assertEquals("Why e-ink finally works for reading", ReaderDocument.savedTitle(conversation));
        assertEquals("A calmer offline reading experience", ReaderDocument.savedTitle(article()));
    }

    @Test public void darkReadingColorsApplyOnScreenWhilePrintStaysLight() throws Exception {
        String light = ReaderDocument.html(article(), false, name -> null);
        String night = ReaderDocument.html(article(), true, name -> null);
        assertFalse(light.contains("@media screen{body{color:#eee"));
        assertTrue(night.contains("@media screen{body{color:#eee;background:#000}"));
        assertTrue("Dark mode removed print styles", night.contains("@media print{"));
    }

    @Test public void aThreadLinksToEachPageOffXOnceInOrder() throws Exception {
        JSONObject runs = new JSONObject().put("kind", "text").put("text", "x").put("runs", new JSONArray()
            .put(new JSONObject().put("text", "Read "))
            .put(new JSONObject().put("text", "example.com/a…").put("url", "https://t.co/one"))
            .put(new JSONObject().put("text", "@bob").put("url", "https://x.com/bob"))
            .put(new JSONObject().put("text", "this").put("url", "https://example.org/b")));
        JSONObject card = new JSONObject().put("kind", "text").put("text", "example.com · A").put("runs", new JSONArray()
            .put(new JSONObject().put("text", "example.com · A").put("url", "https://t.co/one")));
        JSONObject quote = new JSONObject().put("kind", "text").put("text", "[Quoted post — see original]").put("url", "https://x.com/carol/status/9");
        JSONObject image = new JSONObject().put("kind", "image").put("url", "https://pbs.twimg.com/media/p.jpg").put("link", "https://x.com/alice/status/1");
        JSONObject thread = new JSONObject().put("title", "@alice · 2 posts").put("source", "https://x.com/alice/status/1").put("blocks", new JSONArray()
            .put(runs).put(card).put(quote).put(image).put(link("Today", "https://x.com/alice/status/1"))
            .put(new JSONObject().put("kind", "divider"))
            .put(new JSONObject().put("kind", "text").put("text", "y").put("runs", new JSONArray()
                .put(new JSONObject().put("text", "unsafe").put("url", "javascript:alert(1)"))
                .put(new JSONObject().put("text", "next").put("url", "https://t.co/two")))));
        java.util.Map<String, String> pages = new java.util.LinkedHashMap<>();
        pages.put("https://t.co/one", "example.com · A");
        pages.put("https://example.org/b", "this");
        pages.put("https://t.co/two", "next");
        assertEquals(pages, ReaderDocument.linkedPages(thread));
        assertEquals(new java.util.ArrayList<>(pages.keySet()), new java.util.ArrayList<>(ReaderDocument.linkedPages(thread).keySet()));
        thread.put("source", "https://x.com/i/web/status/1");
        assertEquals("A thread opened from X's web link lost its links", pages, ReaderDocument.linkedPages(thread));
    }

    @Test public void anArticleLinksToNoPages() throws Exception {
        JSONObject runs = new JSONObject().put("kind", "text").put("text", "x").put("runs", new JSONArray()
            .put(new JSONObject().put("text", "a source").put("url", "https://example.org/source")));
        JSONObject blogPost = new JSONObject().put("title", "Brute force").put("source", "https://example.org/post").put("blocks", new JSONArray().put(runs));
        assertTrue(ReaderDocument.linkedPages(blogPost).isEmpty());
        blogPost.put("title", "@alice · 2 posts");
        assertTrue("A blog post titled like a thread led to pages", ReaderDocument.linkedPages(blogPost).isEmpty());
    }

    /** A one-post thread that links to a Substack post through a t.co link. */
    private static JSONObject linkingPost() throws Exception {
        return new JSONObject().put("title", "@alice · 1 post").put("source", "https://x.com/alice/status/1").put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "text").put("text", "Read this").put("runs", new JSONArray()
                .put(new JSONObject().put("text", "writer.substack.com/p/friction").put("url", "https://t.co/abc")))));
    }

    private static JSONObject linkedArticle() throws Exception {
        return new JSONObject().put("title", "Productive friction").put("source", "https://writer.substack.com/p/friction")
            .put("linkedFrom", "https://t.co/abc");
    }

    @Test public void aPostGivesWayToTheArticleSavedForItAndItsLinkFindsTheArticle() throws Exception {
        JSONObject article = linkedArticle();
        assertTrue(ReaderDocument.addFromPost(article, "https://x.com/alice/status/1"));
        assertFalse("The same post was added twice", ReaderDocument.addFromPost(article, "https://twitter.com/alice/status/1?s=20"));
        JSONObject row = ReaderDocument.summary(article);
        assertTrue(ReaderDocument.replacedByArticles(linkingPost(), Collections.singletonList(row)));
        assertEquals(new HashSet<>(Arrays.asList("writer.substack.com/p/friction", "status:1")), ReaderDocument.keys(row, false));
        assertEquals(new HashSet<>(Arrays.asList("writer.substack.com/p/friction", "status:1", "t.co/abc")), ReaderDocument.keys(row, true));
    }

    @Test public void aThreadThatTakesOverAMinuteToReadStaysBesideTheArticlesItLinksTo() throws Exception {
        JSONObject article = linkedArticle();
        ReaderDocument.addFromPost(article, "https://x.com/alice/status/1");
        JSONObject row = ReaderDocument.summary(article);
        JSONObject brief = linkingPost().put("title", "@alice · 2 posts");
        brief.getJSONArray("blocks").put(text(String.join(" ", Collections.nCopies(250, "word"))));
        JSONObject lengthy = linkingPost().put("title", "@alice · 40 posts");
        lengthy.getJSONArray("blocks").put(text(String.join(" ", Collections.nCopies(400, "word"))));
        assertEquals("@alice · 2 posts", ReaderDocument.summary(brief).getString("detail"));
        assertEquals("@alice · 40 posts · 2 min", ReaderDocument.summary(lengthy).getString("detail"));
        assertTrue(ReaderDocument.replacedByArticles(brief, Collections.singletonList(row)));
        assertFalse(ReaderDocument.replacedByArticles(lengthy, Collections.singletonList(row)));
    }

    @Test public void aPostStaysUnlessAnItemStandsInForIt() throws Exception {
        JSONObject unrelated = ReaderDocument.summary(new JSONObject().put("title", "Other").put("source", "https://example.org/other"));
        JSONObject sameThread = ReaderDocument.summary(linkingPost());
        // Reached through the post's link, like a PDF it links to, but never recorded as standing in for it.
        JSONObject linkedOnly = ReaderDocument.summary(linkedArticle());
        assertFalse(ReaderDocument.replacedByArticles(linkingPost(), Arrays.asList(unrelated, sameThread, linkedOnly)));
    }

    @Test public void onlyArticlesStandInForThePostsThatLinkToThem() {
        assertTrue(ReaderDocument.article("https://writer.substack.com/p/friction"));
        assertTrue(ReaderDocument.article("https://copyconstruct.medium.com/monitoring-and-observability-8417d1952e1c"));
        assertFalse(ReaderDocument.article("https://example.org/paper.PDF"));
        assertFalse(ReaderDocument.article("https://arxiv.org/pdf/2401.00001"));
        assertFalse(ReaderDocument.article("https://www.youtube.com/watch?v=abc"));
        assertFalse(ReaderDocument.article("https://github.com/owner/repo"));
        assertFalse(ReaderDocument.article("https://old.reddit.com/r/android/comments/1/x/"));
        assertFalse(ReaderDocument.article("https://news.ycombinator.com/item?id=1"));
    }

    @Test public void onlyXHostsAreTreatedAsX() {
        assertTrue(ReaderDocument.xHost("x.com"));
        assertTrue(ReaderDocument.xHost("mobile.twitter.com"));
        assertFalse(ReaderDocument.xHost("example.com"));
        assertFalse(ReaderDocument.xHost("notx.com"));
        assertFalse(ReaderDocument.xHost(null));
    }

    @Test public void differentLinksToTheSamePostOrArticleShareAKey() {
        assertEquals("status:123", ReaderDocument.postKey("https://x.com/alice/status/123?s=20"));
        assertEquals("status:123", ReaderDocument.postKey("https://twitter.com/alice/status/123/photo/1"));
        assertEquals("status:123", ReaderDocument.postKey("https://x.com/i/web/status/123"));
        assertEquals("article:55", ReaderDocument.postKey("https://x.com/i/article/55"));
        assertEquals("status:124", ReaderDocument.postKey("https://x.com/alice/status/124"));
        assertEquals(ReaderDocument.postKey("https://example.org/a?q=1"), ReaderDocument.postKey("https://Example.org/a/?q=1"));
        assertEquals(ReaderDocument.postKey("https://example.org/?p=1"), ReaderDocument.postKey("https://example.org/?utm_source=feed&p=1&fbclid=x"));
        assertEquals(ReaderDocument.postKey("https://example.org/a"), ReaderDocument.postKey("https://example.org/a#fn-1"));
        assertNull(ReaderDocument.postKey("javascript:alert(1)"));
    }

    @Test public void differentBlogPostsOnOneSiteKeepSeparateKeys() {
        assertNotNull(ReaderDocument.postKey("https://example.org/?p=123"));
        assertNotEquals(ReaderDocument.postKey("https://example.org/?p=123"), ReaderDocument.postKey("https://example.org/?p=456"));
        assertNotEquals(ReaderDocument.postKey("https://example.org/?r=one"), ReaderDocument.postKey("https://example.org/?r=two"));
        assertNotEquals(ReaderDocument.postKey("https://example.org/?id=1&id=2"), ReaderDocument.postKey("https://example.org/?id=2&id=1"));
        assertNotEquals(ReaderDocument.postKey("https://example.org/a%3Fp=1"), ReaderDocument.postKey("https://example.org/a?p=1"));
        assertNotEquals(ReaderDocument.postKey("https://example.org:8443/a"), ReaderDocument.postKey("https://example.org/a"));
        assertNotEquals(ReaderDocument.postKey("https://www.example.org/a"), ReaderDocument.postKey("https://example.org/a"));
        assertNotEquals(ReaderDocument.postKey("https://example.org/#/one"), ReaderDocument.postKey("https://example.org/#/two"));
        assertNotEquals(ReaderDocument.postKey("https://example.org/#!/one"), ReaderDocument.postKey("https://example.org/#!/two"));
    }

    @Test public void substackShareLinksLoadWithoutItsWelcomePage() {
        assertEquals("https://w.substack.com/p/a?r=2x&utm_medium=web",
            ReaderDocument.loadable("https://w.substack.com/p/a?r=2x&showWelcomeOnShare=false&utm_medium=web"));
        assertEquals("https://w.substack.com/p/a?r=2x", ReaderDocument.loadable("https://w.substack.com/p/a?r=2x&showWelcomeOnShare=true"));
        assertEquals("https://w.substack.com/p/a", ReaderDocument.loadable("https://w.substack.com/p/a?showWelcomeOnShare=false"));
        assertEquals("https://example.org/a?p=1", ReaderDocument.loadable("https://example.org/a?p=1"));
        assertEquals("https://example.org/research/r&", ReaderDocument.loadable("https://example.org/research/r&"));
        assertEquals("https://example.org/go?next=/post?showWelcomeOnShare=false&id=7",
            ReaderDocument.loadable("https://example.org/go?next=/post?showWelcomeOnShare=false&id=7"));
        assertEquals("https://w.substack.com/p/a?r=2x#comments", ReaderDocument.loadable("https://w.substack.com/p/a?r=2x&showWelcomeOnShare=false#comments"));
    }

    @Test public void sharedTextOpensItsXLinkEvenAfterAnotherLink() {
        assertEquals("https://x.com/alice/status/1", ReaderDocument.sharedLink("Read https://example.org/a, then https://x.com/alice/status/1."));
        assertEquals("https://t.co/AbC123", ReaderDocument.sharedLink("via https://t.co/AbC123)"));
        assertEquals("https://x.com/alice/status/9", ReaderDocument.sharedLink("Worth it https://t.co/AbC123\n\nhttps://x.com/alice/status/9"));
        assertEquals("https://example.org/a", ReaderDocument.sharedLink("only https://example.org/a"));
        assertEquals("https://t.co/Post123", ReaderDocument.sharedLink("Read https://example.org/story then https://t.co/Post123"));
        assertNull(ReaderDocument.sharedLink("no link here"));
    }

    @Test public void aSharedLinkKeepsTheBracketsThatBelongToIt() {
        assertEquals("https://en.wikipedia.org/wiki/Python_(programming_language)",
            ReaderDocument.sharedLink("https://en.wikipedia.org/wiki/Python_(programming_language)"));
        assertEquals("https://en.wikipedia.org/wiki/Python_(programming_language)",
            ReaderDocument.sharedLink("(see https://en.wikipedia.org/wiki/Python_(programming_language))."));
        assertEquals("https://example.org/a[1]", ReaderDocument.sharedLink("Read https://example.org/a[1], then stop"));
        assertEquals("https://example.org/a", ReaderDocument.sharedLink("[from https://example.org/a]"));
    }

    @Test public void aSharedLinkLeavesOutTheMarkupAroundIt() {
        for (String text : new String[] {"[https://example.org/a](https://example.org/a)", "[1](https://example.org/a)[2](https://example.org/b)",
                "`https://example.org/a`", "{https://example.org/a}"})
            assertEquals(text, "https://example.org/a", ReaderDocument.sharedLink(text));
    }

    @Test public void aLinkWithCharactersBrowsersLeaveUnescapedOpens() {
        for (String link : new String[] {"https://example.org/?tags=a|b", "https://example.org/a[1]", "https://example.org/100%", "https://example.org/?q={a}^"}) {
            assertTrue(link, ReaderDocument.capturable(link));
            assertEquals(link, ReaderDocument.sharedLink("Read " + link));
        }
        assertTrue(ReaderDocument.capturable("https://example.org/?q=`a`"));
        assertTrue(ReaderDocument.capturedFrom("https://example.org/a%7Cb?q=c|d", "https://example.org/a|b?q=c|d"));
        assertFalse(ReaderDocument.capturedFrom("https://example.org/?q=a|b", "https://example.org/?q=a|c"));
        assertFalse(ReaderDocument.webUrl("https://example.org\\@example.com/a|b"));
        assertFalse(ReaderDocument.webUrl("https://reader@example.org/a|b"));
        assertFalse(ReaderDocument.webUrl("https://example|org/a"));
    }

    @Test public void aNewCopyKeepsTheLinksThatLedToTheOldOne() throws Exception {
        JSONObject copy = new JSONObject().put("title", "New");
        ReaderDocument.keepLinks(new JSONObject("{\"title\":\"Old\",\"linkedFrom\":\"https://t.co/AbC123\",\"fromPosts\":[\"status:1\"]}"), copy);
        assertEquals("https://t.co/AbC123", copy.getString("linkedFrom"));
        assertEquals("status:1", copy.getJSONArray("fromPosts").getString(0));
        assertEquals("New", copy.getString("title"));
    }

    @Test public void onlySecureLinksOpenForCapture() {
        assertTrue(ReaderDocument.capturable("https://x.com/alice/status/1"));
        assertTrue(ReaderDocument.capturable("https://writer.substack.com/p/a-post"));
        assertFalse(ReaderDocument.capturable("http://x.com/alice/status/1"));
        assertFalse(ReaderDocument.capturable("http://example.org/a-post"));
    }

    @Test public void capturesAreAcceptedOnlyFromThePageTheyName() {
        assertTrue(ReaderDocument.capturedFrom("https://x.com/alice/status/1?s=20", "https://x.com/alice/status/1"));
        assertTrue(ReaderDocument.capturedFrom("https://mobile.twitter.com/alice/status/1", "https://x.com/alice/status/1"));
        assertFalse("A page off X claimed a post", ReaderDocument.capturedFrom("https://evil.example/alice/status/1", "https://x.com/alice/status/1"));
        assertFalse(ReaderDocument.capturedFrom("https://x.com/alice/status/1", "https://x.com/alice/status/2"));
        assertFalse(ReaderDocument.capturedFrom("http://x.com/alice/status/1", "https://x.com/alice/status/1"));
        assertFalse(ReaderDocument.capturedFrom(null, "https://x.com/alice/status/1"));
        assertTrue(ReaderDocument.capturedFrom("https://example.org/a-post", "https://example.org/a-post/"));
        assertFalse(ReaderDocument.capturedFrom("https://example.org/a-post", "https://example.org/other-post"));
        assertFalse(ReaderDocument.capturedFrom("https://example.org/?p=1", "https://example.org/?p=2"));
        assertFalse(ReaderDocument.capturedFrom("https://example.org/a-post", "http://example.org/a-post"));
    }

    @Test public void redditThreadsDropTemporaryParametersWithoutAcceptingAnotherThread() {
        String link = "https://www.reddit.com/r/reading/comments/abc12/page_turns/";
        assertTrue(ReaderDocument.capturedFrom(link + "?js_challenge=1&sort=new", link));
        assertFalse(ReaderDocument.capturedFrom(link, link + "other_comment/"));
        assertFalse(ReaderDocument.capturedFrom(link, link.replace("abc12", "abc13")));
        assertFalse(ReaderDocument.capturedFrom("https://www.reddit.com/search?q=one", "https://www.reddit.com/search?q=two"));
    }

    @Test public void youtubeLinksMatchOnlyAnotherViewOfTheSameVideo() {
        String video = "https://www.youtube.com/watch?v=abc123_X-yZ";
        assertEquals(ReaderDocument.postKey(video), ReaderDocument.postKey("https://youtu.be/abc123_X-yZ?t=42"));
        assertTrue(ReaderDocument.capturedFrom("https://m.youtube.com/watch?list=videos&v=abc123_X-yZ", video));
        assertFalse(ReaderDocument.capturedFrom(video, "https://www.youtube.com/watch?v=anotherCode"));
        assertFalse(ReaderDocument.capturedFrom("https://fake.youtube.com/watch?v=abc123_X-yZ", video));
    }

    @Test public void storedImagesRenderByNameAndUnsafeNamesFallBackToPlaceholders() throws Exception {
        JSONObject pictured = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "0.jpg").put("text", "A chart"))
            .put(new JSONObject().put("kind", "image").put("file", "../library/other.json").put("text", "Escape"))
            .put(new JSONObject().put("kind", "image").put("file", "https://example.org/t.png").put("text", "Remote")));
        String shown = ReaderDocument.html(pictured, false, name -> new ReaderDocument.Picture("images/" + name, 1200, 559, 1));
        assertTrue("Stored image not shown", shown.contains("src=\"images/0.jpg\"") && shown.contains("<figcaption>A chart</figcaption>"));
        assertTrue("Image doesn't open full size", shown.contains("<a href=\"images/0.jpg\">"));
        assertTrue("Image space not reserved", shown.contains("width=\"1200\"") && shown.contains("height=\"559\""));
        assertTrue("Unsafe image name was used", !shown.contains("../library") && !shown.contains("src=\"images/https")
            && shown.contains("<p class='note'>Image unavailable offline: Escape</p>") && shown.contains("<p class='note'>Image unavailable offline: Remote</p>"));
    }

    @Test public void savedGifsPlayOnTapAndVideoFramesLinkToTheOriginal() throws Exception {
        JSONObject media = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "0.jpg").put("clip", "0.mp4").put("text", "GIF"))
            .put(new JSONObject().put("kind", "image").put("file", "1.jpg").put("text", "Video not saved offline — see original").put("link", "https://x.com/alice/status/1"))
            .put(new JSONObject().put("kind", "image").put("text", "Video not saved offline — see original").put("link", "https://x.com/alice/status/1"))
            .put(new JSONObject().put("kind", "image").put("file", "3.jpg").put("clip", "../library/a.json").put("text", "GIF")));
        String shown = ReaderDocument.html(media, false, name -> new ReaderDocument.Picture("images/" + name, 0, 0, 1));
        assertTrue("GIF clip not shown", shown.contains("<figure><video src=\"images/0.mp4\" poster=\"images/0.jpg\" controls loop muted playsinline preload=\"metadata\" aria-label=\"GIF\"></video></figure>"));
        assertFalse("GIF opens the image viewer instead of playing", shown.contains("<a href=\"images/0."));
        assertTrue("Video frame not linked", shown.contains("<img src=\"images/1.jpg\" alt=\"Video not saved offline — see original\"></a><figcaption><a href=\"https://x.com/alice/status/1\">Video not saved offline — see original</a></figcaption></figure>"));
        assertTrue("Missing frame note not linked", shown.contains("<p class='note'>Image unavailable offline: <a href=\"https://x.com/alice/status/1\">Video not saved offline — see original</a></p>"));
        assertTrue("Unsafe clip name was used", !shown.contains("../library") && shown.contains("<img src=\"images/3.jpg\" alt=\"GIF\">"));
        assertTrue("Saved clips are blocked", shown.contains("media-src data: 'self'"));
    }

    // A 1x1 GIF89a with a two-color table, a looping extension, and the given number of frames.
    private static byte[] gif(int frames) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.writeBytes("GIF89a".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        out.writeBytes(new byte[]{1, 0, 1, 0, (byte) 0x80, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff, (byte) 0xff});
        out.writeBytes(new byte[]{0x21, (byte) 0xff, 11});
        out.writeBytes("NETSCAPE2.0".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        out.writeBytes(new byte[]{3, 1, 0, 0, 0});
        for (int i = 0; i < frames; i++) {
            out.writeBytes(new byte[]{0x21, (byte) 0xf9, 4, 0, 10, 0, 0, 0});
            out.writeBytes(new byte[]{0x2c, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 1, 0});
        }
        out.write(0x3b);
        return out.toByteArray();
    }

    // A WebP header with an extended chunk whose flags are given; animated WebPs set bit 1.
    private static byte[] webp(int flags) {
        byte[] head = "RIFF\0\0\0\0WEBPVP8X\12\0\0\0".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] bytes = java.util.Arrays.copyOf(head, 30);
        bytes[20] = (byte) flags;
        return bytes;
    }

    @Test public void onlyImagesWithSeveralFramesCountAsAnimated() throws Exception {
        assertTrue("Missed an animated GIF", ReaderDocument.animated(new java.io.ByteArrayInputStream(gif(2))));
        assertFalse("Treated a single-frame GIF as animated", ReaderDocument.animated(new java.io.ByteArrayInputStream(gif(1))));
        byte[] one = gif(1), cut = java.util.Arrays.copyOf(one, one.length + 13);
        // The download stopped inside a second frame: its descriptor and part of its image data, with no end.
        System.arraycopy(new byte[]{0x2c, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 1}, 0, cut, one.length - 1, 14);
        assertFalse("Treated a GIF cut off in its second frame as animated", ReaderDocument.animated(new java.io.ByteArrayInputStream(cut)));
        assertTrue("Missed an animated WebP", ReaderDocument.animated(new java.io.ByteArrayInputStream(webp(0x02))));
        assertFalse("Treated a still WebP with transparency as animated", ReaderDocument.animated(new java.io.ByteArrayInputStream(webp(0x10))));
        assertFalse("Treated a PNG as animated", ReaderDocument.animated(new java.io.ByteArrayInputStream(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0, 0, 0})));
    }

    @Test public void animatedImagesShowTheirFirstFrameAndPlayWhenTapped() throws Exception {
        JSONObject pictured = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "0.gif").put("text", "Image"))
            .put(new JSONObject().put("kind", "image").put("file", "1.webp").put("text", "A cat")));
        String shown = ReaderDocument.html(pictured, false, name -> new ReaderDocument.Picture("images/" + name, 0, 0, 1, "data:image/png;base64,AA=="));
        assertTrue("Animated image not replaced by its first frame", shown.contains("<a href=\"images/0.gif\"><img src=\"data:image/png;base64,AA==\" alt=\"Image\"></a>"));
        assertTrue("No hint that a tap plays it", shown.contains("<figcaption>GIF, tap to play</figcaption>") && shown.contains("<figcaption>A cat · GIF, tap to play</figcaption>"));
        assertFalse("The moving image still shows in the page", shown.contains("src=\"images/"));
    }

    @Test public void offWhitePaperBrightensOnlyWhereThePictureAsksAndExportsDoNotLinkImages() throws Exception {
        JSONObject pictured = new JSONObject().put("blocks", new JSONArray()
            .put(new JSONObject().put("kind", "image").put("file", "0.jpg"))
            .put(new JSONObject().put("kind", "image").put("file", "1.png")));
        String shown = ReaderDocument.html(pictured, false, name -> new ReaderDocument.Picture("images/" + name, 0, 0, name.equals("0.jpg") ? 255f / 240 : 1));
        assertTrue("Off-white image not brightened", shown.contains("--lift:1.063"));
        assertEquals("A white image was brightened", 1, shown.split("--lift:").length - 1);
        assertFalse("Image of unknown size claimed one", shown.contains(" width=\""));
        String exported = ReaderDocument.html(pictured, name -> new ReaderDocument.Picture("data:image/png;base64,AA==", 10, 5, 1));
        assertTrue(exported.contains("src=\"data:image/png;base64,AA==\"") && exported.contains("width=\"10\""));
        assertFalse("Exported image links to itself", exported.contains("<a href=\"data:"));
    }

    @Test public void imageCookiesStayOnThePagesHost() {
        assertTrue(ReaderDocument.sameHost("https://example.org/post", "https://EXAMPLE.org/i.png"));
        assertFalse(ReaderDocument.sameHost("https://attacker.example/post", "https://example.org/i.png"));
        assertFalse(ReaderDocument.sameHost("https://example.org/post", "not a url"));
    }

    @Test public void onlyImageTypesTheReaderCanShowAreKept() {
        assertEquals("jpg", ReaderDocument.imageExtension("image/jpg"));
        assertEquals("jpg", ReaderDocument.imageExtension("image/jpeg; charset=binary"));
        assertEquals("webp", ReaderDocument.imageExtension("IMAGE/WEBP"));
        assertEquals("avif", ReaderDocument.imageExtension("image/avif"));
        assertEquals("svg", ReaderDocument.imageExtension("image/svg+xml; charset=utf-8"));
        assertNull(ReaderDocument.imageExtension("image/tiff"));
        assertNull(ReaderDocument.imageExtension("text/html"));
        assertNull(ReaderDocument.imageExtension(null));
    }

    @Test public void searchFindsTextBelowTheTitleAndQuotesTheSentenceAroundIt() throws Exception {
        JSONObject doc = new JSONObject().put("title", "@bob · 2 posts").put("source", "https://x.com/bob/status/9").put("blocks", new JSONArray()
            .put(text("@bob")).put(text("The first post talks about cats."))
            .put(new JSONObject().put("kind", "image").put("text", "A picture of a dog"))
            .put(link("2026-12-11T09:30:00.000Z", "https://x.com/bob/status/9"))
            .put(new JSONObject().put("kind", "divider"))
            .put(text("Second post:   Diffusion models learn to remove noise step by step.")));
        assertEquals("Second post: Diffusion models learn to remove noise step by step.", ReaderDocument.findText(doc, "REMOVE noise"));
        assertNull(ReaderDocument.findText(doc, "dog"));
        assertNull(ReaderDocument.findText(doc, "giraffe"));
        assertNull("Matched a post date the reader shows formatted", ReaderDocument.findText(doc, "2026-12-11"));
    }

    @Test public void searchFindsAMatchAfterALetterThatGrowsWhenLowercased() throws Exception {
        JSONObject doc = new JSONObject().put("title", "Travel").put("blocks", new JSONArray().put(text("Old İstanbul cats")));
        assertEquals("Old İstanbul cats", ReaderDocument.findText(doc, "CATS"));
    }

    @Test public void aSearchIgnoresTheCaseOfEveryAlphabet() {
        List<String> texts = Arrays.asList("Un CAF\u00C9 noir", "Heat to 300 \u212Aelvin", "The Congre\u017Fs of 1789", "\u041A\u043E\u0442 sleeps", "A Bananana Boat");
        assertEquals("Un CAF\u00C9 noir", ReaderDocument.findText(texts, "caf\u00E9"));
        assertEquals("Un CAF\u00C9 noir", ReaderDocument.findText(texts, "NOIR"));
        assertEquals("Heat to 300 \u212Aelvin", ReaderDocument.findText(texts, "300 kelvin"));
        assertEquals("The Congre\u017Fs of 1789", ReaderDocument.findText(texts, "CONGRESS"));
        assertEquals("\u041A\u043E\u0442 sleeps", ReaderDocument.findText(texts, "\u043A\u043E\u0442"));
        assertEquals("A Bananana Boat", ReaderDocument.findText(texts, "anana boat"));
        assertNull(ReaderDocument.findText(texts, "cafe"));
    }

    @Test public void aMatchInALongParagraphShowsOnlyTheWordsAroundIt() throws Exception {
        String before = "Words that come well before the match keep going for a while so the paragraph gets long enough to be cut, ";
        String after = " and then the paragraph carries on with more words after it until it is far too long to show whole in one row.";
        JSONObject doc = new JSONObject().put("title", "A long one").put("blocks", new JSONArray().put(text(before + "the needle sits here" + after)));
        String snippet = ReaderDocument.findText(doc, "needle");
        assertTrue(snippet, snippet.startsWith("…") && snippet.endsWith("…"));
        assertTrue(snippet, snippet.contains("the needle sits here"));
        assertTrue(snippet, snippet.length() < 140);
    }

    @Test public void aShortAppendixStaysVisibleInUnreadUntilOpened() {
        assertEquals("Updated", ReaderDocument.readState(0.992f, true));
        assertEquals("Read", ReaderDocument.readState(0.992f, false));
    }

    @Test public void readStateIsNewUntilScrolledThenAPercentThenRead() {
        assertEquals("New", ReaderDocument.readState(null, false));
        assertEquals("New", ReaderDocument.readState(0.004f, false));
        assertEquals("40%", ReaderDocument.readState(0.4f, false));
        assertEquals("Read", ReaderDocument.readState(0.985f, false));
        assertEquals("Read", ReaderDocument.readState(1f, false));
    }

    @Test public void aShortLinkDropsTheSchemeWwwAndTheTrackingQuery() {
        assertEquals("x.com/jack/status/20", ReaderDocument.shortLink("https://www.x.com/jack/status/20?s=20&t=abc"));
        assertEquals("writer.substack.com/p/productive-friction", ReaderDocument.shortLink("https://writer.substack.com/p/productive-friction"));
    }

    private static void samePost(String a, String b) { assertEquals(a + " and " + b, ReaderDocument.postKey(a), ReaderDocument.postKey(b)); }

    private static void otherPost(String a, String b) { assertNotEquals(a + " and " + b, ReaderDocument.postKey(a), ReaderDocument.postKey(b)); }

    @Test public void aLinkSharedFromANewsletterOrAnAppIsTheSamePost() {
        samePost("https://example.org/a", "https://example.org/a?mc_cid=1f2e&mc_eid=9a8b");
        samePost("https://example.org/a", "https://example.org/a?ref=weekly.example.com");
        samePost("https://writer.substack.com/p/essay", "https://writer.substack.com/p/essay?r=1a2b3&utm_campaign=post&triedRedirect=true");
        samePost("https://writer.substack.com/p/essay", "https://open.substack.com/pub/writer/p/essay?r=1a2b3");
        samePost("https://writer.example.com/p/essay", "https://writer.example.com/p/essay?publication_id=12&post_id=34&isFreemail=true&r=1a2b3");
        samePost("https://medium.com/@bob/essay-1f2e", "https://medium.com/@bob/essay-1f2e?source=rss-1a2b------2");
    }

    @Test public void aParameterThatCanNameAPageStillTellsPostsApart() {
        otherPost("https://example.org/docs?ref=main", "https://example.org/docs?ref=next");
        otherPost("https://example.org/a?source=print", "https://example.org/a?source=web");
        otherPost("https://example.org/p/item?post_id=1", "https://example.org/p/item?post_id=2");
        otherPost("https://example.org/p/item?r=one", "https://example.org/p/item?r=two");
        otherPost("https://writer.substack.com/archive?r=one", "https://writer.substack.com/archive?r=two");
        otherPost("https://open.substack.com/pub/writer/p/essay", "https://open.substack.com/pub/other/p/essay");
    }

    @Test public void chineseAndJapaneseTextCountsItsCharactersTowardTheReadTime() throws Exception {
        // 1,500 characters at 500 a minute, then 400 English words at 200 a minute.
        String japanese = String.join("", Collections.nCopies(300, "漢字かなカ"));
        assertEquals(3, ReaderDocument.readMinutes(new JSONObject().put("blocks", new JSONArray().put(text(japanese)))));
        assertEquals(5, ReaderDocument.readMinutes(new JSONObject().put("blocks", new JSONArray().put(text(japanese))
            .put(text(String.join(" ", Collections.nCopies(400, "word")))))));
    }

    @Test public void onlyWhatHoldsALetterOrANumberCountsAsAWordOfTheReadTime() throws Exception {
        // Each line holds 5 words: don't, 42, naïve, ½ and Привет. The dash, the dots and the emoji hold none.
        String line = "don't — 42 ... naïve\u00a0½\nПривет 🙂 ";
        // 100 lines are 500 words, 2.5 minutes at 200 a minute, which rounds up. 99 lines are 495, which rounds down.
        assertEquals(3, ReaderDocument.readMinutes(new JSONObject().put("blocks", new JSONArray().put(text(String.join("", Collections.nCopies(100, line)))))));
        assertEquals(2, ReaderDocument.readMinutes(new JSONObject().put("blocks", new JSONArray().put(text(String.join("", Collections.nCopies(99, line)))))));
    }

    @Test public void aWordJoinedToChineseCountsBesideItsCharacters() throws Exception {
        // 2 characters at 500 a minute and one word at 200, so 0.009 of a minute a line: 278 lines pass 2.5 minutes, 277 don't.
        assertEquals(3, ReaderDocument.readMinutes(new JSONObject().put("blocks", new JSONArray().put(text(String.join(" ", Collections.nCopies(278, "漢字web")))))));
        assertEquals(2, ReaderDocument.readMinutes(new JSONObject().put("blocks", new JSONArray().put(text(String.join(" ", Collections.nCopies(277, "漢字web")))))));
    }
}
