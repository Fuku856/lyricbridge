package com.lyricbridge.app;

import java.io.IOException;
import java.util.List;

/** 歌詞の取得元。どちらのメソッドもネットワークやファイルを読むのでバックグラウンドで呼ぶ。 */
public interface LyricsProvider {

    /** {@link LyricsSource} の定数。 */
    String id();

    /** 再生中の曲に合う同期歌詞（LRC）を探す。 */
    Lookup fetch(String artist, String title, long durationSec, FetchToken token);

    /** 手動検索。 */
    List<Candidate> search(String query) throws IOException;

    /**
     * 手動検索。検索語が再生中の曲そのままのときは track にその曲が入る（違えば null）。
     * 曲名とアーティストを分けて渡す必要があるソースだけが使う。
     */
    default List<Candidate> search(String query, Track track) throws IOException {
        return search(query);
    }

    /** 再生中の曲（プレイヤーが教えてくれたアーティストと曲名）。 */
    final class Track {
        public final String artist;
        public final String title;
        public final long durationSec;

        public Track(String artist, String title, long durationSec) {
            this.artist = artist == null ? "" : artist.trim();
            this.title = title == null ? "" : title.trim();
            this.durationSec = Math.max(0L, durationSec);
        }
    }
}
