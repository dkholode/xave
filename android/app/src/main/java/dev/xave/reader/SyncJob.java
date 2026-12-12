package dev.xave.reader;

import android.app.job.JobParameters;
import android.app.job.JobService;
import java.util.concurrent.atomic.AtomicBoolean;

/** Syncs now and then while Xave is closed. Only JobScheduler can start it; SyncController.schedule() sets it up. */
public final class SyncJob extends JobService {
    private AtomicBoolean stop;

    @Override public boolean onStartJob(JobParameters params) {
        stop = SyncController.startJob(this, () -> jobFinished(params, false));
        return stop != null;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (stop != null) stop.set(true);
        return false;
    }
}
