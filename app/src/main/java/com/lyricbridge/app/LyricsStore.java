package com.lyricbridge.app;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 歌詞のディスク保存。
 *
 * - files/lyrics/        自動キャッシュ（id.lrc と取得元の id.src）。v0.5 と同じファイル名。
 *                        id.miss は「どのネットワークのソースにも無かった」の記録で、数日だけ有効。
 *                        中身は調べたソースの一覧で、ソースが変われば無効になる。
 *                        id.partial は「途中までの歌詞しか無かった」の記録で、中身と期限は id.miss と同じ
 * - files/lyrics_manual/ 手動で選んだ歌詞（id.lrc）と「歌詞なし」指定（id.none）。
 *                        自動キャッシュを消しても残る
 *
 * どちらのフォルダにも、一覧に曲名を出すための id.meta（アーティスト・曲名・秒数の 3 行）を置く。
 * ID は曲名のハッシュで元に戻せないため。id.meta が無い古い歌詞は、LRC の [ti:] [ar:] から名前を探す。
 */
public final class LyricsStore {

    private static final String TAG = "LyricBridge";
    /** 見つからなかった曲を問い合わせ直すまでの期間。lrclib は日々増えるので長くしすぎない。 */
    static final long MISS_TTL_MS = 3 * 24 * 60 * 60 * 1000L;

    /** 読み出し結果。disabled のときは raw が null。 */
    public static final class Entry {
        public final String raw;
        public final String source;
        public final boolean disabled;

        Entry(String raw, String source, boolean disabled) {
            this.raw = raw;
            this.source = source;
            this.disabled = disabled;
        }
    }

    /** 件数とバイト数。 */
    public static final class Stats {
        public final int count;
        public final long bytes;

        Stats(int count, long bytes) {
            this.count = count;
            this.bytes = bytes;
        }
    }

    /** 一覧に出す曲名。 */
    public static final class Track {
        public final String artist;
        public final String title;
        public final long durSec;

        public Track(String artist, String title, long durSec) {
            this.artist = artist == null ? "" : artist;
            this.title = title == null ? "" : title;
            this.durSec = durSec;
        }
    }

    /** 一覧の 1 行。 */
    public static final class Item {
        public final String id;
        /** 曲名。分からなければ空。 */
        public final String artist;
        public final String title;
        /** 0 なら不明。 */
        public final long durSec;
        public final String source;
        public final long savedAtMs;
        public final long bytes;
        /** 「歌詞なし」の指定（手動のみ）。 */
        public final boolean disabled;
        /** 途中までの歌詞として保存したもの（自動のみ）。 */
        public final boolean partial;

        Item(String id, Track track, String source, long savedAtMs, long bytes, boolean disabled, boolean partial) {
            this.id = id;
            this.artist = track.artist;
            this.title = track.title;
            this.durSec = track.durSec;
            this.source = source;
            this.savedAtMs = savedAtMs;
            this.bytes = bytes;
            this.disabled = disabled;
            this.partial = partial;
        }
    }

    private final File cacheDir;
    private final File manualDir;

    public LyricsStore(Context ctx) {
        this(ctx.getApplicationContext().getFilesDir());
    }

    LyricsStore(File base) {
        cacheDir = new File(base, "lyrics");
        manualDir = new File(base, "lyrics_manual");
    }

    /** 曲の ID。v0.5 のキャッシュファイル名と同じ式なので既存キャッシュをそのまま使える。 */
    public static String trackId(String artist, String title, long durSec) {
        String key = "v5|" + (artist == null ? "" : artist) + "|" + (title == null ? "" : title)
                + "|" + durSec;
        return Integer.toHexString(key.hashCode());
    }

    // ---- 手動指定 ----

    public boolean hasManual(String id) {
        return new File(manualDir, id + ".lrc").exists() || new File(manualDir, id + ".none").exists();
    }

    public Entry readManual(String id) {
        if (new File(manualDir, id + ".none").exists()) {
            return new Entry(null, LyricsSource.MANUAL, true);
        }
        String raw = read(new File(manualDir, id + ".lrc"));
        return raw == null ? null : new Entry(raw, LyricsSource.MANUAL, false);
    }

    public void writeManual(String id, String raw) {
        writeManual(id, raw, null);
    }

    /** @param track 一覧に出す曲名。null なら残さない */
    public void writeManual(String id, String raw, Track track) {
        new File(manualDir, id + ".none").delete();
        write(new File(manualDir, id + ".lrc"), raw);
        writeMeta(manualDir, id, track);
    }

