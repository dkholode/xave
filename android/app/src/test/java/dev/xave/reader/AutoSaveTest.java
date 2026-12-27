package dev.xave.reader;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

public final class AutoSaveTest {
    private static JSONObject post(int posts, boolean linked) throws Exception {
        return new JSONObject().put("article", false).put("status", true).put("posts", posts).put("linked", linked).put("articleLength", 0);
    }

    private static JSONObject article(int length) throws Exception {
        return new JSONObject().put("article", true).put("status", true).put("posts", 0).put("linked", false).put("articleLength", length);
    }

    @Test public void aSinglePostSavesOnceItHasStayedLoadedForTwoMorePolls() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, auto.next(post(0, false), 1000));
        assertEquals(AutoSave.Step.WAIT, auto.next(post(1, true), 2000));
        assertEquals(AutoSave.Step.WAIT, auto.next(post(1, true), 3000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(1, true), 4000));
    }

    @Test public void aSharedThreadScrollsUntilNoMorePostsLoadThenSaves() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, auto.next(post(1, true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(3, true), 2000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), 3000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), 4000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), 5000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(4, true), 6000));
    }

    @Test public void aLongFirstPostScrollsToItsEndThenWaitsForTheRestOfItsThread() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true).put("below", true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 2000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 3000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 4000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(1, true), 5000));
    }

    @Test public void aThreadStaysPutWhileItsHiddenPostsOpenThenScrollsOn() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(30, true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(30, true), 2000));
        for (int second = 3; second <= 8; second++)
            assertEquals(AutoSave.Step.WAIT, auto.next(post(30, true).put("opening", true), second * 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(60, true), 9000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(60, true), 10000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(60, true), 11000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(60, true), 12000));
    }

    @Test public void aFirstPostWhoseThreadIsHiddenWaitsForItAsAThread() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second <= 9; second++)
            assertEquals(AutoSave.Step.WAIT, auto.next(post(1, true).put("opening", true), second * 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 10000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(31, true), 11000));
    }

    @Test public void hiddenPostsStillOpeningSaveAtTheThreadDeadline() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, auto.next(post(30, true).put("opening", true), 59000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(30, true).put("opening", true), 60000));
    }

    @Test public void aSharedThreadStillLoadingSavesAtTheThreadDeadline() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second < 60; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(second + 1, true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(61, true), 60000));
    }

    @Test public void aThreadOnAPageThatHungIsNotStillUntilSecondsPass() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int now = 5000; now <= 5030; now += 10) assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), now));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), 6000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), 7000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(4, true), 8000));
    }

    @Test public void aThreadWaitsFifteenSecondsAfterItsLastNewPostWhileXShowsMoreIsLoading() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second <= 10; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true).put("loading", true), second * 1000));
        for (int second = 11; second <= 13; second++) assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(4, true), 14000));

        AutoSave stuck = new AutoSave(0);
        for (int second = 1; second < 16; second++)
            assertEquals(AutoSave.Step.SCROLL, stuck.next(post(4, true).put("loading", true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, stuck.next(post(4, true).put("loading", true), 16000));
    }

    @Test public void aThreadWaitsForMorePostsFromWhenItReachesTheEndOfThoseLoaded() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second <= 9; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(20, true).put("below", true).put("loading", true), second * 1000));
        for (int second = 10; second < 24; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(20, true).put("loading", true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(20, true).put("loading", true), 24000));
    }

    @Test public void aThreadsStillSecondsStartOnceItsLastScreensHadTheirTime() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true).put("hold", true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true).put("hold", true), 2000));
        for (int second = 3; second <= 5; second++) assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(4, true), 6000));
    }

    @Test public void aThreadsStillSecondsStartAtItsLastNewPost() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(5, true), 2000));
        for (int now : new int[] {2350, 3000, 4000}) assertEquals(AutoSave.Step.SCROLL, auto.next(post(5, true), now));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(5, true), 5000));
    }

    @Test public void aFirstAnswerThatComesLateHoldsNothingBack() throws Exception {
        AutoSave article = new AutoSave(0), thread = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, article.next(article(5000), 900));
        assertEquals(AutoSave.Step.WAIT, article.next(article(5000), 1000));
        assertEquals(AutoSave.Step.SAVE, article.next(article(5000), 2000));
        for (int now : new int[] {600, 1000, 2000}) assertEquals(AutoSave.Step.SCROLL, thread.next(post(4, true), now));
        assertEquals(AutoSave.Step.SAVE, thread.next(post(4, true), 3000));
    }

    @Test public void aThreadThatCannotScrollFurtherSavesAfterAMinute() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second < 61; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(4, true).put("below", true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(4, true).put("below", true), 61000));
    }

    @Test public void aLongThreadKeepsScrollingPastAMinuteWhileItsPostsRunPastTheScreen() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second <= 100; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(second + 1, true).put("below", true), second * 1000));
        for (int second = 101; second < 160; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(second + 1, true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(161, true), 160000));
    }

    @Test public void aPageThatNeverRunsOutOfPostsSavesAfterThreeMinutes() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second < 180; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(second + 1, true).put("below", true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(181, true).put("below", true), 180000));
    }

    @Test public void anImportScrollsAThreadUntilNoMorePostsLoadThenSavesIt() throws Exception {
        AutoSave auto = new AutoSave(0, true);
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(3, true), 2000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(5, true), 3000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(5, true), 4000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(5, true), 5000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(5, true), 6000));
    }

    @Test public void anImportScrollsASinglePostInCaseMoreOfItsThreadIsBelow() throws Exception {
        AutoSave auto = new AutoSave(0, true);
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 2000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true), 3000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(1, true), 4000));
    }

    @Test public void anImportKeepsScrollingALongPostUntilItsEndIsOnScreen() throws Exception {
        AutoSave auto = new AutoSave(0, true);
        for (int second = 1; second <= 5; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(1, true).put("below", true), second * 1000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(2, true), 6000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(2, true), 7000));
        assertEquals(AutoSave.Step.SCROLL, auto.next(post(2, true), 8000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(2, true), 9000));
    }

    @Test public void anImportSavesAThreadThatKeepsLoadingAtItsLongerDeadline() throws Exception {
        AutoSave auto = new AutoSave(0, true);
        for (int second = 1; second < 60; second++)
            assertEquals(AutoSave.Step.SCROLL, auto.next(post(second + 1, true), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(61, true), 60000));
    }

    @Test public void anArticleSavesOnlyAfterItsTextStopsGrowing() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400), 1000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400), 2000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(2600), 3000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(2600), 4000));
        assertEquals(AutoSave.Step.SAVE, auto.next(article(2600), 5000));
    }

    @Test public void beforeTheLoadEventAnArticleMustStayStillForFourMorePolls() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second <= 4; second++)
            assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", false), second * 1000));
        assertEquals(AutoSave.Step.SAVE, auto.next(article(400).put("loaded", false), 5000));
    }

    @Test public void theLoadEventStartsTheCountAgainForTwoMorePolls() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second <= 4; second++)
            assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", false), second * 1000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", true), 5000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", true), 6000));
        assertEquals(AutoSave.Step.SAVE, auto.next(article(400).put("loaded", true), 7000));
    }

    @Test public void theDeadlineNeverSavesAPageThatIsStillLoading() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", false), 20000));
        assertEquals(AutoSave.Step.SAVE, auto.next(article(400).put("loaded", true), 21000));
    }

    @Test public void stillPollsBeforeAndAfterAnUnsettledOneDoNotAddUp() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400), 1000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400), 2000));
        auto.restartCount();
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400), 4000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400), 5000));
        assertEquals(AutoSave.Step.SAVE, auto.next(article(400), 6000));
    }

    @Test public void anImportSavesAfterItsUsualPollsWhetherOrNotThePageHasLoaded() throws Exception {
        AutoSave auto = new AutoSave(0, true);
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", false), 1000));
        assertEquals(AutoSave.Step.WAIT, auto.next(article(400).put("loaded", false), 2000));
        assertEquals(AutoSave.Step.SAVE, auto.next(article(400).put("loaded", true), 3000));
    }

    @Test public void aPostOtherThanTheLinkedOneNeverCountsAsLoaded() throws Exception {
        AutoSave auto = new AutoSave(0);
        for (int second = 1; second < 20; second++)
            assertEquals(AutoSave.Step.WAIT, auto.next(post(1, false), second * 1000));
    }

    @Test public void aPageCaptureWouldRefuseIsCapturedOnceItStaysThatWaySoItsErrorShowsEarly() throws Exception {
        AutoSave auto = new AutoSave(0);
        JSONObject refused = post(0, false).put("status", false).put("refused", true);
        assertEquals(AutoSave.Step.WAIT, auto.next(refused, 1000));
        assertEquals(AutoSave.Step.WAIT, auto.next(refused, 2000));
        assertEquals(AutoSave.Step.SAVE, auto.next(refused, 3000));
    }

    @Test public void aPaidPostStopsAutoSaveInsteadOfSavingItsFreePart() throws Exception {
        AutoSave auto = new AutoSave(0);
        assertEquals(AutoSave.Step.PAYWALL, auto.next(article(400).put("paywall", true), 1000));
    }

    @Test public void aPageThatNeverLoadsIsCapturedAtTheDeadlineSoItsErrorShows() throws Exception {
        AutoSave auto = new AutoSave(5000);
        assertEquals(AutoSave.Step.WAIT, auto.next(post(0, false), 24999));
        assertEquals(AutoSave.Step.SAVE, auto.next(post(0, false), 25000));
    }
}
