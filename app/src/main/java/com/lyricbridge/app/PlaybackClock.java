package com.lyricbridge.app;

/**
 * ロック画面へ最後に伝えた再生位置を覚えておき、実際の位置とのずれを判定する。
 *
 * 位置を何度も伝えるとロック画面の歌詞パネルが消えるため（README 参照）、
 * 伝え直すのは本当にずれたときだけにする。時刻はすべて elapsedRealtime。
 */
public final class PlaybackClock {

    /** これ未満のずれは無視する。 */
    static final long RESYNC_MS = 700;
    /** これを超えたらシークや頭出しとみなす。 */
    static final long RESTART_MS = 3000;
    /** 小さなずれは、この時間続いたときだけ直す（位置を秒単位で丸めるプレイヤーの揺れを拾わない）。 */
    static final long SUSTAIN_MS = 1500;
    /**
     * 大きく飛んでから、頭出しと決めるまでの時間。曲送りでは曲の情報より先に位置が 0 に戻ることがあり、
     * その場合はこの間に曲が変わる（reset で取り消される）。
     */
    static final long CONFIRM_MS = 300;
    /** 小さなずれを直す間隔の下限。 */
    static final long RESYNC_INTERVAL_MS = 5000;

    enum Drift {
        NONE,
        /** 少しずれている。位置だけ伝え直す。 */
        RESYNC,
        /** 大きく飛んだ。シークか頭出し。 */
        RESTART
    }

    private boolean synced;
    private long basePos;
    private float baseSpeed;
    private long baseWall;
    private long driftSince = -1;
    /** 大きく飛んだのに気づいた時刻。確かめている間だけ 0 以上。 */
    private long jumpSince = -1;
    /**
     * 飛ぶ前にロック画面が出していたはずの位置の起点。確かめている間に別の理由で sync しても
     * 起点は飛んだ先に変わってしまうので、飛んだかどうかはこちらで見る。
     */
    private long jumpBasePos;
    private float jumpBaseSpeed;
    private long jumpBaseWall;
    private long lastResync = Long.MIN_VALUE / 2;

    /** 位置をロック画面へ伝えたときに呼ぶ。停止中の speed は 0。 */
    void sync(long pos, float speed, long now) {
        synced = true;
        basePos = pos;
        baseSpeed = speed;
        baseWall = now;
        driftSince = -1;
        // 確かめている頭出しは残す。位置を送り直しただけで取り消すと、頭出しを見逃す
    }

    /** 曲やプレイヤーが変わったとき。次に sync するまでずれは判定しない。 */
    void reset() {
        synced = false;
        driftSince = -1;
        jumpSince = -1;
    }

    /** ロック画面がいま表示しているはずの位置。 */
    long expected(long now) {
        return basePos + (long) ((now - baseWall) * baseSpeed);
    }

    /** 小さなずれが続くか様子を見ている途中か。 */
    boolean watchingDrift() {
        return driftSince >= 0;
    }

    /** 大きく飛んだのを確かめている途中か。CONFIRM_MS 以内にもう一度 check すること。 */
    boolean confirmingJump() {
        return jumpSince >= 0;
    }

    /** 次の行が始まるまでの待ち時間。次の行がなければ max。 */
    public static long untilNextLine(java.util.List<Lrc.Line> lines, int index, long pos, float speed, long max) {
        if (lines == null || speed <= 0 || index + 1 >= lines.size()) {
            return max;
        }
        long wait = (long) Math.ceil((lines.get(index + 1).timeMs - pos) / (double) speed);
        // 端数で行の直前に起きてしまわないよう、少しだけ遅らせる
        return Math.min(max, Math.max(0, wait) + 5);
    }

    Drift check(long pos, long now) {
        if (!synced) {
            return Drift.NONE;
        }
        if (jumpSince >= 0) {
            long beforeJump = jumpBasePos + (long) ((now - jumpBaseWall) * jumpBaseSpeed);
            if (Math.abs(pos - beforeJump) <= RESTART_MS) {
                jumpSince = -1; // 元の位置に戻った。一瞬おかしな位置が届いただけ
            } else if (now - jumpSince >= CONFIRM_MS) {
                jumpSince = -1;
                return Drift.RESTART;
            } else {
                return Drift.NONE;
            }
        }
        long off = Math.abs(pos - expected(now));
        if (off > RESTART_MS) {
            // 1 回目は保留。CONFIRM_MS たっても飛んだままなら頭出しかシーク
            jumpSince = now;
            jumpBasePos = basePos;
            jumpBaseSpeed = baseSpeed;
            jumpBaseWall = baseWall;
            return Drift.NONE;
        }
        if (off < RESYNC_MS) {
            driftSince = -1;
            return Drift.NONE;
        }
        if (driftSince < 0) {
            driftSince = now;
        }
        if (now - driftSince < SUSTAIN_MS || now - lastResync < RESYNC_INTERVAL_MS) {
            return Drift.NONE;
        }
        lastResync = now;
        return Drift.RESYNC;
    }
}
