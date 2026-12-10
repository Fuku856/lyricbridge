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
    private static final String CHANNEL_ID = "lyrics";
    private static final int NOTIF_ID = 42;
    /**
     * 再生していない状態がこの回数（400ms 刻み = 約 2 秒）続いたら通知を消す。
     * 曲の切り替わりで一瞬だけ停止扱いになるので、すぐには消さない。
     */
    private static final int STOPPED_TICKS_BEFORE_CANCEL = 5;
    /** タイミング補正の連打をまとめる待ち時間。 */
    private static final long OFFSET_DEBOUNCE_MS = 500;
    /** 通知から開いたときに表示する画面。 */
    public static final String EXTRA_SCREEN = "screen";
    public static final String SCREEN_SEARCH = "search";

    private LyricsRepository repo;
    /** タイミング補正前の歌詞。補正を変えたらここから作り直す。 */
    private volatile String baseRaw;
    /** 先頭に [00:00.00] 曲名 を足すか（プレイヤー由来の歌詞には足さない＝v0.5 と同じ） */
    private volatile boolean baseNeedsHeader;
    private volatile String trackId = "";
    private volatile LyricsStatus lyricsStatus = LyricsStatus.IDLE;
    private String lastNotifSig = "";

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
    private long lastPushWallMs;
    private int jumpGen;
    private int idleTicks;
    /** 通知を出したまま、再生していない状態が続いている回数。 */
    private int stoppedTicks;
    /** 再生が止まったので通知を消した。次に出すときは歌詞も読み直させる。 */
    private boolean hiddenWhileStopped;
    /** Счётчик смены обложки: без него sig не менялся при новой картинке того же трека. */
    private int artSeq;
    /** Удерживаем позицию после seek, пока плеер не догонит. */
    private volatile long seekPos = -1;
    private volatile long seekUntil;

    private volatile List<Lrc.Line> lines;
    private volatile String trackKey = "";
    private volatile String title = "";
    private volatile String artist = "";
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

    /** 画面からの依頼。どれもメインスレッドの handler に載せ替えて処理する。 */
    private final ServiceHooks hooks = new ServiceHooks() {
        @Override
        public void reloadLyrics() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (controller == null || controller.getMetadata() == null) {
                        return;
                    }
                    // Разбираем трек заново, как при смене песни: так снова учитывается
                    // и ручной выбор, и текст из метаданных плеера. Новый jumpGen
                    // заставляет SystemUI перечитать текст для того же названия.
                    synchronized (MediaListener.this) {
                        trackKey = "";
                        lastMetaSig = "";
                        jumpGen++;
                        forcePush = true;
                    }
                    onTrack(controller.getMetadata());
                }
            });
        }

        @Override
        public void reapplyOffset() {
            handler.removeCallbacks(reapplyOffsetNow);
            handler.postDelayed(reapplyOffsetNow, OFFSET_DEBOUNCE_MS);
        }

        @Override
        public void refreshSessions() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    bindSessions();
                }
            });
        }
    };

    private final Runnable reapplyOffsetNow = new Runnable() {
        @Override
        public void run() {
            synchronized (MediaListener.this) {
                String raw = baseRaw;
                if (raw == null) {
                    return;
                }
                applyLyrics(raw, LyricBridgeState.current().getSource(), baseNeedsHeader);
                lastIndex = Integer.MIN_VALUE;
                lastMetaSig = "";
                jumpGen++;
                forcePush = true;
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "service onCreate, pkg=" + getPackageName());
        repo = new LyricsRepository(this);
        LyricBridgeState.setConnected(true);
        LyricBridgeState.setHooks(hooks);
        createChannel(this);
        // 前のプロセスが出した通知が残っていることがある。再生中なら次の tick で出し直す。
        cancelNotification();
        bindSessions();
        handler.postDelayed(ticker, 300);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        LyricBridgeState.setConnected(false);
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
        LyricBridgeState.setConnected(true);
        bindSessions();
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> controllers) {
        MediaController picked = null;
        if (controllers != null) {
            String self = getPackageName();
            java.util.Set<String> excluded = Prefs.excludedPackages(this);
            for (MediaController c : controllers) {
                if (c == null || c.getMetadata() == null) {
                    continue;
                }
                // Нельзя читать собственную прокси-сессию: получится замыкание,
                // где мы берём текст у себя же и больше никогда его не обновляем.
                if (self.equals(c.getPackageName())) {
                    continue;
                }
                Prefs.addSeenPackage(this, c.getPackageName());
                // Приложения, исключённые пользователем (видео, подкасты и т. п.).
                if (excluded.contains(c.getPackageName())) {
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
            synchronized (this) {
                fetchGen++; // ответ на старый запрос больше не нужен
                lines = null;
                lrcRaw = null;
                baseRaw = null;
                title = "";
                artist = "";
                trackKey = "";
                trackId = "";
                lyricsStatus = LyricsStatus.IDLE;
            }
            LyricBridgeState.clearTrack();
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
        // Обнуляем время последней публикации: иначе детектор скачка позиции
        // примет смену трека за перезапуск и погасит панель текста.
        lastPushWallMs = 0;
        durMs = durLocal;
        long durSec = durLocal > 0 ? durLocal / 1000L : 0L;
        trackId = LyricsStore.trackId(a, t, durSec);
        lines = null;
        lrcRaw = null;
        baseRaw = null;
        lastIndex = Integer.MIN_VALUE;
        String pkg = controller != null ? controller.getPackageName() : "";
        LyricBridgeState.setTrack(pkg, t, a, durLocal, trackId);

        // Если плеер сам отдаёт текст в метаданных (QQ Music, Kugou, NetEase и
        // другие через ucar.* / lyricInfo) - берём его сразу, без сети.
        // Ручной выбор пользователя важнее: тогда идём через репозиторий.
        String fromPlayer = repo.store().hasManual(trackId) ? null : sessionLyrics(md);
        if (fromPlayer != null && !Lrc.parse(fromPlayer).isEmpty()) {
            synchronized (this) {
                fetchGen++;
                applyLyrics(fromPlayer, LyricsSource.PLAYER, false);
                forcePush = true;
            }
            repo.store().writeCache(trackId, fromPlayer, LyricsSource.PLAYER);
            return;
        }

        fetchLyrics(a, t, durSec);
    }

    private int fetchGen;

    /** Загружает текст трека: ручной выбор -> кэш -> источники по порядку. */
    private void fetchLyrics(final String fa, final String ft, final long fsec) {
        final int myGen;
        synchronized (this) {
            myGen = ++fetchGen;
            lyricsStatus = LyricsStatus.SEARCHING;
        }
        LyricBridgeState.setLyrics(LyricsStatus.SEARCHING, "");
        new Thread(new Runnable() {
            @Override
            public void run() {
                LyricsRepository.Result r = repo.resolve(fa, ft, fsec);
                synchronized (MediaListener.this) {
                    if (myGen != fetchGen) {
                        return;
                    }
                    if (r == null) {
                        clearLyrics(LyricsStatus.NOT_FOUND, "");
                    } else if (r.disabled) {
                        clearLyrics(LyricsStatus.DISABLED, LyricsSource.MANUAL);
                    } else {
                        applyLyrics(r.raw, r.source, true);
                    }
                }
            }
        }, "lyrics-fetch").start();
    }

    /**
     * Ставит текст с учётом сдвига времени. Вызывать под synchronized(this).
     *
     * @param needsHeader добавить "[00:00.00] название", если первая строка не с нуля
     *                    (так было для lrclib в v0.5; для текста от плеера — нет)
     */
    private void applyLyrics(String raw, String source, boolean needsHeader) {
        baseRaw = raw;
        baseNeedsHeader = needsHeader;
        int offset = Prefs.globalOffsetMs(this) + Prefs.trackOffsetMs(this, trackId);
        String shifted = Lrc.shift(raw, offset);
        List<Lrc.Line> parsed = Lrc.parse(shifted);
        if (needsHeader && parsed.size() > 0 && parsed.get(0).timeMs > 0) {
            shifted = "[00:00.00]" + title + "\n" + shifted;
            parsed = Lrc.parse(shifted);
        }
        if (parsed.isEmpty()) {
            clearLyrics(LyricsStatus.NOT_FOUND, "");
            return;
        }
        lines = parsed;
        lrcRaw = shifted;
        lyricsStatus = LyricsStatus.FOUND;
        LyricBridgeState.setLyrics(LyricsStatus.FOUND, source);
    }

    /** Вызывать под synchronized(this). */
    private void clearLyrics(LyricsStatus st, String source) {
        lines = null;
        lrcRaw = null;
        baseRaw = null;
        lyricsStatus = st;
        LyricBridgeState.setLyrics(st, source);
    }

    /**
     * Перезапуск трека кнопкой "предыдущий": ведём себя ровно как при смене
     * песни - сбрасываем текст, заново берём его из кэша и переопубликовываем
     * метаданные с новым поколением.
     */
    private void restartAsNewSong() {
        synchronized (this) {
            lines = null;
            lrcRaw = null;
            lastIndex = Integer.MIN_VALUE;
            lastMetaSig = "";
            jumpGen++;
            forcePush = true;
        }
        fetchLyrics(artist, title, durMs > 0 ? durMs / 1000L : 0L);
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

        // Скачок позиции при неизменном треке: кнопка предыдущий начинает
        // песню заново, а также внешняя перемотка. Без этого текст и прогресс
        // оставались на старом месте.
        if (lastPushState == PlaybackState.STATE_PLAYING && lastPushWallMs > 0) {
            long elapsed = SystemClock.elapsedRealtime() - lastPushWallMs;
            long expected = lastPushPos + elapsed;
            if (Math.abs(posMs - expected) > 3000) {
                // Перезапуск трека кнопкой предыдущий: ключ трека тот же,
                // поэтому SystemUI не пересоздаёт вьюху текста. Меняем MEDIA_ID
                // и заставляем переопубликовать метаданные.
                restartAsNewSong();
            }
        }

        String line = null;
        List<Lrc.Line> cur = lines;
        int idx = Lrc.indexAt(cur, posMs);
        if (cur != null && idx >= 0 && idx < cur.size()) {
            line = cur.get(idx).text;
        }

        // 通知は再生中だけ出す。一時停止・停止・プレイヤー不在なら、少し待って消す。
        if (!isPlaying(st)) {
            if (posted && ++stoppedTicks >= STOPPED_TICKS_BEFORE_CANCEL) {
                cancelNotification();
                hiddenWhileStopped = true;
            }
        } else {
            stoppedTicks = 0;
            if (hiddenWhileStopped) {
                // 通知がない間、SystemUI はこのセッションをメディア扱いせず歌詞を捨てる。
                // 再開時は新しい曲と同じ形で公開し直して、歌詞を読み直させる。
                hiddenWhileStopped = false;
                lastMetaSig = "";
                jumpGen++;
                forcePush = true;
            }
            String head = notifHead(line);
            String sub = notifSub();
            String sig = head + "\u0000" + sub;
            if (idx != lastIndex || !posted || !sig.equals(lastNotifSig)) {
                lastIndex = idx;
                lastNotifSig = sig;
                postNotification(head, sub);
            }
        }
        if (Prefs.proxyEnabled(this)) {
            publishProxy(line, posMs);
        }
    }

    /** 再生中か。バッファ中や曲送り中も、再生の途中として扱う。 */
    private static boolean isPlaying(PlaybackState st) {
        if (st == null) {
            return false;
        }
        switch (st.getState()) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_CONNECTING:
            case PlaybackState.STATE_FAST_FORWARDING:
            case PlaybackState.STATE_REWINDING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM:
                return true;
            default:
                return false;
        }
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
        boolean hasLyrics = raw != null && !raw.trim().isEmpty();
        if (!hasLyrics) {
            raw = "";
        }
        // После перезапуска трека метаданные переопубликуются с невидимым
        // маркером (см. dispTitle) - SystemUI видит "новую песню" и заново
        // инициализирует слой текста.
        ensureProxy();
        String head = line != null && !line.isEmpty() ? line : title;

        String sig = trackKey + "\u0000" + (hasLyrics ? head : "-") + "\u0000"
                + artLoadedFor + "\u0000" + (artBitmap != null) + "\u0000" + artSeq;

        if (!sig.equals(lastMetaSig)) {
            lastMetaSig = sig;

            // Маркер только в TITLE: SystemUI сравнивает отображаемое название
            // и перезагружает текст как для новой песни. songName в lyricInfo
            // оставляем чистым, иначе парсер не находит строки.
            // По кругу 0..7: соседние значения всегда различаются, а название не растёт.
            String dispTitle = title + zwsp(jumpGen % 8);
            MediaMetadata.Builder mb = new MediaMetadata.Builder();
            mb.putText(MediaMetadata.METADATA_KEY_TITLE, dispTitle);
            mb.putText(MediaMetadata.METADATA_KEY_ARTIST, artist);
            mb.putText(MediaMetadata.METADATA_KEY_ALBUM, title);
            mb.putText("ucar.media.metadata.UCAR_TITLE", title);
            mb.putText("ucar.media.metadata.UCAR_ARTIST", artist);
            mb.putString(MediaMetadata.METADATA_KEY_MEDIA_ID,
                    Integer.toHexString(trackKey.hashCode() ^ (jumpGen * 7919)));

            int songId = Math.abs((title + artist).hashCode());
            if (hasLyrics) {
                mb.putText("ucar.media.metadata.LYRICS_WHOLE", raw);
                mb.putString("lyricInfo", infoJson(title, artist, raw, false, songId));
            } else {
                // Текста нет: явно сообщаем об этом. Раньше мы вообще не
                // публиковали метаданные, и система продолжала показывать
                // строки предыдущего трека, а состояние "залипало".
                mb.putString("lyricInfo", infoJson(dispTitle, artist, "", true, songId));
            }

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
            Log.i(TAG, "PUB pos=" + posMs + " lyrics=" + hasLyrics + " head=" + head);
        }

        PlaybackState st = controller == null ? null : controller.getPlaybackState();
        int state = st != null && st.getState() == PlaybackState.STATE_PLAYING
                ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;

        if (state != lastPushState || forcePush) {
            lastPushState = state;
            lastPushPos = posMs;
            lastPushWallMs = SystemClock.elapsedRealtime();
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

    /** Невидимые маркеры: заставляют SystemUI увидеть "новую песню". */
    private static String zwsp(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append('\u200B');
        }
        return b.toString();
    }

    /** JSON для ключа lyricInfo — ровно та схема, что читает SystemUI. */
    private static String infoJson(String song, String artist, String lyric,
                                   boolean noLyric, int songId) {
        return "{\"songName\":\"" + esc(song) + "\","
                + "\"noLyric\":" + noLyric + ","
                + "\"lyricType\":0,"
                + "\"transLyric\":\"\","
                + "\"txtLyric\":\"\","
                + "\"artist\":\"" + esc(artist) + "\","
                + "\"lyric\":\"" + esc(lyric) + "\","
                + "\"id\":0,"
                + "\"songId\":" + songId + "}";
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

    /** Канал уведомлений. Вызывается и из экрана, чтобы название обновилось после смены языка. */
    static void createChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(ctx.getString(R.string.channel_desc));
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    /** Первая строка уведомления: строка текста или состояние поиска. */
    private String notifHead(String line) {
        if (line != null && !line.isEmpty()) {
            return line;
        }
        switch (lyricsStatus) {
            case SEARCHING:
                return getString(R.string.notif_searching);
            case NOT_FOUND:
                return getString(R.string.notif_not_found);
            case DISABLED:
                return getString(R.string.notif_disabled);
            case IDLE:
                return getString(R.string.notif_no_player);
            default:
                return "\u266A"; // текст есть, но первая строка ещё не началась
        }
    }

    private String notifSub() {
        if (title.isEmpty()) {
            return getString(R.string.notif_no_track);
        }
        return artist.isEmpty() ? title : artist + " \u2014 " + title;
    }

    private void postNotification(String head, String sub) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_lyrics)
                .setContentTitle(head)
                .setContentText(sub)
                .setStyle(new Notification.BigTextStyle().bigText(head).setSummaryText(sub))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pi)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT);

        if (!title.isEmpty()) {
            Intent search = new Intent(this, MainActivity.class);
            search.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            search.putExtra(EXTRA_SCREEN, SCREEN_SEARCH);
            PendingIntent spi = PendingIntent.getActivity(this, 1, search,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(new Notification.Action.Builder(null,
                    getString(R.string.notif_action_search), spi).build());
        }

        try {
            nm.notify(NOTIF_ID, b.build());
            posted = true;
        } catch (Throwable t) {
            Log.w(TAG, "notify", t);
        }
    }

    private void cancelNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIF_ID);
        }
        posted = false;
        stoppedTicks = 0;
        lastNotifSig = "";
        lastIndex = Integer.MIN_VALUE;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (LyricBridgeState.getHooks() == hooks) {
            LyricBridgeState.setHooks(null);
        }
        LyricBridgeState.setConnected(false);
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
