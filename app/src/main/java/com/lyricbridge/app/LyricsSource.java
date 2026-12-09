package com.lyricbridge.app;

/** 歌詞の取得元を表す ID。画面のバッジやキャッシュの .src ファイルで使う。 */
public final class LyricsSource {
    /** プレイヤーがメタデータで渡してきた歌詞 */
    public static final String PLAYER = "player";
    public static final String LRCLIB = Prefs.SOURCE_LRCLIB;
    public static final String LOCAL = Prefs.SOURCE_LOCAL;
    /** ユーザーが手動検索で選んだ歌詞 */
    public static final String MANUAL = "manual";
    /** v0.5 以前のキャッシュなど、取得元が記録されていないもの */
    public static final String CACHE = "cache";

    private LyricsSource() {
    }
}
