package com.lyricbridge.app;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * 通知リスナーの接続を見張り、切れていたらつなぎ直す。
 *
 * システムは切れたリスナーを 10 秒後に 1 回つなぎ直すだけで、そこで失敗すると
 * （ColorOS に起動を止められたときなど）次の再起動まで放っておく。
 *
 * コンポーネントを無効→有効にする方法は使わない。通知アクセスの許可まで消えることがある。
 */
public final class ServiceGuard {
    private static final String TAG = "LyricBridge";
    private static final int JOB_PERIODIC = 1;
    private static final int JOB_ONCE = 2;
    private static final long CHECK_EVERY_MS = 30 * 60_000L;

    /** サービスの handler は onDestroy で空になるので、別に持つ。 */
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final ReconnectPlan PLAN = new ReconnectPlan();
    private static Runnable pending;

    private ServiceGuard() {
    }

    private static ComponentName listener(Context ctx) {
        return new ComponentName(ctx, MediaListener.class);
    }

    /** 通知へのアクセスが許可されているか。 */
    public static boolean hasAccess(Context ctx) {
        String flat = Settings.Secure.getString(
                ctx.getContentResolver(), "enabled_notification_listeners");
        if (flat == null) {
            return false;
        }
        for (String s : flat.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(s);
            if (cn != null && cn.getPackageName().equals(ctx.getPackageName())) {
                return true;
            }
        }
        return false;
    }

    /** 許可があるのにつながっていない。 */
    static boolean isDown(Context ctx) {
        return !LyricBridgeState.current().getConnected() && hasAccess(ctx);
    }

    /**
     * 切れていれば、すぐにつなぎ直しを頼む。
     *
     * requestRebind は、アプリが自分で requestUnbind したあとでないと何もしない。
     * そのため先に外す。アプリから外せるのは Android 14 以降だけ。
     */
    public static void reconnect(Context ctx) {
        if (!isDown(ctx)) {
            return;
        }
        ComponentName cn = listener(ctx);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                NotificationListenerService.requestUnbind(cn);
            }
        } catch (Throwable t) {
            Log.w(TAG, "requestUnbind", t);
        }
        // 外したままにすると二度とつながらないので、上が失敗しても必ず呼ぶ
        try {
            NotificationListenerService.requestRebind(cn);
        } catch (Throwable t) {
            Log.w(TAG, "requestRebind", t);
        }
        Log.i(TAG, "asked the system to rebind the listener");
    }

    /** アプリを開いたとき。起動直後はシステムがつないでいる途中のことがあるので、少し待つ。 */
    public static void checkSoon(Context ctx) {
        PLAN.reset();
        attemptIn(ctx.getApplicationContext(), 1500);
    }

    static void onConnected() {
        PLAN.onConnected(SystemClock.elapsedRealtime());
        cancelPending();
    }

    static void onDisconnected(Context ctx) {
        attemptIn(ctx.getApplicationContext(), PLAN.nextDelay(SystemClock.elapsedRealtime()));
    }

    /** 待ってから、まだ切れていればつなぎ直す。つながるまで、間隔を広げて数回くり返す。 */
    private static void attemptIn(final Context app, long delayMs) {
        cancelPending();
        if (delayMs < 0) {
            return; // あとは定期ジョブに任せる
        }
        pending = new Runnable() {
            @Override
            public void run() {
                pending = null;
                if (!isDown(app)) {
                    return; // つながったか、ユーザーがアクセスを切った
                }
                reconnect(app);
                attemptIn(app, PLAN.nextDelay(SystemClock.elapsedRealtime()));
            }
        };
        HANDLER.postDelayed(pending, delayMs);
    }

    private static void cancelPending() {
        if (pending != null) {
            HANDLER.removeCallbacks(pending);
            pending = null;
        }
    }

    /** プロセスごと止められたときに備えて、ときどき様子を見る。登録済みなら何もしない。 */
    public static void schedule(Context ctx) {
        try {
            JobScheduler js = ctx.getSystemService(JobScheduler.class);
            if (js.getPendingJob(JOB_PERIODIC) == null) {
                js.schedule(job(ctx, JOB_PERIODIC)
                        .setPeriodic(CHECK_EVERY_MS)
                        .setPersisted(true)
                        .build());
            }
        } catch (Throwable t) {
            Log.w(TAG, "schedule", t);
        }
    }

    /** 端末の起動やアプリの更新のあと、システムがつなぎ終わる頃に 1 回だけ確かめる。 */
    static void checkAfterRestart(Context ctx) {
        try {
            ctx.getSystemService(JobScheduler.class).schedule(job(ctx, JOB_ONCE)
                    .setMinimumLatency(20_000)
                    .setOverrideDeadline(120_000)
                    .build());
        } catch (Throwable t) {
            Log.w(TAG, "checkAfterRestart", t);
        }
    }

    private static JobInfo.Builder job(Context ctx, int id) {
        return new JobInfo.Builder(id, new ComponentName(ctx, ReconnectJob.class));
    }
}
