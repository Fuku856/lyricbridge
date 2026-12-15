package com.lyricbridge.app;

/**
 * 1 つのソースで歌詞を探した結果。「無い」と「通信できず分からない」を区別する。
 * 無いことは覚えておき、分からないときは探し直すため。
 */
final class Lookup {

    enum Kind { FOUND, NOT_FOUND, ERROR }

    static final Lookup NOT_FOUND = new Lookup(Kind.NOT_FOUND, null, false, false);
    static final Lookup ERROR = new Lookup(Kind.ERROR, null, false, false);

    final Kind kind;
    /** 同期歌詞（LRC）。FOUND のときだけ入る。 */
    final String raw;
    /**
     * 曲の途中までしかない歌詞（{@link Lrc#looksPartial}）。ほかに全部そろった歌詞が無いときだけ使う。
     */
    final boolean partial;
    /**
     * 途中までの歌詞を見つけたあと、通信できなくなって探しきれなかった。
     * このソースに全部そろった歌詞が無いとは言えないので、「調べ終えた」とは記録しない。
     */
    final boolean incomplete;

    private Lookup(Kind kind, String raw, boolean partial, boolean incomplete) {
        this.kind = kind;
        this.raw = raw;
        this.partial = partial;
        this.incomplete = incomplete;
    }

    static Lookup of(String raw) {
        return of(raw, false, false);
    }

    /** 途中までしかない歌詞。 */
    static Lookup partial(String raw) {
        return of(raw, true, false);
    }

    /** 途中までしかない歌詞。探している途中で通信できなくなった。 */
    static Lookup partialIncomplete(String raw) {
        return of(raw, true, true);
    }

    static Lookup of(String raw, boolean partial) {
        return of(raw, partial, false);
    }

    static Lookup of(String raw, boolean partial, boolean incomplete) {
        return raw == null || raw.trim().isEmpty()
                ? NOT_FOUND : new Lookup(Kind.FOUND, raw, partial, partial && incomplete);
    }
}