    public void markNoLyrics(String id) {
        markNoLyrics(id, null);
    }

    public void markNoLyrics(String id, Track track) {
        new File(manualDir, id + ".lrc").delete();
        write(new File(manualDir, id + ".none"), "");
        writeMeta(manualDir, id, track);
    }

    public void clearManual(String id) {
        new File(manualDir, id + ".lrc").delete();
        new File(manualDir, id + ".none").delete();
        new File(manualDir, id + ".meta").delete();
    }

    // ---- 自動キャッシュ ----

    public Entry readCache(String id) {
        String raw = read(new File(cacheDir, id + ".lrc"));
        if (raw == null) {
            return null;
        }
        String src = read(new File(cacheDir, id + ".src"));
        return new Entry(raw, src == null ? LyricsSource.CACHE : src.trim(), false);
    }

    /** 1 曲分の自動キャッシュを消す（手動指定を解除して探し直すとき）。 */
    public void clearCache(String id) {
        new File(cacheDir, id + ".lrc").delete();
        new File(cacheDir, id + ".src").delete();
        new File(cacheDir, id + ".miss").delete();
        new File(cacheDir, id + ".partial").delete();
        new File(cacheDir, id + ".meta").delete();
    }

    /** 最近調べて無かった曲か（どのソースで調べたかは問わない）。 */
    public boolean hasMiss(String id) {
        long at = new File(cacheDir, id + ".miss").lastModified();
        long age = System.currentTimeMillis() - at;
        return at > 0 && age >= 0 && age < MISS_TTL_MS;
    }

    /**
     * 同じソースの組み合わせで、最近調べて無かった曲か。
     * ソースを有効にしたり、プチリリが使えるようになったりしたら調べ直す。
     */
    public boolean hasMiss(String id, String sources) {
        if (!hasMiss(id)) {
            return false;
        }
        String saved = read(new File(cacheDir, id + ".miss"));
        return saved != null && saved.trim().equals(sources);
    }

    public void markMiss(String id) {
        markMiss(id, "");
    }

    /** @param sources 調べたソース（{@link LyricsRepository} が作る） */
    public void markMiss(String id, String sources) {
        write(new File(cacheDir, id + ".miss"), sources);
    }

    public void writeCache(String id, String raw, String source) {
        writeCache(id, raw, source, null);
    }

    /** @param track 一覧に出す曲名。null なら残さない */
    public void writeCache(String id, String raw, String source, Track track) {
        write(new File(cacheDir, id + ".lrc"), raw);
        write(new File(cacheDir, id + ".src"), source);
        writeMeta(cacheDir, id, track);
        new File(cacheDir, id + ".miss").delete();
        new File(cacheDir, id + ".partial").delete();
    }

    /**
     * 途中までしかない歌詞を保存する（ほかに全部そろった歌詞が無かったとき）。
     * id.partial に調べたソースの一覧を残し、{@link #MISS_TTL_MS} たつかソースが変われば探し直す。
     */
    public void writePartialCache(String id, String raw, String source, String sources) {
        writePartialCache(id, raw, source, sources, null);
    }

    public void writePartialCache(String id, String raw, String source, String sources, Track track) {
        writeCache(id, raw, source, track);
        write(new File(cacheDir, id + ".partial"), sources);
    }

    /** 保存済みの歌詞が、途中までしかないとして保存したものか。 */
    public boolean isPartial(String id) {
        return new File(cacheDir, id + ".partial").exists();
    }

    /** 途中までの歌詞を、同じソースの組み合わせで最近調べ直したか。 */
    public boolean partialChecked(String id, String sources) {
        File f = new File(cacheDir, id + ".partial");
        long at = f.lastModified();
        long age = System.currentTimeMillis() - at;
        if (at <= 0 || age < 0 || age >= MISS_TTL_MS) {
            return false;
        }
        String saved = read(f);
        return saved != null && saved.trim().equals(sources);
    }

    // ---- 管理 ----

    /**
     * 曲名を残す前に保存した歌詞に、曲名を書き足す（再生されたときに呼ぶ）。
     * 既に曲名があれば何もしない。
     */
    public void backfillTrack(String id, Track track) {
        if (new File(cacheDir, id + ".lrc").exists() && !new File(cacheDir, id + ".meta").exists()) {
            writeMeta(cacheDir, id, track);
        }
        if ((new File(manualDir, id + ".lrc").exists() || new File(manualDir, id + ".none").exists())
                && !new File(manualDir, id + ".meta").exists()) {
            writeMeta(manualDir, id, track);
        }
    }

