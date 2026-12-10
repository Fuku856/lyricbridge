package com.lyricbridge.app;

import java.io.IOException;
import java.util.List;

/** lrclib.net（有志が投稿する公開データベース）。 */
final class LrclibProvider implements LyricsProvider {

    @Override
    public String id() {
        return LyricsSource.LRCLIB;
    }

    @Override
    public Lookup fetch(String artist, String title, long durationSec, FetchToken token) {
        return LyricsApi.fetch(artist, title, durationSec, token);
    }

    @Override
    public List<Candidate> search(String query) throws IOException {
        return LyricsApi.search(query);
    }
}
