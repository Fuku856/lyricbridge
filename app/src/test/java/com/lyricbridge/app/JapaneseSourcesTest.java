package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** プチリリ・KuGou・LyricsPlus・Unison の変換と照合のテスト（ネットワークなし、歌詞はダミー）。 */
public class JapaneseSourcesTest {

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    // ---- Match ----

    @Test
    public void exactTitleNeedsArtistOrDuration() {
        assertTrue(Match.score("夜に駆ける", "YOASOBI", 261_000, "夜に駆ける", "YOASOBI", 0) > 0);
        assertTrue(Match.score("夜に駆ける", "", 261_000, "夜に駆ける", "YOASOBI", 262_000) > 0);
        assertEquals(-1, Match.score("夜に駆ける", "", 0, "夜に駆ける", "YOASOBI", 0));
    }

    @Test
    public void differentArtistIsRejected() {
        assertEquals(-1, Match.score("Lemon", "米津玄師", 255_000, "Lemon", "Someone Else", 255_000));
    }

    @Test
    public void tvSizeLengthIsRejected() {
        assertEquals(-1, Match.score("イチジク煙", "ずっと真夜中でいいのに。", 235_000,
                "イチジク煙", "ずっと真夜中でいいのに。", 90_000));
    }

    @Test
    public void bracketNotesAndFullWidthAreIgnoredWhenLengthMatches() {
        // KuGou は曲名やアーティストに中国語の訳を括弧で付ける
        assertTrue(Match.score("イチジク煙", "ずっと真夜中でいいのに。", 235_000,
                "イチジク煙 (《躲在超市后门抽烟的两人》TV动画片头曲)", "ずっと真夜中でいいのに。 (永远是深夜有多好｡)", 235_000) > 0);
        // 括弧を外して一致したときは長さが必要
        assertEquals(-1, Match.score("イチジク煙", "ずっと真夜中でいいのに。", 0,
                "イチジク煙 (TV size)", "ずっと真夜中でいいのに。", 0));
        assertTrue(Match.score("ＫＩＤＳ", "Ｍｒｓ． ＧＲＥＥＮ ＡＰＰＬＥ", 0, "KIDS", "Mrs. GREEN APPLE", 0) > 0);
    }

    @Test
    public void featuredArtistsOverlap() {
        assertEquals(Arrays.asList("a", "b"), Match.artists("A feat. B"));
        assertEquals(Arrays.asList("初音ミク", "ハチ"), Match.artists("初音ミク・ハチ"));
        assertTrue(Match.score("Song", "A", 200_000, "Song", "A feat. B", 201_000) > 0);
        assertEquals("A", Match.primaryArtist("A feat. B"));
    }

    @Test
    public void closerDurationScoresHigher() {
        int far = Match.score("Song", "A", 200_000, "Song", "A", 212_000);
        int near = Match.score("Song", "A", 200_000, "Song", "A", 200_500);
        assertTrue(near > far);
    }

    // ---- Json ----

    @Test
    public void jsonParsesNestedValues() {
        Map<String, Object> m = Json.obj(Json.parse("{\"a\":[1,{\"b\":\"x\\u3042\"}],\"t\":true,\"n\":null,\"d\":-1.5e2}"));
        assertNotNull(m);
        assertEquals(1.0, (Double) Json.arr(m, "a").get(0), 0);
        assertEquals("xあ", Json.str(Json.obj(Json.arr(m, "a").get(1)), "b"));
        assertTrue(Json.bool(m, "t"));
        assertEquals(-150.0, Json.num(m, "d", 0), 0);
        assertNull(Json.parse("{\"a\":"));
    }

    // ---- XML ----

    private static final String WSY = "<wsy>"
            + "<line><linestring>一行目 です</linestring>"
            + "<word><starttime>1182</starttime><endtime>1400</endtime><wordstring>一行目</wordstring></word>"
            + "<word><starttime>1500</starttime><endtime>1800</endtime><wordstring> です</wordstring></word></line>"
            + "<line><linestring></linestring></line>"
            + "<line><linestring>二行目</linestring>"
            + "<word><starttime>63250</starttime><endtime>64000</endtime><wordstring>二行目</wordstring></word></line>"
            + "</wsy>";

