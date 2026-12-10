package com.lyricbridge.app;

/**
 * 1 つのソースで歌詞を探した結果。「無い」と「通信できず分からない」を区別する。
 * 無いことは覚えておき、分からないときは探し直すため。
 */
final class Lookup {

    enum Kind { FOUND, NOT_FOUND, ERROR }

    static final Lookup NOT_FOUND = new Lookup(Kind.NOT_FOUND, null);
    static final Lookup ERROR = new Lookup(Kind.ERROR, null);

    final Kind kind;
    /** 同期歌詞（LRC）。FOUND のときだけ入る。 */
    final String raw;

    private Lookup(Kind kind, String raw) {
        this.kind = kind;
        this.raw = raw;
    }

    static Lookup of(String raw) {
        return raw == null || raw.trim().isEmpty() ? NOT_FOUND : new Lookup(Kind.FOUND, raw);
    }
}
