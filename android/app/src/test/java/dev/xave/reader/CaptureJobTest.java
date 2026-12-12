package dev.xave.reader;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class CaptureJobTest {
    @Test public void aPageThatDidntOpenOrASiteBusyForNowIsTriedAgainInALaterRun() {
        assertEquals(CaptureJob.Failure.RETRY, CaptureJob.failure(false, false, false, 0));
        assertEquals(CaptureJob.Failure.RETRY, CaptureJob.failure(false, false, true, 503));
        assertEquals(CaptureJob.Failure.RETRY, CaptureJob.failure(false, true, true, 429));
        assertEquals(CaptureJob.Failure.RETRY, CaptureJob.failure(false, true, false, 0));
        assertEquals(CaptureJob.Failure.RETRY, CaptureJob.failure(true, true, false, 0));
        assertEquals(CaptureJob.Failure.RETRY, CaptureJob.failure(true, true, true, 502));
    }

    @Test public void aSharedLinkWithNothingToSaveWaitsForXaveAndALinkedPageIsPassedOver() {
        assertEquals(CaptureJob.Failure.GIVE_UP, CaptureJob.failure(false, false, true, 0));
        assertEquals(CaptureJob.Failure.GIVE_UP, CaptureJob.failure(false, true, true, 404));
        assertEquals(CaptureJob.Failure.GIVE_UP, CaptureJob.failure(false, true, true, 0));
        assertEquals(CaptureJob.Failure.SKIP, CaptureJob.failure(true, true, true, 0));
        assertEquals(CaptureJob.Failure.SKIP, CaptureJob.failure(true, true, true, 404));
    }
}
