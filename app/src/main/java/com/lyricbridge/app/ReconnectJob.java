package com.lyricbridge.app;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;

/** サービスが切れていないか、ときどき確かめる。つながっていれば何もせず終わる。 */
public class ReconnectJob extends JobService {
    /** このジョブでプロセスが起きた直後は、システムがつないでいる途中のことがある。 */
    private static final long SETTLE_MS = 3000;
    /** つなぎ直しを頼んだあと、プロセスを残しておく時間。 */
    private static final long BIND_MS = 5000;

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public boolean onStartJob(final JobParameters params) {
        if (!ServiceGuard.isDown(this)) {
            return false;
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                ServiceGuard.reconnect(ReconnectJob.this);
            }
        }, SETTLE_MS);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                jobFinished(params, false);
            }
        }, SETTLE_MS + BIND_MS);
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        handler.removeCallbacksAndMessages(null);
        return false;
    }
}
