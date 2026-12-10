package com.lyricbridge.app;

/** 手動検索の結果 1 件。 */
public final class Candidate {
    public final String source;
    public final String trackName;
    public final String artistName;
    public final String albumName;
    /** 不明なら 0 */
    public final long durationSec;
    /** タイムタグ付きの歌詞。無ければ null（ロック画面には使えない） */
    public final String syncedLyrics;
    /** タイムタグなしの歌詞。プレビュー用 */
    public final String plainLyrics;

    public Candidate(String source, String trackName, String artistName, String albumName,
                     long durationSec, String syncedLyrics, String plainLyrics) {
        this.source = source;
        this.trackName = trackName == null ? "" : trackName;
        this.artistName = artistName == null ? "" : artistName;
        this.albumName = albumName == null ? "" : albumName;
        this.durationSec = durationSec;
        this.syncedLyrics = syncedLyrics == null || syncedLyrics.trim().isEmpty() ? null : syncedLyrics;
        this.plainLyrics = plainLyrics == null || plainLyrics.trim().isEmpty() ? null : plainLyrics;
    }

    public boolean isSynced() {
        return syncedLyrics != null;
    }
}
