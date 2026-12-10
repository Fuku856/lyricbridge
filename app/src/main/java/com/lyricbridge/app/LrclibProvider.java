package com.lyricbridge.app;

import java.util.List;

/** lrclib.net（有志が投稿する公開データベース）。 */
public final class LrclibProvider implements LyricsProvider {

    @Override
    public String id() {
        return LyricsSource.LRCLIB;
    }

    @Override
    public String fetch(String artist, String title, long durationSec) {
        return LyricsApi.fetch(artist, title, durationSec);
    }

    @Override
    public List<Candidate> search(String query) {
        return LyricsApi.search(query);
    }
}
