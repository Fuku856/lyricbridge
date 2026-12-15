package com.lyricbridge.app;

/**
 * 1 つのソースで歌詞を探した結果。「無い」と「通信できず分からない」を区別する。
 * 無いことは覚えておき、分からないときは探し直すため。
 */
final class Lookup {

    enum Kind { FOUND, NOT_FOUND, ERROR }

    static final Lookup NOT_FOUND = new Lookup(Kind.NOT_FOUND, null, false);
    static final Lookup ERROR = new Lookup(Kind.ERROR, null, false);

    final Kind kind;
    /** 同期歌詞（LRC）。FOUND のときだけ入る。 */
    final String raw;
    /**
     * 曲の途中までしかない歌詞（{@link Lrc#looksPartial}）。ほかに全部そろった歌詞が無いときだけ使う。
     */
    final boolean partial;

    private Lookup(Kind kind, String raw, boolean partial) {
        this.kind = kind;
        this.raw = raw;
        this.partial = partial;
    }

    static Lookup of(String raw) {
        return of(raw, false);
    }

    /** 途中までしかない歌詞。 */
    static Lookup partial(String raw) {
        return of(raw, true);
    }

    static Lookup of(String raw, boolean partial) {
        return raw == null || raw.trim().isEmpty() ? NOT_FOUND : new Lookup(Kind.FOUND, raw, partial);
    }
}
