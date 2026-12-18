package com.lyricbridge.app;

/**
 * サービスが切れたとき、何秒後につなぎ直すかを決める。
 *
 * つないだ直後にまた切られる状態が続くと、際限なくつなぎ直して電池を使う。
 * しばらくつながっていたときだけ数え直し、それ以外は数回であきらめて定期ジョブに任せる。
 */
final class ReconnectPlan {
    static final long[] DELAYS_MS = {3_000, 15_000, 60_000};
    /** これだけつながっていれば、安定していたとみなす。 */
    static final long STABLE_MS = 60_000;

    private int attempt;
    /** つながった時刻。切れている間は -1。 */
    private long connectedAt = -1;

    void onConnected(long now) {
        connectedAt = now;
    }

    /** ユーザーがアプリを開いたときなど、最初から数え直す。 */
    void reset() {
        attempt = 0;
    }

    /**
     * いま切れた接続が、しばらく続いていたか。nextDelay より前に聞く。
     * つないだ直後に切られただけなら false（そのたびにジョブを積むと、際限なくくり返すため）。
     */
    boolean wasStable(long now) {
        return connectedAt >= 0 && now - connectedAt >= STABLE_MS;
    }

    /** 次に試すまでの時間。もう試さないなら -1。 */
    long nextDelay(long now) {
        if (wasStable(now)) {
            attempt = 0;
        }
        connectedAt = -1;
        return attempt < DELAYS_MS.length ? DELAYS_MS[attempt++] : -1;
    }
}
