package com.lyricbridge.app;

import java.util.List;

/** 歌詞の取得元。どちらのメソッドもネットワークやファイルを読むのでバックグラウンドで呼ぶ。 */
public interface LyricsProvider {

    /** {@link LyricsSource} の定数。 */
    String id();

    /** 再生中の曲に合う同期歌詞（LRC）。見つからなければ null。 */
    String fetch(String artist, String title, long durationSec);

    /** 手動検索。 */
    List<Candidate> search(String query);
}
