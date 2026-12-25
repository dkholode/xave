package dev.xave.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

public final class SubscriptionsTest {
    @Test public void updatesStartAtTheNewPassageAndNeverReplaceAThreadWithAPartialCapture() throws Exception {
        JSONObject one = new JSONObject("{blocks:[{kind:'text',text:'First.'}]}");
        JSONObject two = new JSONObject("{blocks:[{kind:'text',text:'First.'},{kind:'text',text:'New.'}]}");
        assertEquals(8, Subscriptions.firstChange(one, two));
        assertEquals(-1, Subscriptions.firstChange(two, one));
        assertEquals(-1, Subscriptions.firstChange(two, two));
    }

    @Test public void anUpdateIsRefusedWhileAPostInItIsCutOff() throws Exception {
        JSONObject whole = new JSONObject("{blocks:[{kind:'text',text:'A long post that ends here.'}]}");
        JSONObject cut = new JSONObject("{cut:true,blocks:[{kind:'text',text:'A long post that ends'},{kind:'text',text:'[Post cut off — see original]'}]}");
        assertEquals(-1, Subscriptions.firstChange(whole, cut));
        // One that was already cut there loses nothing, so the thread's new posts still come in.
        JSONObject grown = new JSONObject(cut.toString());
        grown.getJSONArray("blocks").put(new JSONObject("{kind:'divider'}")).put(new JSONObject("{kind:'text',text:'A new post.'}"));
        assertTrue(Subscriptions.firstChange(cut, grown) > 0);
        // Another post that starts with the same words doesn't stand in for the one cut now.
        String words = "{kind:'text',text:'Daily note: what I read today.'}", line = ",{kind:'text',text:'[Post cut off — see original]',url:'";
        String first = "https://x.com/alice/status/1", second = "https://x.com/alice/status/2";
        String link = ",{kind:'link',text:'Today',url:'", rest = ",{kind:'text',text:'A reply long enough that the lost words are few beside it.'}";
        JSONObject saved = new JSONObject("{cut:true,blocks:[" + words + line + first + "'}" + link + first + "'},{kind:'text',text:'Daily note: what I read today. A book.'}" + link + second + "'}]}");
        JSONObject shorter = new JSONObject("{cut:true,blocks:[" + words + line + first + "'}" + link + first + "'}," + words + line + second + "'}" + link + second + "'}" + rest + "]}");
        assertEquals(-1, Subscriptions.firstChange(saved, shorter));
        // Nor does a post whose words never came.
        JSONObject wordless = new JSONObject("{cut:true,blocks:[" + line.substring(1) + first + "'}" + link + first + "'}" + rest + "]}");
        assertEquals(-1, Subscriptions.firstChange(new JSONObject("{blocks:[" + words + link + first + "'}]}"), wordless));
        // Even one that was cut there already had some.
        assertEquals(-1, Subscriptions.firstChange(new JSONObject("{cut:true,blocks:[" + words + line + first + "'}" + link + first + "'}]}"), wordless));
    }

    @Test public void aNewSubtitleOrAsideDoesNotHideAnEndThatDidNotLoad() throws Exception {
        JSONObject saved = new JSONObject("{blocks:[{kind:'text',text:'The opening of the article.'},{kind:'text',text:'The end.'}]}");
        String subtitle = "{kind:'text',text:'What it is about.',aside:true},", opening = "{kind:'text',text:'The opening of the article.'}";
        assertEquals(-1, Subscriptions.firstChange(saved, new JSONObject("{blocks:[" + subtitle + opening + "]}")));
        assertEquals(0, Subscriptions.firstChange(saved, new JSONObject("{blocks:[" + subtitle + opening + ",{kind:'text',text:'The end.'}]}")));
    }

