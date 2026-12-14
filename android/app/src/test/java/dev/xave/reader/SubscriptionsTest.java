package dev.xave.reader;

import static org.junit.Assert.assertEquals;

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
}
