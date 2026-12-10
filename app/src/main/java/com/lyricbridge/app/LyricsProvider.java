package com.lyricbridge.app;

import java.io.IOException;
import java.util.List;

/** 歌詞の取得元。どちらのメソッドもネットワークやファイルを読むのでバックグラウンドで呼ぶ。 */
interface LyricsProvider {

    /** {@link LyricsSource} の定数。 */
    String id();

    /** 再生中の曲に合う同期歌詞（LRC）を探す。 */
    Lookup fetch(String artist, String title, long durationSec, FetchToken token);

    /** 手動検索。 */
    List<Candidate> search(String query) throws IOException;
}