    public Stats cacheStats() {
        return stats(cacheDir, ".lrc");
    }

    public Stats manualStats() {
        Stats a = stats(manualDir, ".lrc");
        Stats b = stats(manualDir, ".none");
        return new Stats(a.count + b.count, a.bytes + b.bytes);
    }

    /** 自動で保存した歌詞の一覧。新しい順。ファイルを読むのでバックグラウンドで呼ぶ。 */
    public List<Item> listCache() {
        List<Item> out = new ArrayList<>();
        for (String id : ids(cacheDir, ".lrc")) {
            File lrc = new File(cacheDir, id + ".lrc");
            String src = read(new File(cacheDir, id + ".src"));
            out.add(new Item(id, track(cacheDir, id, lrc), src == null ? LyricsSource.CACHE : src.trim(),
                    lrc.lastModified(), lrc.length(), false, isPartial(id)));
        }
        return sorted(out);
    }

    /** 手動で選んだ歌詞と「歌詞なし」の指定の一覧。新しい順。 */
    public List<Item> listManual() {
        List<Item> out = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>(ids(manualDir, ".lrc"));
        ids.addAll(ids(manualDir, ".none"));
        for (String id : ids) {
            File none = new File(manualDir, id + ".none");
            boolean disabled = none.exists();
            File f = disabled ? none : new File(manualDir, id + ".lrc");
            out.add(new Item(id, track(manualDir, id, disabled ? null : f), LyricsSource.MANUAL,
                    f.lastModified(), disabled ? 0 : f.length(), disabled, false));
        }
        return sorted(out);
    }

    public void clearAllCache() {
        deleteChildren(cacheDir);
    }

    public void clearAllManual() {
        deleteChildren(manualDir);
    }

    private static void writeMeta(File dir, String id, Track track) {
        if (track == null) {
            return;
        }
        write(new File(dir, id + ".meta"),
                oneLine(track.artist) + "\n" + oneLine(track.title) + "\n" + Math.max(0, track.durSec));
    }

    private static String oneLine(String s) {
        return s.replace('\r', ' ').replace('\n', ' ');
    }

    /** id.meta の曲名。無ければ LRC のタグから。どちらも無ければ空の曲名。 */
    private static Track track(File dir, String id, File lrc) {
        String meta = read(new File(dir, id + ".meta"));
        if (meta != null) {
            String[] p = meta.split("\n", -1);
            long dur = 0;
            if (p.length > 2) {
                try {
                    dur = Long.parseLong(p[2].trim());
                } catch (NumberFormatException ignored) {
                    // 秒数だけ読めなくても名前は使う
                }
            }
            return new Track(p[0], p.length > 1 ? p[1] : "", dur);
        }
        String raw = lrc == null ? null : read(lrc);
        String title = Lrc.tag(raw, "ti");
        String artist = Lrc.tag(raw, "ar");
        return new Track(artist, title, 0);
    }

    private static List<String> ids(File dir, String suffix) {
        List<String> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.endsWith(suffix)) {
                    out.add(n.substring(0, n.length() - suffix.length()));
                }
            }
        }
        return out;
    }

    private static List<Item> sorted(List<Item> items) {
        Collections.sort(items, (a, b) -> Long.compare(b.savedAtMs, a.savedAtMs));
        return items;
    }

    private static Stats stats(File dir, String suffix) {
        File[] files = dir.listFiles();
        int n = 0;
        long bytes = 0;
        if (files != null) {
            for (File f : files) {
                if (f.getName().endsWith(suffix)) {
                    n++;
                }
                bytes += f.length();
            }
        }
        return new Stats(n, suffix.equals(".none") ? 0 : bytes);
    }

    private static void deleteChildren(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
    }

    private static String read(File f) {
        try {
            if (!f.exists()) {
                return null;
            }
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0;
                while (off < b.length) {
                    int r = in.read(b, off, b.length - off);
                    if (r < 0) {
                        break;
                    }
                    off += r;
                }
            }
            String s = new String(b, StandardCharsets.UTF_8);
            return f.getName().endsWith(".none") || !s.trim().isEmpty() ? s : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void write(File f, String s) {
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            // 途中で落ちても書きかけが残らないよう、別名で書いてから置き換える
            File tmp = File.createTempFile("lyrics", ".tmp", dir);
            try {
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
                }
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } finally {
                tmp.delete();
            }
        } catch (Throwable t) {
            Log.w(TAG, "store write failed: " + f.getName(), t);
        }
    }
}
