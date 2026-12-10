package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.Test;

/** lrclib への問い合わせの流れ（通信は差し替え）。 */
public class LyricsApiTest {

    private static final String LRC = "[00:01.00]x";
    private static final LyricsApi.Reply MISS = new LyricsApi.Reply(404, "{}");
    private static final LyricsApi.Reply EMPTY = new LyricsApi.Reply(200, "[]");

    private final List<String> urls = new ArrayList<>();
    private final Deque<LyricsApi.Reply> replies = new ArrayDeque<>();

    /** 用意した応答を順に返す。なくなったら接続できないことにする。 */
    private LyricsApi.Reply http(String url) throws IOException {
        urls.add(URLDecoder.decode(url, "UTF-8"));
        if (replies.isEmpty()) {
            throw new IOException("offline");
        }
        return replies.poll();
    }

    private Lookup fetch(String artist, String title) {
        return LyricsApi.fetch(this::http, artist, title, 200, new FetchToken());
    }

    private static LyricsApi.Reply found(String track, String artist) {
        return new LyricsApi.Reply(200, "[{\"trackName\":\"" + track + "\",\"artistName\":\"" + artist
                + "\",\"duration\":201.0,\"instrumental\":false,\"syncedLyrics\":\"" + LRC + "\"}]");
    }

    @Test
    public void offlineIsAnErrorAndStopsAtOnce() {
        assertEquals(Lookup.Kind.ERROR, fetch("a", "t").kind);
        assertEquals(1, urls.size());
    }

    @Test
    public void serverTroubleIsAnError() {
        replies.add(MISS);
        replies.add(new LyricsApi.Reply(503, ""));
        assertEquals(Lookup.Kind.ERROR, fetch("a", "t").kind);
        replies.add(new LyricsApi.Reply(429, ""));
        assertEquals(Lookup.Kind.ERROR, fetch("a", "t").kind);
    }

    @Test
    public void missingEverywhereIsNotFound() {
        replies.add(MISS);
        replies.add(EMPTY);
        replies.add(EMPTY);
        replies.add(EMPTY);
        assertEquals(Lookup.Kind.NOT_FOUND, fetch("a", "t").kind);
        assertEquals(4, urls.size());
    }

    @Test
    public void instrumentalEndsTheSearch() {
        replies.add(new LyricsApi.Reply(200, "{\"instrumental\": true,\"syncedLyrics\":null}"));
        assertEquals(Lookup.Kind.NOT_FOUND, fetch("a", "t").kind);
        assertEquals(1, urls.size());
    }

    @Test
    public void searchesByCleanTitleAndMainArtist() {
        replies.add(MISS);
        replies.add(found("Song", "Ado"));
        Lookup l = fetch("Ado, 初音ミク", "Song (feat. X) - Remastered 2011");
        assertEquals(LRC, l.raw);
        assertTrue(urls.get(1), urls.get(1).endsWith("track_name=Song&artist_name=Ado"));
    }

    @Test
    public void cancelledSearchSendsNothingMore() {
        FetchToken token = new FetchToken();
        replies.add(MISS);
        replies.add(EMPTY);
        LyricsApi.fetch(url -> {
            token.cancel();
            return http(url);
        }, "a", "t", 200, token);
        assertEquals(1, urls.size());
    }
}
