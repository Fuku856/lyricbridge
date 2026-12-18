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
    /** コントロールパネルを開くたびにつなぎ直さないよう、この間は 1 回だけにする。 */
    private static final long PANEL_MIN_MS = 30_000;

    /** サービスの handler は onDestroy で空になるので、別に持つ。 */
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final ReconnectPlan PLAN = new ReconnectPlan();
    private static Runnable pending;
    /** 最後にコントロールパネルから確かめた時刻。まだなら -1。 */
    private static long lastPanelCheck = -1;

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

    /** オンで許可もあるのに、つながっていない。オフの間はつなぎ直さない。 */
    static boolean isDown(Context ctx) {
        return Prefs.serviceEnabled(ctx)
                && !LyricBridgeState.current().getConnected() && hasAccess(ctx);
    }

    /**
     * Lyric Bridge 全体を切り替える（クイック設定タイルと設定画面から）。
     *
     * オフ：歌詞を探すのも通知も止める。Android 14 以降はリスナーも外すので、プロセスごと休める。
     * 13 以下はアプリから外せないので、つながったままで何もしない。
     * オン：つなぎ直す。自分で外したあとなので requestRebind が効く。
     */
    public static void setEnabled(Context ctx, boolean on) {
        Context app = ctx.getApplicationContext();
        Prefs.setServiceEnabled(app, on);
        ServiceHooks hooks = LyricBridgeState.getHooks();
        if (hooks != null) {
            hooks.refreshSessions();
        }
        if (on) {
            PLAN.reset();
            schedule(app);
            reconnect(app);
            // システムがつなぎ終わる頃にもう一度。それでも切れていれば、いつもの再試行に入る
            attemptIn(app, ReconnectPlan.DELAYS_MS[0]);
        } else {
            cancelPending();
            cancelJobs(app);
            unbind(app);
        }
    }

    /** オフのとき、リスナーを外す。Android 13 以下では何もしない（サービス側で休む）。 */
    static void unbind(Context ctx) {
        if (Build.VERSION.SDK_INT < 34) {
            return;
        }
        try {
            NotificationListenerService.requestUnbind(listener(ctx));
            Log.i(TAG, "service is off, asked the system to unbind the listener");
        } catch (Throwable t) {
            Log.w(TAG, "requestUnbind", t);
        }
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

    /**
     * コントロールパネルを開いたとき。アプリを開いたときと違って何度も開かれるので、回数を数え直さず、
     * 再試行の途中か、少し前に確かめたばかりなら何もしない。
     */
    public static void checkFromPanel(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        if (pending != null || (lastPanelCheck >= 0 && now - lastPanelCheck < PANEL_MIN_MS)) {
            return;
        }
        if (!isDown(ctx)) {
            return;
        }
        lastPanelCheck = now;
        attemptIn(ctx.getApplicationContext(), 1500);
    }

    /**
     * 1 回きりのジョブ（再起動後の確認、切れたあとの確認）はここでは取り消さない。
     * つながってすぐにプロセスごと止められたときに、それしか戻るきっかけがない。
     * つながっていればジョブはすぐ終わる。
     */
    static void onConnected() {
        PLAN.onConnected(SystemClock.elapsedRealtime());
        cancelPending();
    }

    static void onDisconnected(Context ctx) {
        Context app = ctx.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        boolean stable = PLAN.wasStable(now);
        attemptIn(app, PLAN.nextDelay(now));
        // 切れたあとにプロセスごと止められると、上の再試行も消える。JobScheduler に 1 回だけ起こしてもらう。
        // つないだ直後に切られたときは積まない（つなぐ→切られる→ジョブ、をくり返して電池を使わないため）
        if (stable) {
            checkLater(app, 60_000, 15 * 60_000L);
        }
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
        if (!Prefs.serviceEnabled(ctx)) {
            return;
        }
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
        checkLater(ctx, 20_000, 120_000);
    }

    /** 1 回だけ確かめる。予約済みなら置き換える。オフなら何もしない。 */
    private static void checkLater(Context ctx, long minMs, long deadlineMs) {
        if (!Prefs.serviceEnabled(ctx)) {
            return;
        }
        try {
            ctx.getSystemService(JobScheduler.class).schedule(job(ctx, JOB_ONCE)
                    .setMinimumLatency(minMs)
                    .setOverrideDeadline(deadlineMs)
                    .build());
        } catch (Throwable t) {
            Log.w(TAG, "checkLater", t);
        }
    }

    private static void cancelJob(Context ctx, int id) {
        try {
            ctx.getSystemService(JobScheduler.class).cancel(id);
        } catch (Throwable t) {
            Log.w(TAG, "cancelJob", t);
        }
    }

    private static void cancelJobs(Context ctx) {
        cancelJob(ctx, JOB_PERIODIC);
        cancelJob(ctx, JOB_ONCE);
    }

    private static JobInfo.Builder job(Context ctx, int id) {
        return new JobInfo.Builder(id, new ComponentName(ctx, ReconnectJob.class));
    }
}