    @Test public void aQuotesPictureDoesNotStandInForAPictureThePostLost() throws Exception {
        String chart = "{kind:'image',url:'https://pbs.twimg.com/media/CHART?name=small'}";
        String quoted = "{kind:'image',ofQuote:true,url:'https://pbs.twimg.com/media/QUOTED?name=large'}";
        JSONObject saved = new JSONObject("{blocks:[{kind:'text',text:'First.'}," + chart + "]}");
        assertEquals(-1, Subscriptions.firstChange(saved, new JSONObject("{blocks:[{kind:'text',text:'First, edited.'}," + quoted + "]}")));
        assertEquals(0, Subscriptions.firstChange(saved, new JSONObject("{blocks:[{kind:'text',text:'First, edited.'}," + chart + "," + quoted + "]}")));
        JSONObject both = new JSONObject("{blocks:[{kind:'text',text:'First.'}," + quoted + "," + chart + "]}");
        assertEquals(-1, Subscriptions.firstChange(both, new JSONObject("{blocks:[{kind:'text',text:'First, edited.'}," + quoted + "," + quoted + "]}")));
        // Nor does a quote showing one of the post's pictures again stand in for another.
        String photo = chart.replace("CHART", "PHOTO"), again = photo.replace("kind", "ofQuote:true,kind");
        JSONObject two = new JSONObject("{blocks:[{kind:'text',text:'First.'}," + photo + "," + chart + "]}");
        assertEquals(-1, Subscriptions.firstChange(two, new JSONObject("{blocks:[{kind:'text',text:'First, edited.'}," + again + "," + photo + "]}")));
        assertEquals(-1, Subscriptions.firstChange(two, new JSONObject("{blocks:[{kind:'text',text:'First, edited.'}," + photo + "," + photo.replace("kind", "aside:true,kind") + "]}")));
        // Older copies saved a quote's picture as the post's own.
        JSONObject older = new JSONObject("{blocks:[{kind:'text',text:'First.'}," + quoted.replace("ofQuote:true,", "").replace("large", "small") + "]}");
        assertEquals(0, Subscriptions.firstChange(older, new JSONObject("{blocks:[{kind:'text',text:'First, edited.'}," + quoted + "]}")));
    }

    @Test public void picksStoryLinksFromRssAndAtomAndRejectsOtherSchemes() throws Exception {
        String rss = "<rss><channel><link>https://example.org</link><item><link>/one</link></item>"
            + "<item><link>http://example.org/insecure</link></item><item><link>/two</link></item></channel></rss>";
        assertEquals(Arrays.asList("https://example.org/one", "https://example.org/two"),
            Subscriptions.entries(rss.getBytes(StandardCharsets.UTF_8), "https://example.org/rss"));
        String atom = "<feed xmlns='http://www.w3.org/2005/Atom'><entry><link rel='self' href='/wrong'/>"
            + "<link rel='alternate' href='news'/></entry></feed>";
        assertEquals(Arrays.asList("https://example.org/posts/news"),
            Subscriptions.entries(atom.getBytes(StandardCharsets.UTF_8), "https://example.org/posts/feed"));
    }

    @Test public void aFirstCheckQueuesOnlyTheNewestPostAndAPostMissingFromOneCheckIsNotQueuedWhenItReturns() {
        List<String> feed = Arrays.asList("https://example.org/b", "https://example.org/a");
        assertEquals(Collections.singletonList("https://example.org/b"), Subscriptions.fresh(Collections.emptyList(), feed));
        List<String> seen = Subscriptions.remember(Collections.emptyList(), feed, Collections.emptyList());
        List<String> without = Arrays.asList("https://example.org/d", "https://example.org/c", "https://example.org/b");
        assertEquals(Arrays.asList("https://example.org/c", "https://example.org/d"), Subscriptions.fresh(seen, without));
        seen = Subscriptions.remember(seen, without, Collections.emptyList());
        List<String> back = Arrays.asList("https://example.org/e", "https://example.org/d", "https://example.org/a");
        assertEquals(Collections.singletonList("https://example.org/e"), Subscriptions.fresh(seen, back));
    }

    @Test public void aPostIsNotQueuedAgainWhenOnlyItsTrackingParametersChange() {
        List<String> seen = Subscriptions.remember(Collections.emptyList(),
            Collections.singletonList("https://example.org/a?utm_source=rss"), Collections.emptyList());
        assertEquals(Collections.singletonList("https://example.org/b?utm_source=feed"), Subscriptions.fresh(seen,
            Arrays.asList("https://example.org/b?utm_source=feed", "https://example.org/a?utm_source=feed&utm_campaign=may")));
    }

    @Test public void aPostThatFailedToQueueIsQueuedOnTheNextCheck() {
        List<String> feed = Arrays.asList("https://example.org/b", "https://example.org/a");
        List<String> seen = Subscriptions.remember(Collections.emptyList(), feed,
            Collections.singletonList("https://example.org/b"));
        assertEquals(Collections.singletonList("https://example.org/b"), Subscriptions.fresh(seen, feed));
        seen = Subscriptions.remember(seen, feed, Collections.emptyList());
        List<String> newer = Arrays.asList("https://example.org/c", "https://example.org/b");
        seen = Subscriptions.remember(seen, newer, Collections.singletonList("https://example.org/c"));
        assertEquals(Collections.singletonList("https://example.org/c"), Subscriptions.fresh(seen, newer));
    }

