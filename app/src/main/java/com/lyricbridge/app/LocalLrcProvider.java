package com.lyricbridge.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 端末内の .lrc ファイル。ユーザーが選んだフォルダ（SAF のツリー URI）を走査し、
 * ファイル名と LRC タグ [ar:] [ti:] [length:] で曲と照合する。
 *
 * 索引は files/local_index.tsv に保存し、プロセス内で共有する（サービスと画面の両方が使う）。
 */
public final class LocalLrcProvider implements LyricsProvider {

    private static final String TAG = "LyricBridge";
    private static final String INDEX_FILE = "local_index.tsv";
    private static final int MAX_FILES = 5000;
    private static final int HEAD_BYTES = 4096;
    private static final int MAX_SEARCH_RESULTS = 30;

    /** 索引の 1 件。 */
    static final class Entry {
        final String uri;
        final String fileName;
        String artist;
        String title;
        long lengthSec;

        Entry(String uri, String fileName, String artist, String title, long lengthSec) {
            this.uri = uri;
            this.fileName = fileName;
            this.artist = artist;
            this.title = title;
            this.lengthSec = lengthSec;
        }
    }

    private static final Pattern TAG_AR = Pattern.compile("\\[ar:([^\\]]*)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_TI = Pattern.compile("\\[ti:([^\\]]*)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_LEN =
            Pattern.compile("\\[length:\\s*(\\d{1,3}):(\\d{1,2})(?:\\.\\d+)?\\s*\\]", Pattern.CASE_INSENSITIVE);

    private static volatile List<Entry> index;

    private final Context ctx;

    public LocalLrcProvider(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    @Override
    public String id() {
        return LyricsSource.LOCAL;
    }

    @Override
    public Lookup fetch(String artist, String title, long durationSec, FetchToken token) {
        Entry best = null;
        long bestDiff = Long.MAX_VALUE;
        for (Entry e : entries(ctx)) {
            if (!matches(e, artist, title, durationSec)) {
                continue;
            }
            long diff = durationSec > 0 && e.lengthSec > 0 ? Math.abs(e.lengthSec - durationSec) : 1000;
            if (best == null || diff < bestDiff) {
                best = e;
                bestDiff = diff;
            }
        }
        if (best == null) {
            return Lookup.NOT_FOUND;
        }
        String raw = readText(ctx.getContentResolver(), Uri.parse(best.uri), -1);
        return Lrc.parse(raw).isEmpty() ? Lookup.NOT_FOUND : Lookup.of(raw);
    }

    @Override
    public List<Candidate> search(String query) {
        List<Candidate> out = new ArrayList<>();
        ContentResolver cr = ctx.getContentResolver();
        for (Entry e : entries(ctx)) {
            if (out.size() >= MAX_SEARCH_RESULTS) {
                break;
            }
            if (!matchesQuery(e, query)) {
                continue;
            }
            String raw = readText(cr, Uri.parse(e.uri), -1);
            if (raw == null) {
                continue;
            }
            boolean synced = !Lrc.parse(raw).isEmpty();
            out.add(new Candidate(LyricsSource.LOCAL, e.title, e.artist, e.fileName, e.lengthSec,
                    synced ? raw : null, synced ? null : raw));
        }
        return out;
    }

    // ---- 照合（テスト対象） ----

    /** "Artist - Title.lrc" / "Title.lrc" を分解する。 */
    static Entry fromFileName(String uri, String fileName) {
        String base = fileName;
        int dot = base.toLowerCase().lastIndexOf(".lrc");
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        base = base.trim();
        int sep = base.indexOf(" - ");
        if (sep > 0) {
            return new Entry(uri, fileName, base.substring(0, sep).trim(), base.substring(sep + 3).trim(), 0);
        }
        return new Entry(uri, fileName, "", base, 0);
    }

    /** ファイル先頭のタグがあれば、ファイル名より優先する。 */
    static void applyTags(Entry e, String head) {
        if (head == null) {
            return;
        }
        Matcher m = TAG_AR.matcher(head);
        if (m.find() && !m.group(1).trim().isEmpty()) {
            e.artist = m.group(1).trim();
        }
        m = TAG_TI.matcher(head);
        if (m.find() && !m.group(1).trim().isEmpty()) {
            e.title = m.group(1).trim();
        }
        m = TAG_LEN.matcher(head);
        if (m.find()) {
            e.lengthSec = Long.parseLong(m.group(1)) * 60L + Long.parseLong(m.group(2));
        }
    }

    /** 曲名が一致し、アーティストと長さは分かる範囲で一致すること。 */
    static boolean matches(Entry e, String artist, String title, long durationSec) {
        if (!TrackNames.titleMatches(e.title, title)) {
            return false;
        }
        boolean artistKnown = !e.artist.isEmpty() && artist != null && !artist.isEmpty();
        if (artistKnown && !TrackNames.artistMatches(e.artist, artist)) {
            return false;
        }
        if (durationSec > 0 && e.lengthSec > 0) {
            return Math.abs(e.lengthSec - durationSec) <= 5;
        }
        // 曲名しか手がかりがないとき、「Love.lrc」を「Love Story」に当てない
        return artistKnown || TrackNames.sameTitle(e.title, title);
    }

    /** 検索語をスペースで区切り、すべてがアーティスト・曲名・ファイル名のどこかに含まれること。 */
    static boolean matchesQuery(Entry e, String query) {
        if (query == null || query.trim().isEmpty()) {
            return false;
        }
        String hay = TrackNames.norm(e.artist + " " + e.title + " " + e.fileName);
        for (String word : query.trim().split("\\s+")) {
            String w = TrackNames.norm(word);
            if (!w.isEmpty() && !hay.contains(w)) {
                return false;
            }
        }
        return true;
    }

    // ---- 索引 ----

    /** 索引の件数（設定画面用）。 */
    public static int indexSize(Context ctx) {
        return entries(ctx).size();
    }

    private static List<Entry> entries(Context ctx) {
        List<Entry> cur = index;
        if (cur != null) {
            return cur;
        }
        synchronized (LocalLrcProvider.class) {
            if (index == null) {
                List<Entry> loaded = loadIndex(ctx);
                if (loaded == null && Prefs.localTreeUri(ctx) != null) {
                    loaded = scan(ctx);
                }
                index = loaded == null ? Collections.<Entry>emptyList() : loaded;
            }
            return index;
        }
    }

    /** フォルダを走査し直す。数百ファイルで数秒かかるのでバックグラウンドで呼ぶ。 */
    public static synchronized int rescan(Context ctx) {
        List<Entry> list = Prefs.localTreeUri(ctx) == null ? new ArrayList<Entry>() : scan(ctx);
        index = list;
        return list.size();
    }

    /** フォルダ指定の解除。 */
    public static synchronized void clear(Context ctx) {
        index = Collections.emptyList();
        new File(ctx.getFilesDir(), INDEX_FILE).delete();
    }

    private static List<Entry> scan(Context ctx) {
        List<Entry> out = new ArrayList<>();
        String treeStr = Prefs.localTreeUri(ctx);
        if (treeStr == null) {
            return out;
        }
        ContentResolver cr = ctx.getContentResolver();
        try {
            Uri tree = Uri.parse(treeStr);
            Deque<String> dirs = new ArrayDeque<>();
            dirs.push(DocumentsContract.getTreeDocumentId(tree));
            String[] cols = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
            };
            while (!dirs.isEmpty() && out.size() < MAX_FILES) {
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirs.pop());
                try (Cursor c = cr.query(children, cols, null, null, null)) {
                    if (c == null) {
                        continue;
                    }
                    while (c.moveToNext() && out.size() < MAX_FILES) {
                        String docId = c.getString(0);
                        String name = c.getString(1);
                        String mime = c.getString(2);
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            dirs.push(docId);
                        } else if (name != null && name.toLowerCase().endsWith(".lrc")) {
                            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
                            Entry e = fromFileName(doc.toString(), name);
                            applyTags(e, readText(cr, doc, HEAD_BYTES));
                            out.add(e);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "local scan failed", t);
        }
        saveIndex(ctx, out);
        Log.i(TAG, "local scan: " + out.size() + " files");
        return out;
    }

    private static List<Entry> loadIndex(Context ctx) {
        File f = new File(ctx.getFilesDir(), INDEX_FILE);
        if (!f.exists()) {
            return null;
        }
        List<Entry> out = new ArrayList<>();
        try (FileInputStream in = new FileInputStream(f)) {
            String all = new String(readAll(in, -1), StandardCharsets.UTF_8);
            for (String row : all.split("\n")) {
                String[] p = row.split("\t", -1);
                if (p.length < 5) {
                    continue;
                }
                long len = 0;
                try {
                    len = Long.parseLong(p[3]);
                } catch (NumberFormatException ignored) {
                }
                out.add(new Entry(p[0], p[4], p[1], p[2], len));
            }
        } catch (Throwable t) {
            return null;
        }
        return out;
    }

    private static void saveIndex(Context ctx, List<Entry> list) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : list) {
            sb.append(clean(e.uri)).append('\t').append(clean(e.artist)).append('\t')
                    .append(clean(e.title)).append('\t').append(e.lengthSec).append('\t')
                    .append(clean(e.fileName)).append('\n');
        }
        try (FileOutputStream out = new FileOutputStream(new File(ctx.getFilesDir(), INDEX_FILE))) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.w(TAG, "local index save failed", t);
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    // ---- 読み込み ----

    /** UTF-8 で読めなければ Shift_JIS（日本の古い LRC に多い）として読む。 */
    private static String readText(ContentResolver cr, Uri uri, int limit) {
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            byte[] b = readAll(in, limit);
            return decode(b, limit > 0 && b.length >= limit);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * @param truncated 先頭だけ読んだ場合 true。末尾で切れた UTF-8 の文字を捨ててから判定する
     *                  （そうしないと UTF-8 のファイルを Shift_JIS と誤判定する）
     */
    static String decode(byte[] b, boolean truncated) {
        int start = b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF
                ? 3 : 0;
        int end = truncated ? utf8SafeEnd(b) : b.length;
        if (end < start) {
            end = start;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b, start, end - start)).toString();
        } catch (CharacterCodingException e) {
            try {
                return Charset.forName("windows-31j")
                        .decode(ByteBuffer.wrap(b, start, b.length - start)).toString();
            } catch (Throwable t) {
                return new String(b, start, b.length - start, StandardCharsets.UTF_8);
            }
        }
    }

    /** 末尾の書きかけの UTF-8 シーケンスを除いた長さ。 */
    static int utf8SafeEnd(byte[] b) {
        int n = b.length;
        for (int back = 1; back <= 3 && n - back >= 0; back++) {
            int c = b[n - back] & 0xff;
            if ((c & 0xC0) == 0x80) {
                continue; // 継続バイト
            }
            int need = c >= 0xF0 ? 4 : c >= 0xE0 ? 3 : c >= 0xC0 ? 2 : 1;
            return need > back ? n - back : n;
        }
        return n;
    }

    private static byte[] readAll(InputStream in, int limit) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (limit > 0 && bos.size() >= limit) {
                break;
            }
        }
        return bos.toByteArray();
    }
}