    @Test
    public void wsyBecomesLineLrc() {
        assertEquals("[00:01.18]一行目 です\n[01:03.25]二行目\n", XmlLyrics.wsyToLrc(WSY));
    }

    @Test
    public void xmlWithDoctypeIsRefused() {
        assertNull(XmlLyrics.parse("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><wsy>&e;</wsy>"));
    }

    @Test
    public void ttmlUsesLineBeginAndSkipsBackgroundVocals() {
        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\">"
                + "<body><div>"
                + "<p begin=\"0:01.652\" end=\"0:04.4\"><span begin=\"0:01.652\">素晴らしき</span><span begin=\"0:02.49\">世界に</span>"
                + "<span ttm:role=\"x-bg\"><span begin=\"0:03\">(コーラス)</span></span></p>"
                + "<p begin=\"1:02.5\"><span>Hello</span> <span>world</span></p>"
                + "<p><span begin=\"75.25s\">秒の表記</span></p>"
                + "</div></body></tt>";
        assertEquals("[00:01.65]素晴らしき世界に\n[01:02.50]Hello world\n[01:15.25]秒の表記\n", XmlLyrics.ttmlToLrc(ttml));
    }

    @Test
    public void ttmlTimeFormats() {
        assertEquals(62_345, XmlLyrics.parseTime("1:02.345"));
        assertEquals(3_723_500, XmlLyrics.parseTime("1:02:03.5"));
        assertEquals(1_500, XmlLyrics.parseTime("1500ms"));
        assertEquals(-1, XmlLyrics.parseTime("abc"));
    }

    // ---- プチリリ ----

