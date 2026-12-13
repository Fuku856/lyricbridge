package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.lyricbridge.app.PlaybackClock.Drift;

import org.junit.Test;

/** 再生位置のずれの判定。 */
public class PlaybackClockTest {

    @Test
    public void followsPlaybackSpeed() {
        PlaybackClock c = new PlaybackClock();
        c.sync(10_000, 1.5f, 0);
        // 1 倍と決めつけると 60 秒で 30 秒ずれ、頭出しと誤判定していた
        for (long t = 0; t <= 60_000; t += 400) {
            assertEquals(Drift.NONE, c.check(10_000 + (long) (t * 1.5), t));
        }
    }

    @Test
    public void bigJumpIsRestartOnceConfirmed() {
        PlaybackClock c = new PlaybackClock();
        c.sync(60_000, 1f, 0);
        assertEquals(Drift.NONE, c.check(0, 400)); // まず保留
        assertTrue(c.confirmingJump());
        assertEquals(Drift.NONE, c.check(100, 500));
        assertEquals(Drift.RESTART, c.check(300, 700));
        assertFalse(c.confirmingJump());

        c.sync(60_000, 1f, 0);
        assertEquals(Drift.NONE, c.check(63_500 + 400, 400));
        assertEquals(Drift.RESTART, c.check(63_500 + 800, 800));
    }

    @Test
    public void trackChangeCancelsAPendingJump() {
        PlaybackClock c = new PlaybackClock();
        c.sync(60_000, 1f, 0);
        assertEquals(Drift.NONE, c.check(0, 400));
        c.reset(); // 曲の情報が届いた
        assertFalse(c.confirmingJump());
        assertEquals(Drift.NONE, c.check(300, 700));
    }

    @Test
    public void pushDuringConfirmationKeepsTheJump() {
        PlaybackClock c = new PlaybackClock();
        c.sync(60_000, 1f, 0);
        assertEquals(Drift.NONE, c.check(0, 400));
        c.sync(100, 1f, 500); // 再生状態が変わって、飛んだ先の位置を送り直した
        assertTrue(c.confirmingJump());
        assertEquals(Drift.RESTART, c.check(300, 700));
    }

    @Test
    public void jumpThatComesBackIsIgnored() {
        PlaybackClock c = new PlaybackClock();
        c.sync(60_000, 1f, 0);
        assertEquals(Drift.NONE, c.check(0, 400));
        assertEquals(Drift.NONE, c.check(60_700, 700)); // 一瞬だけ 0 を返した
        assertFalse(c.confirmingJump());
        assertEquals(Drift.NONE, c.check(61_000, 1000));
    }

    @Test
    public void smallDriftIsFixedOnlyWhenItLasts() {
        PlaybackClock c = new PlaybackClock();
        c.sync(0, 1f, 0);
        assertEquals(Drift.NONE, c.check(1000 - 900, 1000)); // 遅れ始め
        assertEquals(Drift.NONE, c.check(2000 - 200, 2000)); // すぐ戻れば無かったことに
        assertEquals(Drift.NONE, c.check(3000 - 1200, 3000));
        assertEquals(Drift.NONE, c.check(4000 - 1200, 4000));
        assertEquals(Drift.RESYNC, c.check(4500 - 1200, 4500));
    }

    @Test
    public void resyncIsRateLimited() {
        PlaybackClock c = new PlaybackClock();
        c.sync(0, 1f, 0);
        c.check(0, 1000);
        assertEquals(Drift.RESYNC, c.check(1500, 2500));
        c.sync(1500, 1f, 2500);
        c.check(1500, 3500);
        assertEquals(Drift.NONE, c.check(3000, 5500));  // 前回から 3 秒
        assertEquals(Drift.RESYNC, c.check(5000, 7600)); // 5 秒以上
    }

    @Test
    public void pausedPositionStaysPut() {
        PlaybackClock c = new PlaybackClock();
        c.sync(30_000, 0f, 0);
        assertEquals(Drift.NONE, c.check(30_000, 600_000));
        assertEquals(Drift.NONE, c.check(90_000, 600_400)); // 停止中のシーク
        assertEquals(Drift.RESTART, c.check(90_000, 600_700));
    }

    @Test
    public void nothingToCompareBeforeFirstSync() {
        PlaybackClock c = new PlaybackClock();
        assertEquals(Drift.NONE, c.check(99_999, 1));
        c.sync(0, 1f, 0);
        c.reset();
        assertEquals(Drift.NONE, c.check(99_999, 1));
    }

    @Test
    public void waitsUntilNextLine() {
        java.util.List<Lrc.Line> l = Lrc.parse("[00:10.00]a\n[00:14.00]b");
        assertEquals(1005, PlaybackClock.untilNextLine(l, -1, 9_000, 1f, 5000));
        assertEquals(2005, PlaybackClock.untilNextLine(l, 0, 10_000, 2f, 5000)); // 2 倍速なら半分
        assertEquals(5000, PlaybackClock.untilNextLine(l, -1, 0, 1f, 5000));
        assertEquals(5000, PlaybackClock.untilNextLine(l, 1, 20_000, 1f, 5000)); // 最後の行
        assertEquals(5000, PlaybackClock.untilNextLine(l, 0, 10_000, 0f, 5000));
        assertEquals(5000, PlaybackClock.untilNextLine(null, -1, 0, 1f, 5000));
    }
}
