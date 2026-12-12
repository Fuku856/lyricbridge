package com.lyricbridge.app;

/** 検索 1 回分の取り消し札。曲が変わったら取り消し、残りのリクエストを送らせない。 */
final class FetchToken {

    private boolean cancelled;
    /** これが取り消されたら、こちらも取り消されたものとして扱う */
    private final FetchToken parent;

    FetchToken() {
        this(null);
    }

    /** 1 つのソース用の札。曲が変わったとき（parent の取り消し）と、ほかのソースで見つかったときに止める。 */
    FetchToken(FetchToken parent) {
        this.parent = parent;
    }

    synchronized void cancel() {
        cancelled = true;
        notifyAll();
    }

    boolean isCancelled() {
        synchronized (this) {
            if (cancelled) {
                return true;
            }
        }
        return parent != null && parent.isCancelled();
    }

    /** 指定時間だけ待つ。途中で取り消されたらすぐ戻る。 */
    synchronized void pause(long ms) {
        long end = System.nanoTime() + ms * 1_000_000L;
        while (!cancelled) {
            long left = (end - System.nanoTime()) / 1_000_000L;
            if (left <= 0) {
                return;
            }
            try {
                wait(left);
            } catch (InterruptedException e) {
                cancelled = true;
            }
        }
    }
}