    private static String petitResponse(String... songs) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><response><songs>");
        for (String s : songs) {
            sb.append(s);
        }
        return sb.append("</songs></response>").toString();
    }

    private static String petitSong(String id, String title, String artist, long durMs, int type, String data) {
        return "<song><lyricsId>" + id + "</lyricsId><title>" + title + "</title><artist>" + artist
                + "</artist><album>Album</album><duration>" + durMs + "</duration><lyricsType>" + type
                + "</lyricsType><lyricsData>" + b64(data) + "</lyricsData></song>";
    }

    @Test
    public void petitParsesSongsAndDecodesWsy() {
        List<PetitLyricsProvider.Song> songs = PetitLyricsProvider.parseSongs(
                petitResponse(petitSong("123", "曲名", "歌手", 235_000, 3, WSY)));
        assertEquals(1, songs.size());
        PetitLyricsProvider.Song s = songs.get(0);
        assertEquals("123", s.lyricsId);
        assertEquals(235_000, s.durationMs);
        assertEquals("[00:01.18]一行目 です\n[01:03.25]二行目\n", PetitLyricsProvider.toLrc(s));
    }

    @Test
    public void petitPlainTextIsNotUsedForTheLockscreen() {
        PetitLyricsProvider.Song s = PetitLyricsProvider.parseSongs(
                petitResponse(petitSong("1", "曲名", "歌手", 0, 1, "一行目\n二行目"))).get(0);
        assertNull(PetitLyricsProvider.toLrc(s));
    }

    @Test
    public void petitPickRejectsTiesBetweenDifferentSongs() {
        List<PetitLyricsProvider.Song> songs = PetitLyricsProvider.parseSongs(petitResponse(
                petitSong("1", "Song", "A", 200_000, 3, WSY),
                petitSong("2", "Song", "A feat. B", 200_000, 3, WSY)));
        assertNull(PetitLyricsProvider.pick(songs, "Song", "A", 200_000));
        // 同じ曲の重複なら最初を採る
        List<PetitLyricsProvider.Song> dup = PetitLyricsProvider.parseSongs(petitResponse(
                petitSong("1", "Song", "A", 200_000, 3, WSY),
                petitSong("2", "Song", "A", 200_000, 3, WSY)));
        assertEquals("1", PetitLyricsProvider.pick(dup, "Song", "A", 200_000).lyricsId);
    }

    @Test
    public void petitWithoutClientIdDoesNothing() throws Exception {
        PetitLyricsProvider p = new PetitLyricsProvider("");
        assertEquals(Lookup.Kind.NOT_FOUND, p.fetch("A", "Song", 200, new FetchToken()).kind);
        assertTrue(p.search("Song").isEmpty());
    }

    // ---- KuGou ----

    @Test
    public void kugouDownloadStripsHeaderAndCredits() {
        String lrc = "[ti:曲名 (訳)]\n[ar:歌手]\n[offset:0]\n"
                + "[00:00.00]曲名 - 歌手 (訳)\n"
                + "[00:00.50]作词：誰か\n"
                + "[00:01.00]作曲：誰か\n"
                + "[00:05.00]一行目\n"
                + "[00:09.00]二行目：本文のコロン\n"
                + "[00:12.00]\n"
                + "[00:20.00]三行目\n";
        String out = KugouProvider.decodeDownload("{\"status\":200,\"content\":\"" + b64(lrc) + "\"}", "曲名", "歌手");
        assertNotNull(out);
        List<Lrc.Line> lines = Lrc.parse(out);
        assertEquals("一行目", lines.get(0).text);
        assertEquals(3, lines.size());
        assertTrue(out.contains("[00:12.00]\n")); // 空行（間奏）は残す
    }

    @Test
    public void headerWithTranslatedArtistAndCreditFragmentsAreRemoved() {
        String lrc = "[00:00.00]First Love - 宇多田光 (宇多田ヒカル)\n"
                + "[00:00.50]Strings Arrange：河野圭\n"
                + "[00:01.00]Recording Engineer : 誰か\n"
                + "[00:01.14]Naoki Itai(MUSIC FOR MUSIC)\n"
                + "[00:01.29]一行目\n"
                + "[00:05.00]二行目\n";
        List<Lrc.Line> lines = Lrc.parse(Lrc.stripCredits(lrc, "First Love", "宇多田ヒカル"));
        assertEquals(2, lines.size());
        assertEquals("一行目", lines.get(0).text);
    }

    @Test
    public void lyricLinesWithDashOrColonStay() {
        String lrc = "[00:01.00]Ah - yeah\n[00:03.00]Lemon：君\n[00:06.00]三行目\n";
        assertEquals(3, Lrc.parse(Lrc.stripCredits(lrc, "Lemon", "米津玄師")).size());
    }

    @Test
    public void kugouInstrumentalNoticeIsNotFound() {
        String lrc = "[00:00.00]纯音乐，请欣赏\n";
        assertNull(KugouProvider.decodeDownload("{\"content\":\"" + b64(lrc) + "\"}", "曲", "歌手"));
    }

    @Test
    public void kugouRanksSongsByMatch() {
        String body = "{\"data\":{\"info\":["
                + "{\"hash\":\"h1\",\"songname\":\"Song\",\"singername\":\"Other\",\"duration\":200},"
                + "{\"hash\":\"h2\",\"songname\":\"<em>Song</em>\",\"singername\":\"A\",\"duration\":210},"
                + "{\"hash\":\"h3\",\"songname\":\"Song\",\"singername\":\"A\",\"duration\":200}]}}";
        List<KugouProvider.Hit> ranked = KugouProvider.ranked(KugouProvider.parseSongs(body), "Song", "A", 200_000);
        assertEquals(2, ranked.size());
        assertEquals("h3", ranked.get(0).key);
        assertEquals("h2", ranked.get(1).key);
    }

    // ---- LyricsPlus ----

    @Test
    public void lyricsPlusLinesBecomeLrc() {
        String body = "{\"type\":\"Word\",\"lyrics\":["
                + "{\"time\":0,\"duration\":500,\"text\":\"曲名 - 歌手 (訳)\"},"
                + "{\"time\":1182,\"duration\":2560,\"text\":\"一行目\"},"
                + "{\"time\":3802,\"duration\":2110,\"text\":\"\",\"syllabus\":[{\"time\":3802,\"text\":\"二\"},{\"time\":4000,\"text\":\"行目\"}]}"
                + "]}";
        String lrc = LyricsPlusProvider.toLrc(Json.obj(Json.parse(body)), "曲名", "歌手");
        assertEquals("[00:01.18]一行目\n[00:03.80]二行目\n", lrc);
    }

    @Test
    public void lyricsPlusUnsyncedIsNull() {
        String body = "{\"type\":\"None\",\"lyrics\":[{\"time\":0,\"text\":\"a\"},{\"time\":0,\"text\":\"b\"}]}";
        assertNull(LyricsPlusProvider.toLrc(Json.obj(Json.parse(body)), "x", "y"));
    }

    // ---- Unison ----

    @Test
    public void unisonAddsCreditLineAndLinks() {
        String ttml = "<tt><body><div><p begin=\"0:01.000\"><span>一行目</span></p>"
                + "<p begin=\"0:05.000\"><span>二行目</span></p></div></body></tt>";
        String json = "{\"success\":true,\"data\":{\"videoId\":\"vid123\",\"song\":\"曲\",\"artist\":\"歌手\","
                + "\"format\":\"ttml\",\"syncType\":\"richsync\",\"lyrics\":\"" + ttml.replace("\"", "\\\"") + "\","
                + "\"submitter\":{\"keyId\":\"key9\",\"displayName\":\"Nan\"}}}";
        Map<String, Object> data = Json.obj(Json.obj(Json.parse(json)), "data");
        String lrc = UnisonProvider.toLrc(data);
        List<Lrc.Line> lines = Lrc.parse(lrc);
        assertEquals(3, lines.size());
        assertEquals("Lyrics from Unison · submitted by Nan", lines.get(2).text);
        assertEquals(9000, lines.get(2).timeMs);
        assertEquals("Nan", Lrc.tag(lrc, "by"));
        String[] links = UnisonProvider.creditLinks(lrc);
        assertEquals("https://unison.betterlyrics.org/song/vid123", links[0]);
        assertEquals("https://unison.betterlyrics.org/curator/key9", links[1]);
        assertNull(UnisonProvider.creditLinks("[00:01.00]other source"));
    }

    @Test
    public void unisonPlainIsNull() {
        Map<String, Object> data = Json.obj(Json.parse("{\"syncType\":\"plain\",\"format\":\"plain\",\"lyrics\":\"a\\nb\"}"));
        assertNull(UnisonProvider.toLrc(data));
    }

    // ---- 並び順の移行 ----

    @Test
    public void newSourcesAreInsertedBeforeLrclib() {
        assertEquals(Prefs.DEFAULT_SOURCE_ORDER, Prefs.mergeOrder(Arrays.asList("local", "lrclib"), Prefs.DEFAULT_SOURCE_ORDER));
        assertEquals(Arrays.asList("petitlyrics", "kugou", "lyricsplus", "unison", "lrclib", "local"),
                Prefs.mergeOrder(Arrays.asList("lrclib", "local"), Prefs.DEFAULT_SOURCE_ORDER));
        assertEquals(Prefs.DEFAULT_SOURCE_ORDER, Prefs.mergeOrder(Arrays.asList("", "bogus"), Prefs.DEFAULT_SOURCE_ORDER));
    }

    // ---- レビュー後の修正 ----

    @Test
    public void lyricsPlusNotFoundDoesNotTryOtherMirrors() {
        LyricsPlusProvider.lastGood = 0;
        java.util.List<String> asked = new java.util.ArrayList<>();
        String body = LyricsPlusProvider.getAny(url -> {
            asked.add(url);
            return url.startsWith(LyricsPlusProvider.HOSTS[0]) ? new Net.Reply(404, null) : new Net.Reply(-1, null);
        }, "/v2/lyrics/get?title=x");
        assertNull(body);
        assertEquals(1, asked.size());
    }

    @Test
    public void lyricsPlusFallsBackWhenMirrorIsDown() {
        LyricsPlusProvider.lastGood = 0;
        String body = LyricsPlusProvider.getAny(url -> url.startsWith(LyricsPlusProvider.HOSTS[0])
                ? new Net.Reply(530, null) : new Net.Reply(200, "{\"lyrics\":[]}"), "/v2/lyrics/get?title=x");
        assertEquals("{\"lyrics\":[]}", body);
        assertEquals(1, LyricsPlusProvider.lastGood);
        LyricsPlusProvider.lastGood = 0;
    }

    @Test
    public void lyricsPlusManualSearchNeedsArtistAndTitle() {
        assertEquals(Arrays.asList("YOASOBI", "怪物"), Arrays.asList(LyricsPlusProvider.splitQuery("YOASOBI - 怪物")));
        assertNull(LyricsPlusProvider.splitQuery("YOASOBI 怪物"));
        assertNull(LyricsPlusProvider.splitQuery(" - 怪物"));
    }

    @Test
    public void lyricsPlusManualSearchUsesThePlayingTrack() {
        LyricsProvider.Track playing = new LyricsProvider.Track("YOASOBI", "怪物", 205);
        // 検索語が「アーティスト 曲名」のままでも、再生中の曲のアーティストと曲名で探す
        assertEquals(Arrays.asList("YOASOBI", "怪物"),
                Arrays.asList(LyricsPlusProvider.searchTerms("YOASOBI 怪物", playing)));
        // アーティストが分からない曲は、検索語の形に頼る
        assertNull(LyricsPlusProvider.searchTerms("怪物", new LyricsProvider.Track("", "怪物", 205)));
        assertEquals(Arrays.asList("Ado", "うっせぇわ"),
                Arrays.asList(LyricsPlusProvider.searchTerms("Ado - うっせぇわ", null)));
    }

    @Test
    public void linesSharingATimestampAreKept() {
        String raw = "[00:12.00]一行目\n[00:12.00]First line\n[00:15.00]二行目\n[00:18.00]三行目";
        assertEquals(raw, Lrc.stripCredits(raw, "Song", "A"));
    }

    @Test
    public void unisonCreditStaysInsideTheTrack() {
        assertEquals(204_000L, UnisonProvider.creditTime(200_000, 0));
        assertEquals(204_000L, UnisonProvider.creditTime(200_000, 300_000));
        assertEquals(201_000L, UnisonProvider.creditTime(200_000, 202_500));
        // 最後の行が曲の終わりぎりぎりでも、行の後に出す
        assertEquals(200_500L, UnisonProvider.creditTime(200_000, 200_800));
    }

    // ---- アーティストの表記違い・手動検索 ----

    private static KugouProvider.Hit song(String title, String artist, long ms) {
        return new KugouProvider.Hit(title, artist, ms, "h" + title + artist + ms, null);
    }

    @Test
    public void kugouAcceptsTheSameSongUnderAnotherArtistName() {
        List<KugouProvider.Hit> ranked = KugouProvider.ranked(Arrays.asList(
                song("チェリー", "Spitz", 259_000),
                song("チェリー", "Spitz", 277_000),
                song("ロビンソン", "Spitz", 261_000)), "チェリー", "スピッツ", 260_000, true);
        assertEquals(1, ranked.size());
        assertEquals(259_000, ranked.get(0).durationMs);
        // 歌詞の検索（別名を許さない）では今までどおり採らない
        assertTrue(KugouProvider.ranked(Arrays.asList(song("チェリー", "Spitz", 259_000)),
                "チェリー", "スピッツ", 260_000).isEmpty());
    }

    @Test
    public void kugouAliasNeedsOneArtist() {
        // 長さの近い別の人のカバーが混ざるなら、どれが本人か分からないので採らない
        assertTrue(KugouProvider.ranked(Arrays.asList(
                song("マトリョシカ", "米津玄師", 198_000),
                song("マトリョシカ", "マヨエ", 200_000)), "マトリョシカ", "ハチ", 199_000, true).isEmpty());
        assertEquals(2, KugouProvider.ranked(Arrays.asList(
                song("マトリョシカ", "米津玄師", 198_000),
                song("マトリョシカ", "米津玄師、初音ミク、GUMI", 199_000)), "マトリョシカ", "ハチ", 199_000, true).size());
    }

    @Test
    public void kugouArtistMatchComesBeforeAlias() {
        List<KugouProvider.Hit> ranked = KugouProvider.ranked(Arrays.asList(
                song("Song", "Other", 200_000),
                song("Song", "A", 203_000)), "Song", "A", 200_000, true);
        assertEquals("A", ranked.get(0).artist);
        assertEquals(-1, Match.aliasScore("Song", 0, "Song", 200_000));
        assertEquals(-1, Match.aliasScore("Song", 200_000, "Song", 203_000));
    }

    @Test
    public void petitManualSearchUsesThePlayingTrack() {
        assertEquals(Arrays.asList("YOASOBI", "怪物"), Arrays.asList(
                PetitLyricsProvider.searchTerms("YOASOBI 怪物", new LyricsProvider.Track("YOASOBI", "怪物", 205))));
        assertEquals(Arrays.asList("Ado", "うっせぇわ"),
                Arrays.asList(PetitLyricsProvider.searchTerms("Ado - うっせぇわ", null)));
        assertEquals(Arrays.asList("", "うっせぇわ"),
                Arrays.asList(PetitLyricsProvider.searchTerms(" うっせぇわ ", null)));
    }

    // ---- ソースごとの検索方法 ----

    private static Map<String, Object> json(String s) {
        return Json.obj(Json.parse(s));
    }

    @Test
    public void lyricsPlusRejectsACoverChosenByLength() {
        Map<String, Object> cover = json("{\"processingTime\":{\"selectedSongMetadata\":"
                + "{\"title\":\"廻廻奇譚 (Cover)\",\"artist\":\"Roselia\",\"duration\":224}}}");
        assertFalse(LyricsPlusProvider.sameSong(cover, "廻廻奇譚", "Eve", 224_000));
        Map<String, Object> alias = json("{\"processingTime\":{\"selectedSongMetadata\":"
                + "{\"title\":\"チェリー\",\"artist\":\"Spitz\",\"duration\":259}}}");
        assertTrue(LyricsPlusProvider.sameSong(alias, "チェリー", "スピッツ", 260_000));
        assertTrue(LyricsPlusProvider.sameSong(json("{\"lyrics\":[]}"), "x", "y", 0));
    }

    @Test
    public void unisonMatchesAnotherSpellingOfTheArtist() {
        Map<String, Object> item = json("{\"song\":\"Pretender\",\"artist\":\"Official Hige Dandism\",\"duration\":327}");
        assertTrue(UnisonProvider.pickScore(item, "Pretender", "Official髭男dism", 326_000) >= 0);
        // 長さが分からなければ、アーティスト違いは採らない
        assertEquals(-1, UnisonProvider.pickScore(item, "Pretender", "Official髭男dism", 0));
        Map<String, Object> other = json("{\"song\":\"Sad\",\"artist\":\"Lemon Demon\",\"duration\":200}");
        assertEquals(-1, UnisonProvider.pickScore(other, "Lemon", "米津玄師", 256_000));
    }

    @Test
    public void petitStatusIsReadAndRefusalsAreRemembered() {
        String ok = "<?xml version='1.0' encoding='UTF-8' ?><response><status>00000000</status><songs></songs></response>";
        String bad = "<?xml version='1.0' encoding='UTF-8' ?><response><status>8170f003</status></response>";
        String none = "<?xml version='1.0' encoding='UTF-8' ?><response><status>8150f001</status></response>";
        String other = "<response><status> 81990000 </status></response>";
        assertEquals("00000000", PetitLyricsProvider.status(ok));
        assertEquals("81990000", PetitLyricsProvider.status(other));
        assertNull(PetitLyricsProvider.status(null));
        assertNull(PetitLyricsProvider.status("<response></response>"));

        Net.begin(null);
        try {
            assertTrue(PetitLyricsProvider.refused(bad));
            assertTrue(Net.failed()); // ID を拒否されたら「見つからない」ではなく ERROR
            assertEquals("8170f003", PetitLyricsProvider.lastError());
            assertTrue(PetitLyricsProvider.isIdError(PetitLyricsProvider.lastError()));
        } finally {
            Net.end();
        }
        Net.begin(null);
        try {
            assertTrue(PetitLyricsProvider.refused(none));
            assertTrue(PetitLyricsProvider.isIdError(PetitLyricsProvider.lastError()));
            assertTrue(PetitLyricsProvider.refused(other));
            assertFalse(PetitLyricsProvider.isIdError(PetitLyricsProvider.lastError()));
        } finally {
            Net.end();
        }
        Net.begin(null);
        try {
            assertFalse(PetitLyricsProvider.refused(null)); // 通信の失敗は Net が扱う
            assertFalse(PetitLyricsProvider.refused(ok));
            assertNull(PetitLyricsProvider.lastError()); // 成功したら表示を戻す
            assertFalse(Net.failed());
        } finally {
            Net.end();
        }
    }
}
