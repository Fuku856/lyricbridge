package com.lyricbridge.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.util.Log;

import java.util.List;

/**
 * Слушает активные MediaSession любых плееров (Tidal, Spotify, локальные, стриминги)
 * и показывает текущую строку текста в уведомлении на экране блокировки.
 */
public class MediaListener extends NotificationListenerService
        implements MediaSessionManager.OnActiveSessionsChangedListener {

    private static final String TAG = "LyricBridge";
    /** true, когда служба реально подключена системой (для статуса в UI). */
    public static volatile boolean connected;
    private static final String CHANNEL_ID = "lyrics";
    private static final int NOTIF_ID = 42;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private MediaSessionManager sessionManager;
    private MediaController controller;

    /** Прокси-сессия: публикует наш текст в том же формате, что QQ Music (ucar.*). */
    private MediaSession proxy;
    private volatile String lrcRaw;
    private volatile String artUri = "";
    private volatile android.graphics.Bitmap artBitmap;
    private volatile String artLoadedFor = "";
    private volatile long durMs;
    private android.media.AudioTrack silentTrack;
    private volatile boolean silentRunning;
    private android.media.AudioManager audioManager;
    private boolean proxyPublished;
    private String lastMetaSig = "";
    private int lastPushState = -1;
    private long lastPushPos = -1;
    private volatile boolean forcePush;
    private int idleTicks;
    /** Счётчик смены обложки: без него sig не менялся при новой картинке того же трека. */
    private int artSeq;
    /** Удерживаем позицию после seek, пока плеер не догонит. */
    private volatile long seekPos = -1;
    private volatile long seekUntil;

    private volatile List<Lrc.Line> lines;
    private volatile String trackKey = "";
    private volatile String title = "";
    private volatile String artist = "";
    private volatile String status = "";
    private volatile boolean posted = false;

    private int lastIndex = Integer.MIN_VALUE;

    /** Принудительная переопубликация: заставляет SystemUI перечитать текст. */
    private final Runnable invalidate = new Runnable() {
        @Override
        public void run() {
            lastMetaSig = "";
            forcePush = true;
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            try {
                // Если плеер не найден - периодически перепривязываемся. Без этого
                // после холодного старта приложение оставалось «мёртвым» до
                // очистки данных.
                if (controller == null) {
                    idleTicks++;
                    if (idleTicks % 15 == 0) {
                        bindSessions();
                    }
                } else {
                    idleTicks = 0;
                }
                refresh();
            } catch (Throwable t) {
                Log.w(TAG, "ticker", t);
            }
            handler.postDelayed(this, 400);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "service onCreate, pkg=" + getPackageName());
        connected = true;
        createChannel();
        bindSessions();
        handler.postDelayed(ticker, 300);
    }

    private void bindSessions() {
        try {
            ComponentName cn = new ComponentName(this, MediaListener.class);
            sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            sessionManager.addOnActiveSessionsChangedListener(this, cn);
            List<MediaController> list = sessionManager.getActiveSessions(cn);
            Log.i(TAG, "bindSessions ok, sessions=" + (list == null ? -1 : list.size()));
            onActiveSessionsChanged(list);
        } catch (Throwable t) {
            Log.w(TAG, "bindSessions: нет доступа к уведомлениям?", t);
        }
    }

    /**
     * Если пользователь смахнул наше уведомление, SystemUI перестаёт считать
     * сессию «медийной» и текст пропадает. Ловим это и публикуем заново.
     */
    @Override
    public void onNotificationRemoved(android.service.notification.StatusBarNotification sbn) {
        try {
            if (sbn != null && getPackageName().equals(sbn.getPackageName())
                    && sbn.getId() == NOTIF_ID) {
                posted = false;
                lastIndex = Integer.MIN_VALUE;
                lastMetaSig = "";
                Log.i(TAG, "notification removed -> will repost");
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        bindSessions();
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> controllers) {
        MediaController picked = null;
        if (controllers != null) {
            String self = getPackageName();
            for (MediaController c : controllers) {
                if (c == null || c.getMetadata() == null) {
                    continue;
                }
                // Нельзя читать собственную прокси-сессию: получится замыкание,
                // где мы берём текст у себя же и больше никогда его не обновляем.
                if (self.equals(c.getPackageName())) {
                    continue;
                }
                picked = c;
                break;
            }
        }
        if (picked == controller) {
            return;
        }
        if (controller != null) {
            try {
                controller.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
        controller = picked;
        if (controller != null) {
            controller.registerCallback(callback, handler);
            onTrack(controller.getMetadata());
        } else {
            lines = null;
            title = "";
            artist = "";
            trackKey = "";
            status = "Плеер не найден";
        }
    }

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            onTrack(metadata);
        }

        @Override
        public void onSessionDestroyed() {
            onActiveSessionsChanged(null);
        }
    };

    private void onTrack(MediaMetadata md) {
        if (md == null) {
            return;
        }
        dumpMetadata(md);
        String t = str(md, MediaMetadata.METADATA_KEY_TITLE);
        String a = str(md, MediaMetadata.METADATA_KEY_ARTIST);
        if (a.isEmpty()) {
            a = str(md, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        long durLocal = md.getLong(MediaMetadata.METADATA_KEY_DURATION);

        String key = a + "\u0000" + t + "\u0000" + durLocal;
        boolean newTrack = !key.equals(trackKey);

        // Obложку обновляем на КАЖДОМ апдейте метаданных: Tidal присылает
        // картинку отдельным сообщением, где название не меняется, и ранний
        // return ниже её выбрасывал - из-за этого обложка отставала на трек.
        String uri = str(md, MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
        if (uri.isEmpty()) {
            uri = str(md, MediaMetadata.METADATA_KEY_ART_URI);
        }
        android.graphics.Bitmap bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bmp == null) {
            bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        if (newTrack) {
            artBitmap = null;
            artLoadedFor = "";
        }
        artUri = uri;
        if (bmp != null) {
            artBitmap = bmp;
            artLoadedFor = uri;
            artSeq++;
        }

        if (!newTrack) {
            return;
        }
        trackKey = key;
        title = t;
        artist = a;
        // Смена трека: заставляем заново опубликовать PlaybackState,
        // иначе прогресс и строка текста остаются от предыдущего трека.
        lastPushState = -1;
        lastPushPos = -1;
        durMs = durLocal;
        lines = null;
        lrcRaw = null;
        lastIndex = Integer.MIN_VALUE;

        // Если плеер сам отдаёт текст в метаданных (QQ Music, Kugou, NetEase и
        // другие через ucar.* / lyricInfo) - берём его сразу, без сети.
        String fromPlayer = sessionLyrics(md);
        if (fromPlayer != null) {
            List<Lrc.Line> pl = Lrc.parse(fromPlayer);
            if (!pl.isEmpty()) {
                lines = pl;
                lrcRaw = fromPlayer;
                status = "";
                forcePush = true;
                writeCache(a, t, durLocal > 0 ? durLocal / 1000L : 0L, fromPlayer);
                return;
            }
        }
        status = "Ищу текст: " + (t.isEmpty() ? "?" : t);

        final String fa = a;
        final String ft = t;
        final long fsec = durMs > 0 ? durMs / 1000L : 0L;
        final String fkey = key;

        new Thread(new Runnable() {
            @Override
            public void run() {
                // Сначала диск - повторное воспроизведение открывается мгновенно.
                String raw = readCache(fa, ft, fsec);
                if (raw == null) {
                    raw = LyricsApi.fetch(fa, ft, fsec);
                    if (raw != null) {
                        writeCache(fa, ft, fsec, raw);
                    }
                }
                List<Lrc.Line> parsed = Lrc.parse(raw);
                // QQ Music ставит строку с названием на 00:00 - иначе полноэкранный
                // текст не появляется до первого реального куплета.
                if (parsed.size() > 0 && parsed.get(0).timeMs > 0) {
                    // Нейтральный маркер вместо названия песни: SystemUI, похоже,
                    // прячет строку, если её текст совпадает с названием трека.
                    raw = "[00:00.00]\u266a\n" + raw;
                    parsed = Lrc.parse(raw);
                }
                synchronized (MediaListener.this) {
                    if (!fkey.equals(trackKey)) {
                        return; // трек успел смениться, результат уже не нужен
                    }
                    lines = parsed.isEmpty() ? null : parsed;
                    lrcRaw = parsed.isEmpty() ? null : raw;
                    status = parsed.isEmpty() ? "Текст не найден" : "";
                }
                // Просим систему перечитать текст: иначе панель иногда остаётся
                // пустой до первой смены строки, а на вступлении её вообще нет.
            }
        }, "lyrics-fetch").start();
    }

    /** Диагностика: печатает все ключи метаданных в logcat - так видно протокол плеера. */
    private static void dumpMetadata(MediaMetadata md) {
        try {
            for (String k : md.keySet()) {
                Object text = md.getText(k);
                Object str = null;
                try {
                    str = md.getString(k);
                } catch (Throwable ignored) {
                }
                Log.i(TAG, "MDKEY " + k + " => text=" + String.valueOf(text)
                        + " str=" + String.valueOf(str));
            }
            Log.i(TAG, "MDDESC => " + String.valueOf(md.getDescription()));
        } catch (Throwable t) {
            Log.w(TAG, "dumpMetadata", t);
        }
    }

    /** Текст, который плеер положил в метаданные (LYRICS_WHOLE или lyricInfo). */
    private static String sessionLyrics(MediaMetadata md) {
        String whole = str(md, "ucar.media.metadata.LYRICS_WHOLE");
        if (!whole.isEmpty()) {
            return whole;
        }
        String info = str(md, "lyricInfo");
        if (!info.isEmpty()) {
            String lyr = LyricsApi.jsonString(info, "lyric");
            if (lyr != null && !lyr.trim().isEmpty()) {
                return lyr;
            }
        }
        return null;
    }

    private static String str(MediaMetadata md, String key) {        CharSequence cs = md.getText(key);
        return cs == null ? "" : cs.toString().trim();
    }

    private synchronized void refresh() {
        long posMs = 0L;
        PlaybackState st = controller == null ? null : controller.getPlaybackState();
        if (st != null) {
            posMs = st.getPosition();
            if (st.getState() == PlaybackState.STATE_PLAYING) {
                long drift = SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime();
                // После долгой паузы drift огромный: позиция улетала вперёд и
                // текст "не возобновлялся". Экстраполируем максимум 2 секунды.
                if (drift < 0 || drift > 2000) {
                    drift = 0;
                }
                posMs += (long) (drift * st.getPlaybackSpeed());
            }
        }

        // Пока плеер не догнал seek, показываем позицию, куда перемотали.
        long sp = seekPos;
        if (sp >= 0) {
            if (SystemClock.elapsedRealtime() < seekUntil) {
                posMs = sp;
                forcePush = true;
            } else {
                seekPos = -1;
            }
        }

        String line = null;
        List<Lrc.Line> cur = lines;
        int idx = Lrc.indexAt(cur, posMs);
        if (cur != null && idx >= 0 && idx < cur.size()) {
            line = cur.get(idx).text;
        }

        if (idx != lastIndex || !posted) {
            lastIndex = idx;
            postNotification(line);
        }
        if (proxyEnabled()) {
            publishProxy(line, posMs);
        }
    }

    private boolean proxyEnabled() {
        // По умолчанию включено: без прокси-сессии ColorOS не видит наш текст.
        return getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("proxy", true);
    }

    /** Создаёт медиасессию-двойник и пробрасывает управление реальному плееру. */
    private void ensureProxy() {
        if (proxy != null) {
            return;
        }
        proxy = new MediaSession(this, "LyricBridgeProxy");
        proxy.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        proxy.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                fwd(0);
            }

            @Override
            public void onPause() {
                fwd(1);
            }

            @Override
            public void onSkipToNext() {
                fwd(2);
            }

            @Override
            public void onSkipToPrevious() {
                fwd(3);
            }

            @Override
            public void onSeekTo(long pos) {
                if (controller != null) {
                    controller.getTransportControls().seekTo(pos);
                }
                // Заставляем сразу переопубликовать позицию, иначе ползунок
                // откатывается на старое место.
                forcePush = true;
                // Держим новую позицию 1.5 с: следующий тик иначе перечитает
                // ещё старое состояние Tidal и откатит текст назад.
                seekPos = pos;
                seekUntil = SystemClock.elapsedRealtime() + 1500;
                // И немедленно ставим новую позицию в свою сессию: иначе текст
                // остаётся на старой строке, пока Tidal не обновит состояние.
                try {
                    if (proxy != null) {
                        int st = lastPushState >= 0 ? lastPushState : PlaybackState.STATE_PLAYING;
                        float sp = st == PlaybackState.STATE_PLAYING ? 1f : 0f;
                        proxy.setPlaybackState(new PlaybackState.Builder()
                                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                                        | PlaybackState.ACTION_PLAY_PAUSE
                                        | PlaybackState.ACTION_SKIP_TO_NEXT
                                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                                        | PlaybackState.ACTION_SEEK_TO)
                                .setState(st, pos, sp)
                                .build());
                        lastPushPos = pos;
                    }
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onStop() {
                fwd(1);
            }
        });
        proxy.setActive(true);
    }

    private void fwd(int what) {
        if (controller == null) {
            return;
        }
        MediaController.TransportControls tc = controller.getTransportControls();
        if (what == 0) {
            tc.play();
        } else if (what == 1) {
            tc.pause();
        } else if (what == 2) {
            tc.skipToNext();
        } else {
            tc.skipToPrevious();
        }
    }

    /**
     * Публикует текст так же, как это делает QQ Music: текущая строка идёт в TITLE,
     * полный LRC - в ucar.media.metadata.LYRICS_WHOLE. Именно эти поля читает
     * оболочка ColorOS для экрана блокировки и AOD.
     */
    private void publishProxy(String line, long posMs) {
        String raw = lrcRaw;
        if (raw == null || raw.trim().isEmpty()) {
            return;
        }
        ensureProxy();
        String head = line != null && !line.isEmpty() ? line : title;

        // Publish metadata ONLY when something really changed. Before, this ran
        // every 400 ms, so SystemUI restarted the lyric animation each time and
        // the text flickered.
        // Обновление при смене строки: без него SystemUI вообще не грузит текст,
        // но и не чаще - иначе заново запускается анимация (мигание).
        String sig = trackKey + "\u0000" + head + "\u0000"
                + artLoadedFor + "\u0000" + (artBitmap != null) + "\u0000" + artSeq;
        if (!sig.equals(lastMetaSig)) {
            lastMetaSig = sig;

            MediaMetadata.Builder mb = new MediaMetadata.Builder();
            mb.putText(MediaMetadata.METADATA_KEY_TITLE, title);
            mb.putText(MediaMetadata.METADATA_KEY_ARTIST, artist);
            mb.putText(MediaMetadata.METADATA_KEY_ALBUM, title);
            mb.putText("ucar.media.metadata.UCAR_TITLE", title);
            mb.putText("ucar.media.metadata.UCAR_ARTIST", artist);
            mb.putText("ucar.media.metadata.LYRICS_WHOLE", raw);
            // Уникальный id на трек: SystemUI кэширует обложку по этому ключу,
            // и без смены MEDIA_ID картинка остаётся от предыдущего трека.
            mb.putString(MediaMetadata.METADATA_KEY_MEDIA_ID,
                    Integer.toHexString(trackKey.hashCode()));

            int songId = Math.abs((title + artist).hashCode());
            String info = "{\"songName\":\"" + esc(title) + "\","
                    + "\"noLyric\":false,"
                    + "\"lyricType\":0,"
                    + "\"transLyric\":\"\","
                    + "\"txtLyric\":\"\","
                    + "\"artist\":\"" + esc(artist) + "\","
                    + "\"lyric\":\"" + esc(raw) + "\","
                    + "\"id\":0,"
                    + "\"songId\":" + songId + "}";
            mb.putString("lyricInfo", info);

            // Битмап публикуем ВСЕГДА, даже если URL нет: Tidal отдаёт картинку
            // только битмапом, и старая проверка на непустой artUri её отбрасывала.
            android.graphics.Bitmap artBmp = artBitmap;
            if (artBmp != null) {
                mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBmp);
                mb.putBitmap(MediaMetadata.METADATA_KEY_ART, artBmp);
            }
            if (!artUri.isEmpty()) {
                mb.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, artUri);
                if (artBmp == null && !artUri.equals(artLoadedFor)) {
                    loadArt(artUri);
                }
            }
            if (durMs > 0) {
                mb.putLong(MediaMetadata.METADATA_KEY_DURATION, durMs);
            }
            proxy.setMetadata(mb.build());
            Log.i(TAG, "PUB pos=" + posMs + " head=" + head + " lrcHead="
                    + (raw.length() > 40 ? raw.substring(0, 40) : raw).replace('\n', '|'));
        }

        PlaybackState st = controller == null ? null : controller.getPlaybackState();
        int state = st != null && st.getState() == PlaybackState.STATE_PLAYING
                ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;

        // Позицию публикуем регулярно (раз в ~0.5 с). Именно по ней SystemUI
        // двигает строку текста, обрабатывает seek и возобновление после паузы.
        // Перезагрузку текста вызывают только метаданные, поэтому мигания нет.
        if (state != lastPushState || forcePush) {
            lastPushState = state;
            lastPushPos = posMs;
            forcePush = false;
            proxy.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                    .setState(state, posMs, state == PlaybackState.STATE_PLAYING ? 1f : 0f)
                    .build());
        }
        proxyPublished = true;

        if (state == PlaybackState.STATE_PLAYING) {
            startSilentAudio();
        } else {
            stopSilentAudio();
        }
    }

    /** Скачивает обложку по URL и держит её в памяти как Bitmap. */
    private void loadArt(final String url) {
        final String want = url;
        artLoadedFor = url; // помечаем, чтобы не запускать параллельные загрузки
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.net.HttpURLConnection c =
                            (java.net.HttpURLConnection) new java.net.URL(want).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.setRequestProperty("User-Agent", "LyricBridge/1.0");
                    java.io.InputStream in = c.getInputStream();
                    android.graphics.Bitmap bm =
                            android.graphics.BitmapFactory.decodeStream(in);
                    in.close();
                    c.disconnect();
                    if (bm != null) {
                        artBitmap = bm;
                        artSeq++;
                        Log.i(TAG, "art loaded " + bm.getWidth() + "x" + bm.getHeight());
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "art load failed", t);
                }
            }
        }, "art-fetch").start();
    }

    /**
     * Тихий аудиопоток + аудиофокус.
     *
     * ColorOS рисует полноэкранный текст только для приложений, которые реально
     * играют звук: одного STATE_PLAYING в сессии ей мало. Транзиентный фокус с
     * MAY_DUCK не останавливает Tidal, а лишь слегка приглушает его.
     */
    private void startSilentAudio() {
        if (silentRunning) {
            return;
        }
        try {
            audioManager = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            android.media.AudioFormat fmt = new android.media.AudioFormat.Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(8000)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            int min = android.media.AudioTrack.getMinBufferSize(8000,
                    android.media.AudioFormat.CHANNEL_OUT_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT);
            silentTrack = new android.media.AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(min, 8192))
                    .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                    .build();
            // Фокус НЕ запрашиваем: он приглушал настоящий плеер (duck).
            // Тихий поток нужен только чтобы система видела активное аудио.
            silentTrack.play();
            silentRunning = true;
            Log.i(TAG, "silent audio started");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] zeros = new byte[1024];
                    while (silentRunning) {
                        try {
                            silentTrack.write(zeros, 0, zeros.length);
                        } catch (Throwable t) {
                            break;
                        }
                    }
                }
            }, "silent-audio").start();
        } catch (Throwable t) {
            Log.w(TAG, "silent audio failed", t);
        }
    }

    private void stopSilentAudio() {
        silentRunning = false;
        try {
            if (silentTrack != null) {
                silentTrack.stop();
                silentTrack.release();
            }
        } catch (Throwable ignored) {
        }
        silentTrack = null;
        try {
            if (audioManager != null) {
                // Ничего не отпускаем: фокус мы не брали.
            }
        } catch (Throwable ignored) {
        }
    }

    /** Дисковый кэш текстов: один файл на трек. */
    private java.io.File cacheFile(String artist, String title, long durSec) {
        String key = "v2|" + (artist == null ? "" : artist) + "|" + (title == null ? "" : title)
                + "|" + durSec;
        String name = Integer.toHexString(key.hashCode()) + ".lrc";
        java.io.File dir = new java.io.File(getFilesDir(), "lyrics");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return new java.io.File(dir, name);
    }

    private String readCache(String artist, String title, long durSec) {
        try {
            java.io.File f = cacheFile(artist, title, durSec);
            if (!f.exists() || f.length() == 0) {
                return null;
            }
            byte[] b = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) {
                    break;
                }
                off += r;
            }
            in.close();
            String s = new String(b, "UTF-8");
            return s.trim().isEmpty() ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    private void writeCache(String artist, String title, long durSec, String raw) {
        try {
            java.io.File f = cacheFile(artist, title, durSec);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            out.write(raw.getBytes("UTF-8"));
            out.close();
        } catch (Throwable t) {
            Log.w(TAG, "cache write failed", t);
        }
    }

    /** Экранирование строки для вставки в JSON. */
    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Текст песни", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Строка текста текущего трека");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    private void postNotification(String line) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        String head = line != null && !line.isEmpty() ? line : (status.isEmpty() ? "…" : status);
        String sub = title.isEmpty() ? "Нет активного трека" : (artist.isEmpty() ? title : artist + " — " + title);

        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(head)
                .setContentText(sub)
                .setStyle(new Notification.BigTextStyle().bigText(head).setSummaryText(sub))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pi)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT);

        try {
            nm.notify(NOTIF_ID, b.build());
            posted = true;
        } catch (Throwable t) {
            Log.w(TAG, "notify", t);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (sessionManager != null) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(this);
            } catch (Throwable ignored) {
            }
        }
        if (controller != null) {
            try {
                controller.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
        if (proxy != null) {
            try {
                proxy.setActive(false);
                proxy.release();
            } catch (Throwable ignored) {
            }
            proxy = null;
        }
        stopSilentAudio();
        super.onDestroy();
    }
}