    @Test public void rememberedPostsDropTheLongestGoneOnceOverTheLimitButKeepTheWholeFeed() {
        List<String> feed = new ArrayList<>();
        for (int i = Subscriptions.SEEN_LIMIT; i >= 0; i--) feed.add("https://example.org/" + i);
        List<String> seen = Subscriptions.remember(Collections.emptyList(), feed, Collections.emptyList());
        assertEquals(Collections.emptyList(), Subscriptions.fresh(seen, Collections.singletonList("https://example.org/0")));
        seen = Subscriptions.remember(seen, Collections.singletonList("https://example.org/new"), Collections.emptyList());
        assertEquals(Collections.emptyList(), Subscriptions.fresh(seen, Collections.singletonList("https://example.org/2")));
        assertEquals(Collections.singletonList("https://example.org/1"),
            Subscriptions.fresh(seen, Collections.singletonList("https://example.org/1")));
    }

    @Test public void aFeedRememberedByAnOlderVersionIsNotQueuedAgain() {
        // As versions up to 0.7 stored them, with parameters postKey now drops.
        List<String> seen = Arrays.asList("medium.com/@bob/new-1a?source=rss-9f------2", "status:42");
        List<String> feed = Arrays.asList("https://medium.com/@bob/new-1a?source=rss-9f------2", "https://x.com/bob/status/42");
        assertEquals(Collections.emptyList(), Subscriptions.fresh(seen, feed));
        List<String> remembered = Subscriptions.remember(seen, Collections.singletonList("https://medium.com/@bob/newer-2b"), Collections.emptyList());
        assertEquals(Collections.emptyList(), Subscriptions.fresh(remembered, feed));
    }

    private static List<String> feed(String doctype) throws Exception {
        return Subscriptions.entries(("<?xml version='1.0'?>" + doctype + "<rss><channel><item><link>https://example.org/a</link></item></channel></rss>")
            .getBytes(StandardCharsets.UTF_8), "https://example.org/feed");
    }

    @Test public void aFeedMayNameItsDocumentTypeButNotDeclareEntities() throws Exception {
        assertEquals(Collections.singletonList("https://example.org/a"),
            feed("<!DOCTYPE rss PUBLIC \"-//Netscape Communications//DTD RSS 0.91//EN\" \"http://my.netscape.com/publish/formats/rss-0.91.dtd\">"));
        for (String refused : new String[]{"<!DOCTYPE rss [<!ENTITY a 'b'>]>", "<!DOCTYPE rss><!DOCTYPE rss [<!ENTITY a 'b'>]>",
                "<!DOC<!DOCTYPE rss>TYPE rss [<!ENTITY a 'b'>]>"}) {
            try { feed(refused); } catch (org.xml.sax.SAXException expected) { continue; }
            org.junit.Assert.fail("Read " + refused);
        }
    }

    @Test public void aPostThatShowsADocumentTypeKeepsTheFeedsOtherPosts() throws Exception {
        String rss = "<rss><channel><item><link>https://example.org/c</link><description>\u65e5\u672c\u8a9e</description></item>"
            + "<item><link>https://example.org/b</link><description><![CDATA[\u00e9<!DOCTYPE html>\u00e9]]></description></item>"
            + "<item><link>https://example.org/a</link></item></channel></rss>";
        assertEquals(Arrays.asList("https://example.org/c", "https://example.org/b", "https://example.org/a"),
            Subscriptions.entries(rss.getBytes(StandardCharsets.UTF_8), "https://example.org/feed"));
    }

    @Test public void aFeedIsReadAsUtf8WhateverEncodingItNames() throws Exception {
        String rss = "<?xml version='1.0' encoding='ISO-8859-1'?><rss><channel><item><link>https://example.org/caf\u00e9</link></item></channel></rss>";
        assertEquals(Collections.singletonList("https://example.org/caf\u00e9"),
            Subscriptions.entries(rss.getBytes(StandardCharsets.UTF_8), "https://example.org/feed"));
    }

    @Test public void whatYouFollowIsDueFourHoursAfterTheLastCheck() {
        long hour = 60 * 60 * 1000L, now = 1_800_000_000_000L;
        assertTrue(UpdateJob.due(0, now));
        assertTrue(UpdateJob.due(now - 4 * hour, now));
        assertFalse(UpdateJob.due(now - 3 * hour, now));
        assertTrue("The clock was set back", UpdateJob.due(now + hour, now));
    }
}
