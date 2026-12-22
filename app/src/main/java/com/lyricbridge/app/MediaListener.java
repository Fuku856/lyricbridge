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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Слушает активные MediaSession любых плееров (Tidal, Spotify, локальные, стриминги)
 * и показывает текущую строку текста в уведомлении на экране блокировки.
 */
public class MediaListener extends NotificationListenerService
        implements MediaSessionManager.OnActiveSessionsChangedListener {

    private static final String TAG = "LyricBridge";
    private static final String CHANNEL_ID = "lyrics";
    private static final int NOTIF_ID = 42;
    private static final int MAX_ART_BYTES = 10 * 1024 * 1024;
    /**
     * 再生していない状態がこれだけ続いたら通知を消す。
     * 曲の切り替わりで一瞬だけ停止扱いになるので、すぐには消さない。
     */
    private static final long STOPPED_BEFORE_CANCEL_MS = 2000;
    /** プレイヤーがいない状態がこれだけ続いたら、代理セッションを休ませる。 */
    private static final long IDLE_BEFORE_PARK_MS = 30_000;
    /**
     * 再生中に何も起きなくても様子を見る間隔。位置の変化はプレイヤーから知らせが来るので、
     * 念のための確認でしかない。
     */
    private static final long MAX_TICK_MS = 5000;
    private static final long MAX_TICK_NO_LYRICS_MS = 30_000;
    /** 通信に失敗したとき、同じ曲の間に探し直すまでの時間。 */
    private static final long[] RETRY_MS = {10_000, 30_000, 120_000};
    private static final long REBIND_MIN_MS = 6000;
    private static final long REBIND_MAX_MS = 300_000;
    /** 曲が変わった直後は位置が前の曲のまま届くことがある。この間は頭出しとみなさない。 */
    private static final long TRACK_SETTLE_MS = 2000;
    /**
     * 再生中にセッション一覧を読み直す間隔の下限。曲ごとにセッションを作り直すプレイヤー（Tidal など）で、
     * OS からの知らせが抜けても前の曲に取り残されないための保険。refresh のついでにしか読まない。
     */
    private static final long SESSION_RECHECK_MS = 10_000;
    /** ロック画面からのシーク後、プレイヤーが追いつくまで待つ時間。 */
    private static final long SEEK_HOLD_MS = 1500;
    /** タイミング補正の連打をまとめる待ち時間。 */
    private static final long OFFSET_DEBOUNCE_MS = 500;
    /**
     * タイミングを変えたあと、ロック画面に曲名だけを見せておく時間。
     * 同じ曲のまま歌詞を差し替えると SystemUI が前の歌詞を使い続けることがあるので、一度別の内容を挟んでから出し直す
     * （v0.5 では探し直しの間にこの状態があり、それで読み直されていた）。
     */
    private static final long OFFSET_BLANK_MS = 400;
    /** 通知から開いたときに表示する画面。 */
    public static final String EXTRA_SCREEN = "screen";
    public static final String SCREEN_SEARCH = "search";
    /** 歌詞の通知から開かれた印。ライブ通知のランチャー起動と区別するため。 */
    public static final String EXTRA_FROM_NOTIFICATION = "from_notification";

    private LyricsRepository repo;
    /** タイミング補正前の歌詞。補正を変えたらここから作り直す。 */
    private volatile String baseRaw;
    /** 先頭に [00:00.00] 曲名 を足すか（プレイヤー由来の歌詞には足さない＝v0.5 と同じ） */
    private volatile boolean baseNeedsHeader;
    private volatile String trackId = "";
    /** Пакет плеера, который играет [trackId]. По нему выбирается сдвиг плеера. */
    private volatile String trackPkg = "";
    private volatile LyricsStatus lyricsStatus = LyricsStatus.IDLE;
    private String lastNotifSig = "";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private MediaSessionManager sessionManager;
    private MediaController controller;
    /** セッション一覧の変化を受け取る登録が済んだか。 */
    private boolean listening;
    /** 最後にセッション一覧を読み直した時刻。 */
    private long lastSessionCheck;
    /** 見張っているプレイヤー。OS の優先順。 */
    private Map<MediaSession.Token, Watch> watched = new LinkedHashMap<>();

    /** Прокси-сессия: публикует наш текст в том же формате, что QQ Music (ucar.*). */
    private MediaSession proxy;
    private volatile String lrcRaw;
    private volatile String artUri = "";
    private volatile android.graphics.Bitmap artBitmap;
    private volatile String artLoadedFor = "";
    private volatile long durMs;
    private SilentAudio silentAudio;
    private String lastMetaSig = "";
    private int lastPushState = -1;
    private float lastPushSpeed;
    private final PlaybackClock clock = new PlaybackClock();
    private volatile boolean forcePush;
    /** いまの曲になった時刻。 */
    private long trackSince;
    private int jumpGen;
    /**
     * 公開する歌詞か世代（jumpGen）が変わった回数。lyricInfo の songId に混ぜて、SystemUI に解析し直させる。
     * 行が進むだけの再公開では変えない（毎行解析し直すと、歌詞の表示が作り直されてちらつく）。
     */
    private int lyricsSeq;
    /** 前回の公開の歌詞と世代。これが変わったときだけ lyricsSeq を進める。 */
    private String lastLyricsKey = "";
    /** 次のロック画面への公開では歌詞を出さず、曲名だけにする（タイミング変更の読み直し用）。 */
    private boolean blankLyrics;
    /** プレイヤーがいなくなった時刻。いる間は -1。 */
    private long idleSince = -1;
    /** 通知を出したまま再生が止まった時刻。再生中は -1。 */
    private long stoppedSince = -1;
    private long rebindDelay = REBIND_MIN_MS;
    /** 次に refresh するまでの時間。-1 なら何か起きるまで眠る。 */
    private long nextTick = -1;
    private PendingIntent openIntent;
    private PendingIntent searchIntent;
    /** 代理セッション（メディア通知・ライブ通知）のタップ先。tapKey が変わったときだけ作り直す。 */
    private PendingIntent tapIntent;
    private String tapKey = "";
    /** 再生が止まったので通知を消した。次に出すときは歌詞も読み直させる。 */
    private boolean hiddenWhileStopped;
    /** Счётчик смены обложки: без него sig не менялся при новой картинке того же трека. */
    private int artSeq;
    /** Удерживаем позицию после seek, пока плеер не догонит. */
    private long seekPos = -1;
    private long seekAt;

    private volatile List<Lrc.Line> lines;
    private volatile String trackKey = "";
    private volatile String title = "";
    private volatile String artist = "";
    private volatile boolean posted = false;

    private int lastIndex = Integer.MIN_VALUE;

    /**
     * 次の行が始まる時刻など、用があるときだけ動く。停止中やプレイヤー不在の間は予約もしない。
     * 再生状態・曲・設定が変わったら wake() で起こす。
     */
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            // 先に消す。refresh の間に別スレッドの wake() が入れた予約まで消すと、
            // 見つかった歌詞が次の tick まで出ない
            handler.removeCallbacks(this);
            try {
                refresh();
            } catch (Throwable t) {
                Log.w(TAG, "ticker", t);
                nextTick = MAX_TICK_MS;
            }
            if (nextTick >= 0) {
                handler.postDelayed(this, nextTick);
            }
        }
    };

    /** すぐに 1 回処理する。どのスレッドから呼んでもよい。 */
    private void wake() {
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    /**
     * システムや画面から呼ばれる処理をここに通す。例外を逃がすとプロセスごと落ち、
     * サービスの接続まで切れてしまう。
     */
    private static void safely(String what, Runnable body) {
        try {
            body.run();
        } catch (Throwable t) {
            Log.w(TAG, what, t);
        }
    }

    /** セッション一覧を読み直す。登録はし直さない。見張りはトークンで見分けるので二重にならない。 */
    private final Runnable recheckSessions = new Runnable() {
        @Override
        public void run() {
            safely("recheckSessions", () -> {
                if (sessionManager == null || !listening) {
                    return;
                }
                lastSessionCheck = SystemClock.elapsedRealtime();
                updateSessions(sessionManager.getActiveSessions(
                        new ComponentName(MediaListener.this, MediaListener.class)));
            });
        }
    };

    private final Runnable rebind = new Runnable() {
        @Override
        public void run() {
            bindSessions();
        }
    };

    /** 画面からの依頼。どれもメインスレッドの handler に載せ替えて処理する。 */
    private final ServiceHooks hooks = new ServiceHooks() {
        @Override
        public void reloadLyrics() {
            handler.post(() -> safely("reloadLyrics", () -> {
                MediaMetadata md = controller == null ? null : controller.getMetadata();
                if (md == null) {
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
                onTrack(md);
            }));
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
                    wake();
                }
            });
        }

        /** TapActivity から、タップした時点で呼ばれる。どちらもメインスレッド。 */
        @Override
        public PendingIntent playerActivity() {
            MediaController c = controller;
            if (c == null) {
                return null;
            }
            try {
                return c.getSessionActivity();
            } catch (Throwable t) {
                Log.w(TAG, "getSessionActivity", t);
                return null;
            }
        }

        @Override
        public String playerPackage() {
            MediaController c = controller;
            if (c == null) {
                return null;
            }
            try {
                return c.getPackageName();
            } catch (Throwable t) {
                Log.w(TAG, "getPackageName", t);
                return null;
            }
        }
    };

    private final Runnable reapplyOffsetNow = new Runnable() {
        @Override
        public void run() {
            safely("reapplyOffset", () -> {
                synchronized (MediaListener.this) {
                    String raw = baseRaw;
                    if (raw == null) {
                        return;
                    }
                    applyLyrics(raw, LyricBridgeState.current().getSource(), baseNeedsHeader);
                    republishShownLyrics();
                }
                wake();
            });
        }
    };

    /**
     * 出している歌詞を替えたあと（タイミングの変更、探し直しで見つかった歌詞）、ロック画面に読み直させる。
     * 同じ曲のままだと SystemUI は前の歌詞を使い続けるので、まず曲名だけを公開し、少し待ってから新しい歌詞を出す。
     * synchronized(this) の中で呼ぶ。
     */
    private void republishShownLyrics() {
        lastIndex = Integer.MIN_VALUE;
        blankLyrics = true;
        lastMetaSig = "";
        jumpGen++;
        forcePush = true;
        handler.removeCallbacks(showAfterBlank);
        handler.postDelayed(showAfterBlank, OFFSET_BLANK_MS);
    }

    /** タイミング変更で空にしたロック画面へ、ずらした歌詞を出し直す。 */
    private final Runnable showAfterBlank = new Runnable() {
        @Override
        public void run() {
            safely("showAfterBlank", () -> {
                synchronized (MediaListener.this) {
                    if (!blankLyrics) {
                        return;
                    }
                    blankLyrics = false;
                    lastMetaSig = "";
                    jumpGen++;
                    forcePush = true;
                }
                wake();
            });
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
        ServiceGuard.schedule(this);
        // 前のプロセスが出した通知が残っていることがある。再生中ならすぐ出し直す。
        cancelNotification();
        bindSessions();
        wake();
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        LyricBridgeState.setConnected(false);
        // 切れている間はセッション一覧を読めない（読み直しのたびに SecurityException になる）。
        // つなぎ直したときに bindSessions が登録し直せるよう、登録も外しておく
        handler.removeCallbacks(recheckSessions);
        if (listening && sessionManager != null) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(this);
            } catch (Throwable t) {
                Log.w(TAG, "removeOnActiveSessionsChangedListener", t);
            }
        }
        listening = false;
        // onDestroy からも呼ばれる。すぐにはつなぎ直さず、少し待って切れたままか確かめる。
        ServiceGuard.onDisconnected(this);
    }

    private void bindSessions() {
        handler.removeCallbacks(rebind);
        if (!Prefs.serviceEnabled(this)) {
            sleep();
            return;
        }
        try {
            ComponentName cn = new ComponentName(this, MediaListener.class);
            sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (!listening) {
                sessionManager.addOnActiveSessionsChangedListener(this, cn);
                listening = true;
            }
            List<MediaController> list = sessionManager.getActiveSessions(cn);
            Log.i(TAG, "bindSessions ok, sessions=" + (list == null ? -1 : list.size()));
            rebindDelay = REBIND_MIN_MS;
            onActiveSessionsChanged(list);
        } catch (Throwable t) {
            Log.w(TAG, "bindSessions: нет доступа к уведомлениям?", t);
            // Дальше список приходит сам; повторяем, только пока подписка не удалась.
            handler.postDelayed(rebind, rebindDelay);
            rebindDelay = Math.min(rebindDelay * 2, REBIND_MAX_MS);
        }
    }

    /**
     * Если пользователь смахнул наше уведомление, SystemUI перестаёт считать
     * сессию «медийной» и текст пропадает. Ловим это и публикуем заново.
     */
    @Override
    public void onNotificationRemoved(android.service.notification.StatusBarNotification sbn,
                                      RankingMap rankingMap, int reason) {
        if (reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL) {
            return; // 自分で消した
        }
        try {
            if (sbn != null && getPackageName().equals(sbn.getPackageName())
                    && sbn.getId() == NOTIF_ID) {
                posted = false;
                lastIndex = Integer.MIN_VALUE;
                lastMetaSig = "";
                // 停止中に払われたら、再開時に歌詞も読み直させる
                hiddenWhileStopped = true;
                Log.i(TAG, "notification removed -> will repost");
                wake();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        LyricBridgeState.setConnected(true);
        ServiceGuard.onConnected();
        if (!Prefs.serviceEnabled(this)) {
            // 外した状態は端末の再起動で消え、システムがまたつないでくる。オフのままなら外し直す
            ServiceGuard.unbind(this);
        }
        bindSessions();
    }

    /**
     * オフの間は何も見張らない。セッション一覧の知らせも受けず、通知も代理セッションも消す。
     * プレイヤーの知らせが来なくなるので、ticker も止まったままになる。
     */
    private void sleep() {
        handler.removeCallbacks(recheckSessions);
        if (listening && sessionManager != null) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(this);
            } catch (Throwable t) {
                Log.w(TAG, "removeOnActiveSessionsChangedListener", t);
            }
        }
        listening = false;
        for (Watch w : watched.values()) {
            w.stop();
        }
        watched.clear();
        setController(null); // 曲の情報と、探している途中の歌詞を捨てる
        releaseProxy();
        cancelNotification();
    }

    /**
     * プレイヤー 1 つ分の見張り。
     *
     * OS は再生状態が変わっただけでは onActiveSessionsChanged を呼ばない。候補をすべて
     * 見張っておかないと、別のアプリで再生を始めたことや、あとからメタデータが付いたことに気づけない。
     */
    private final class Watch extends MediaController.Callback {
        final MediaController c;
        boolean playing;
        boolean hasMetadata;

        Watch(MediaController c) {
            this.c = c;
        }

        void start() {
            c.registerCallback(this, handler);
            playing = isPlaying(c.getPlaybackState());
            hasMetadata = c.getMetadata() != null;
        }

        void stop() {
            try {
                c.unregisterCallback(this);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            safely("onMetadataChanged", () -> {
                boolean had = hasMetadata;
                hasMetadata = metadata != null;
                if (had != hasMetadata) {
                    pickController();
                }
                if (c == controller) {
                    onTrack(metadata);
                }
            });
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            safely("onPlaybackStateChanged", () -> {
                boolean now = isPlaying(state);
                if (now != playing) {
                    playing = now;
                    pickController();
                }
                if (c == controller) {
                    // 引数の位置は古いままなので使わず、refresh で読み直す
                    wake();
                }
            });
        }

        @Override
        public void onSessionDestroyed() {
            safely("onSessionDestroyed", () -> {
                boolean wasCurrent = c == controller;
                watched.remove(c.getSessionToken());
                stop();
                pickController();
                if (wasCurrent) {
                    // 次の曲のセッションがもうできていても、その知らせが来ないことがある
                    handler.post(recheckSessions);
                }
            });
        }
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> controllers) {
        safely("onActiveSessionsChanged", () -> {
            // 登録を外す前に届いていた知らせ。オフにしたあとで見張りを作り直さない
            if (!listening || !Prefs.serviceEnabled(this)) {
                return;
            }
            updateSessions(controllers);
        });
    }

    private void updateSessions(List<MediaController> controllers) {
        Map<MediaSession.Token, Watch> next = new LinkedHashMap<>();
        if (controllers != null) {
            String self = getPackageName();
            for (MediaController c : controllers) {
                // Нельзя читать собственную прокси-сессию: получится замыкание,
                // где мы берём текст у себя же и больше никогда его не обновляем.
                if (c == null || self.equals(c.getPackageName())) {
                    continue;
                }
                // 同じセッションでも毎回新しい MediaController が届くので、トークンで見分ける
                MediaSession.Token token = c.getSessionToken();
                Watch w = watched.remove(token);
                if (w == null) {
                    w = new Watch(c);
                    try {
                        w.start();
                    } catch (Throwable t) {
                        // 一覧を受け取った直後にプレイヤーが終わった。残りは続ける
                        Log.w(TAG, "watch " + c.getPackageName(), t);
                        w.stop();
                        continue;
                    }
                }
                next.put(token, w);
            }
        }
        for (Watch gone : watched.values()) {
            gone.stop();
        }
        watched = next;
        pickController();
    }

    /** 歌詞を出すプレイヤーを選ぶ。再生中のものを優先し、いまのものはなるべく替えない。 */
    private void pickController() {
        java.util.Set<String> excluded = Prefs.excludedPackages(this);
        Watch best = null;
        int bestRank = -1;
        for (Watch w : watched.values()) {
            if (!w.hasMetadata) {
                continue;
            }
            String pkg = w.c.getPackageName();
            Prefs.addSeenPackage(this, pkg);
            // Приложения, исключённые пользователем (видео, подкасты и т. п.).
            if (excluded.contains(pkg)) {
                continue;
            }
            int rank = (w.playing ? 2 : 0) + (w.c == controller ? 1 : 0);
            if (rank > bestRank) {
                best = w;
                bestRank = rank;
            }
        }
        setController(best == null ? null : best.c);
    }

    private void setController(MediaController next) {
        if (next == controller) {
            return;
        }
        boolean otherApp = controller == null || next == null
                || !controller.getPackageName().equals(next.getPackageName());
        controller = next;
        seekPos = -1;
        idleSince = next == null ? SystemClock.elapsedRealtime() : -1;
        wake();
        if (next != null) {
            if (otherApp) {
                trackKey = "";
            }
            lastPushState = -1;
            clock.reset();
            onTrack(next.getMetadata());
            return;
        }
        synchronized (this) {
            cancelFetch(); // ответ на старый запрос больше не нужен
            lines = null;
            lrcRaw = null;
            baseRaw = null;
            title = "";
            artist = "";
            trackKey = "";
            trackId = "";
            trackPkg = "";
            lyricsStatus = LyricsStatus.IDLE;
        }
        LyricBridgeState.clearTrack();
    }

    private void onTrack(MediaMetadata md) {
        if (md == null) {
            return;
        }
        wake();
        if (BuildConfig.DEBUG) {
            dumpMetadata(md);
        }
        String t = str(md, MediaMetadata.METADATA_KEY_TITLE);
        String a = artistOf(md);
        long durLocal = md.getLong(MediaMetadata.METADATA_KEY_DURATION);

        String key = trackKeyOf(md);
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
        bmp = shrinkArt(bmp);
        if (newTrack) {
            artBitmap = null;
            artLoadedFor = "";
        }
        if (bmp != null) {
            // 同じ画像が何度も届く。そのたびに公開し直すと歌詞がちらつく
            if (artBitmap == null || !bmp.sameAs(artBitmap)) {
                artBitmap = bmp;
                artSeq++;
            }
            artLoadedFor = uri;
        } else if (!uri.equals(artUri)) {
            artBitmap = null; // URL だけが新しくなった。前の画像は使えない
            artLoadedFor = "";
        }
        artUri = uri;

        if (!newTrack) {
            return;
        }
        long durSec = durLocal > 0 ? durLocal / 1000L : 0L;
        // 前の曲の検索が終わっていると、消したあとに古い歌詞を書き込まれる。取り消しとまとめて行う
        synchronized (this) {
            cancelFetch();
            trackKey = key;
            title = t;
            artist = a;
            // Смена трека: заставляем заново опубликовать PlaybackState,
            // иначе прогресс и строка текста остаются от предыдущего трека.
            lastPushState = -1;
            // Сбрасываем часы: иначе детектор скачка позиции
            // примет смену трека за перезапуск и погасит панель текста.
            clock.reset();
            trackSince = SystemClock.elapsedRealtime();
            seekPos = -1;
            durMs = durLocal;
            trackId = LyricsStore.trackId(a, t, durSec);
            trackPkg = controller != null ? controller.getPackageName() : "";
            lines = null;
            lrcRaw = null;
            baseRaw = null;
            lastIndex = Integer.MIN_VALUE;
            // 待っているタイミングの掛け直しは取りやめる。これから入る歌詞は今の補正で作られ、
            // songId も変わる。残すと、曲送りの直後に次の曲の歌詞をわざわざ空にしてしまう
            blankLyrics = false;
        }
        handler.removeCallbacks(reapplyOffsetNow);
        handler.removeCallbacks(showAfterBlank);
        LyricBridgeState.setTrack(trackPkg, t, a, durLocal, trackId);
        // 一覧に出す曲名の書き足しと、プレイヤーの歌詞の保存は、曲送りを待たせないよう裏で行う
        final String id = trackId;
        final LyricsStore.Track named = new LyricsStore.Track(a, t, durSec);
        fetcher.execute(() -> safely("backfillTrack", () -> repo.store().backfillTrack(id, named)));

        // Если плеер сам отдаёт текст в метаданных (QQ Music, Kugou, NetEase и
        // другие через ucar.* / lyricInfo) - берём его сразу, без сети.
        // Ручной выбор пользователя важнее: тогда идём через репозиторий.
        String fromPlayer = repo.store().hasManual(trackId) ? null : sessionLyrics(md);
        if (fromPlayer != null && !Lrc.parse(fromPlayer).isEmpty()) {
            synchronized (this) {
                cancelFetch();
                applyLyrics(fromPlayer, LyricsSource.PLAYER, false);
                forcePush = true;
            }
            final String raw = fromPlayer;
            fetcher.execute(() -> safely("writeCache",
                    () -> repo.store().writeCache(id, raw, LyricsSource.PLAYER, named)));
            return;
        }

        // 手動の指定や保存済みの歌詞なら、その場で読む。最初の公開から歌詞の全文が入り、
        // ロック画面のパネルが曲の頭から出る（検索を待つと、曲名だけの公開を挟む）
        LyricsRepository.Result quick = null;
        try {
            quick = repo.resolveOffline(a, t, durSec);
        } catch (Throwable e) {
            Log.w(TAG, "resolveOffline", e);
        }
        if (quick != null && (quick.raw != null || quick.disabled)) {
            synchronized (this) {
                cancelFetch();
                if (quick.raw != null) {
                    applyLyrics(quick.raw, quick.source, true);
                } else {
                    clearLyrics(LyricsStatus.DISABLED, LyricsSource.MANUAL);
                }
                forcePush = true;
            }
            if (quick.recheck) {
                // 途中までの保存済みの歌詞。出したまま、裏で全部そろった歌詞を探し直す
                fetchLyrics(a, t, durSec, 0, true);
            }
            return;
        }

        fetchLyrics(a, t, durSec, 0);
    }

    private int fetchGen;
    private FetchToken fetchToken;
    /**
     * 取り消しても通信中のリクエストは終わるまで戻らないことがある。次の曲を待たせないよう、
     * スレッドは必要な数だけ使う（通信の前に少し待つので、曲送りで増えることはない）。
     */
    private final ExecutorService fetcher = Executors.newCachedThreadPool();

    /** Вызывать под synchronized(this). */
    private int cancelFetch() {
        if (fetchToken != null) {
            fetchToken.cancel();
            fetchToken = null;
        }
        return ++fetchGen;
    }

    /**
     * Загружает текст трека: ручной выбор -> источники по порядку.
     *
     * @param attempt 何回目の探し直しか。最初は 0
     */
    private void fetchLyrics(final String fa, final String ft, final long fsec, final int attempt) {
        fetchLyrics(fa, ft, fsec, attempt, false);
    }

    /**
     * @param quiet 出している歌詞を残したまま探し直す。「検索中」にせず、違う歌詞が見つかったときだけ
     *              差し替える。見つからない・通信できないときは、出している歌詞のまま（探し直しもしない）
     */
    private void fetchLyrics(final String fa, final String ft, final long fsec, final int attempt,
                             final boolean quiet) {
        final int myGen;
        final FetchToken token = new FetchToken();
        synchronized (this) {
            myGen = cancelFetch();
            fetchToken = token;
            if (attempt == 0 && !quiet) {
                lyricsStatus = LyricsStatus.SEARCHING;
                LyricBridgeState.setLyrics(LyricsStatus.SEARCHING, "");
            }
        }
        fetcher.execute(new Runnable() {
            @Override
            public void run() {
                LyricsRepository.Result r;
                try {
                    r = repo.resolve(fa, ft, fsec, token);
                } catch (Throwable t) {
                    Log.w(TAG, "resolve", t);
                    r = LyricsRepository.Result.FAILED;
                }
                synchronized (MediaListener.this) {
                    if (myGen != fetchGen) {
                        return;
                    }
                    if (quiet) {
                        if (r.raw == null || Lrc.normalize(r.raw).equals(baseRaw)) {
                            return;
                        }
                        applyLyrics(r.raw, r.source, true);
                        if (lines != null) {
                            republishShownLyrics();
                        }
                    } else if (r.raw != null) {
                        applyLyrics(r.raw, r.source, true);
                    } else if (r.disabled) {
                        clearLyrics(LyricsStatus.DISABLED, LyricsSource.MANUAL);
                    } else if (r.failed) {
                        clearLyrics(LyricsStatus.ERROR, "");
                        if (attempt < RETRY_MS.length) {
                            handler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (myGen == fetchGen) {
                                        fetchLyrics(fa, ft, fsec, attempt + 1);
                                    }
                                }
                            }, RETRY_MS[attempt]);
                        }
                    } else {
                        clearLyrics(LyricsStatus.NOT_FOUND, "");
                    }
                }
                wake();
            }
        });
    }

    /**
     * Ставит текст с учётом сдвига времени. Вызывать под synchronized(this).
     *
     * @param needsHeader добавить "[00:00.00] название", если первая строка не с нуля
     *                    (так было для lrclib в v0.5; для текста от плеера — нет)
     */
    private void applyLyrics(String raw, String source, boolean needsHeader) {
        raw = Lrc.normalize(raw);
        baseRaw = raw;
        baseNeedsHeader = needsHeader;
        int offset = Prefs.offsetFor(this, trackPkg, trackId);
        String shifted = Lrc.shift(raw, offset);
        List<Lrc.Line> parsed = Lrc.parse(shifted);
        if (needsHeader) {
            // 0 秒に曲名、0.5 秒に最初の行。前奏の間もロック画面に歌詞が見える
            shifted = Lrc.withTitleHeader(shifted, title);
            parsed = Lrc.parse(shifted);
        }
        if (parsed.isEmpty()) {
            clearLyrics(LyricsStatus.NOT_FOUND, "");
            return;
        }
        lines = parsed;
        lrcRaw = shifted;
        lyricsStatus = LyricsStatus.FOUND;
        LyricBridgeState.setLines(source, parsed, offset);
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
     * Перезапуск трека кнопкой "предыдущий" или перемотка: ключ трека тот же, поэтому
     * SystemUI не пересоздаёт вьюху текста. Публикуем метаданные с новым поколением,
     * как для новой песни. Сам текст уже загружен - заново его не ищем.
     */
    private void restartAsNewSong() {
        synchronized (this) {
            lastIndex = Integer.MIN_VALUE;
            lastMetaSig = "";
            jumpGen++;
            forcePush = true;
        }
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

    private static String str(MediaMetadata md, String key) {
        CharSequence cs = md.getText(key);
        return cs == null ? "" : cs.toString().trim();
    }

    private synchronized void refresh() {
        if (!Prefs.serviceEnabled(this)) {
            // オフにした直後に届いた知らせ。sleep で片付け済みなので、何も出さずに眠る
            releaseProxy();
            if (posted) {
                cancelNotification();
            }
            nextTick = -1;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        PlaybackState st = controller == null ? null : controller.getPlaybackState();
        boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
        float speed = playing ? st.getPlaybackSpeed() : 0f;
        // getPlaybackState() は OS が現在の位置に直して返すので、こちらで進める必要はない
        long posMs = st == null ? 0L : Math.max(0L, st.getPosition());

        // Пока плеер не догнал seek, показываем позицию, куда перемотали.
        if (seekPos >= 0) {
            if (now - seekAt < SEEK_HOLD_MS) {
                posMs = seekPos + (long) ((now - seekAt) * speed);
            } else {
                seekPos = -1;
            }
        }

        int state = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        PlaybackClock.Drift drift = clock.check(posMs, now);
        if (drift == PlaybackClock.Drift.RESTART && playing
                && lastPushState == PlaybackState.STATE_PLAYING
                && now - trackSince > TRACK_SETTLE_MS && sameTrackAsPlayer()) {
            // Скачок позиции при неизменном треке: кнопка предыдущий или внешняя перемотка.
            restartAsNewSong();
        } else if (drift != PlaybackClock.Drift.NONE) {
            forcePush = true;
        }

        String line = null;
        List<Lrc.Line> cur = lines;
        int idx = Lrc.indexAt(cur, posMs);
        if (cur != null && idx >= 0 && idx < cur.size()) {
            line = cur.get(idx).text;
        }

        // 通知は再生中だけ出す。一時停止・停止・プレイヤー不在なら、少し待って消す。
        boolean active = isPlaying(st);
        if (active && now - lastSessionCheck >= SESSION_RECHECK_MS) {
            // refresh の途中でプレイヤーを替えないよう、終わってから読み直す
            lastSessionCheck = now;
            handler.post(recheckSessions);
        }
        if (!active) {
            if (posted && stoppedSince < 0) {
                stoppedSince = now;
            }
            if (posted && now - stoppedSince >= STOPPED_BEFORE_CANCEL_MS) {
                cancelNotification();
                hiddenWhileStopped = true;
            }
        } else {
            stoppedSince = -1;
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

        boolean push = forcePush || state != lastPushState || speed != lastPushSpeed;
        if (push) {
            forcePush = false;
            lastPushState = state;
            lastPushSpeed = speed;
            clock.sync(posMs, speed, now);
            LyricBridgeState.setPlayback(posMs, now, speed);
        }
        long idle = idleSince < 0 ? 0 : now - idleSince;
        if (!Prefs.proxyEnabled(this)) {
            releaseProxy();
        } else if (controller == null && (proxy == null || idle >= IDLE_BEFORE_PARK_MS)) {
            parkProxy();
        } else {
            publishProxy(line, posMs, push);
        }

        long next = Long.MAX_VALUE;
        if (active) {
            next = PlaybackClock.untilNextLine(cur, idx, posMs, speed,
                    cur == null ? MAX_TICK_NO_LYRICS_MS : MAX_TICK_MS);
            if (clock.watchingDrift()) {
                next = Math.min(next, PlaybackClock.SUSTAIN_MS);
            }
        } else if (posted) {
            next = stoppedSince + STOPPED_BEFORE_CANCEL_MS - now;
        }
        if (seekPos >= 0) {
            next = Math.min(next, seekAt + SEEK_HOLD_MS - now);
        }
        if (clock.confirmingJump()) {
            next = Math.min(next, PlaybackClock.CONFIRM_MS);
        }
        if (controller == null && proxy != null && proxy.isActive()) {
            next = Math.min(next, IDLE_BEFORE_PARK_MS - idle);
        }
        nextTick = next == Long.MAX_VALUE ? -1 : Math.max(20, next);
    }

    /**
     * プレイヤーがいま出している曲が、こちらの曲と同じか（歌手・曲名・長さで比べる。onTrack と同じ）。
     * 位置が飛んだのに曲が違うなら曲送りで、曲の情報はまもなく onTrack に届く。そこで頭出しの扱いにすると、
     * 前の曲の歌詞を出し直してしまう。同じ曲名の曲が続くこともあるので、曲名だけでは比べない。
     */
    private boolean sameTrackAsPlayer() {
        try {
            MediaMetadata md = controller == null ? null : controller.getMetadata();
            return md == null || trackKeyOf(md).equals(trackKey);
        } catch (Throwable t) {
            return true;
        }
    }

    private static String artistOf(MediaMetadata md) {
        String a = str(md, MediaMetadata.METADATA_KEY_ARTIST);
        return a.isEmpty() ? str(md, MediaMetadata.METADATA_KEY_ALBUM_ARTIST) : a;
    }

    /** 曲を見分けるキー。歌手・曲名・長さ。 */
    private static String trackKeyOf(MediaMetadata md) {
        return artistOf(md) + "\u0000" + str(md, MediaMetadata.METADATA_KEY_TITLE)
                + "\u0000" + md.getLong(MediaMetadata.METADATA_KEY_DURATION);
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

    /**
     * Создаёт медиасессию-двойник и пробрасывает управление реальному плееру.
     *
     * @return true, если сессия только что создана или разбужена и ей нужны все данные заново
     */
    private boolean ensureProxy() {
        if (proxy != null) {
            if (proxy.isActive()) {
                // プレイヤーや設定の切り替えを既存の代理セッションにも反映する
                if (syncProxyTapIntent(false)) {
                    // setSessionActivity だけでは SystemUI のキャッシュが更新されないことがあるため、
                    // タップ先が変わったときだけメタデータも出し直す（jumpGen は変えない）
                    lastMetaSig = "";
                }
                return false;
            }
            // 休止中にプレイヤーや設定が変わっていても、有効化する前に差し替えておく
            syncProxyTapIntent(false);
            proxy.setActive(true);
            lastMetaSig = "";
            return true;
        }
        lastMetaSig = "";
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
                safely("onSeekTo", () -> {
                    if (controller == null) {
                        return;
                    }
                    controller.getTransportControls().seekTo(pos);
                    // Держим новую позицию 1.5 с: плеер ещё отдаёт старое состояние
                    // и откатил бы ползунок и текст назад. Публикуем её сразу и один раз.
                    seekPos = Math.max(0L, pos);
                    seekAt = SystemClock.elapsedRealtime();
                    restartAsNewSong();
                    wake();
                });
            }

            @Override
            public void onStop() {
                fwd(1);
            }
        });
        // ColorOS のロック画面やライブアラートは、このセッションの画面を開く
        syncProxyTapIntent(true);
        proxy.setActive(true);
        return true;
    }

    /**
     * プレイヤーがいない間は代理セッションを休ませる。有効なままだと、
     * イヤホンの再生ボタンをこちらが受け取ってしまい、何も起きない。
     */
    private void parkProxy() {
        stopSilentAudio();
        if (proxy != null && proxy.isActive()) {
            proxy.setActive(false);
        }
    }

    private void releaseProxy() {
        stopSilentAudio();
        if (proxy != null) {
            try {
                proxy.setActive(false);
                proxy.release();
            } catch (Throwable ignored) {
            }
            proxy = null;
        }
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
    private void publishProxy(String line, long posMs, boolean push) {
        String raw = lrcRaw;
        boolean hasLyrics = raw != null && !raw.trim().isEmpty();
        if (!hasLyrics) {
            raw = "";
        }
        // После перезапуска трека метаданные переопубликуются с невидимым
        // маркером (см. dispTitle) - SystemUI видит "новую песню" и заново
        // инициализирует слой текста.
        push |= ensureProxy();
        String head = line != null && !line.isEmpty() ? line : title;
        // タイミング変更の直後は、歌詞があっても一度曲名だけを出す（showAfterBlank 参照）
        boolean showLyrics = hasLyrics && !blankLyrics;
        // 歌詞を出さないときも「歌詞なし」（noLyric）は送らず、曲名の 1 行を送る。
        // noLyric を受け取るとロック画面のパネルが消え、次の曲で歌詞が来ても戻らないことがある
        String published = showLyrics ? raw : Lrc.titleLine(title, artist);

        String sig = trackKey + "\u0000" + (showLyrics ? head : "-") + "\u0000"
                + artUri + "\u0000" + artLoadedFor + "\u0000" + (artBitmap != null) + "\u0000" + artSeq;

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

            // 歌詞の中身か世代が変わったら変える。SystemUI は songId が前回と同じだと歌詞を解析し直さず、
            // 行のない状態を返してパネルを消してしまう（本家 v0.6.1 の調査）。曲を行き来して
            // 同じ曲に戻ったときも、歌詞を入れ直した直後なので変わる
            String lyricsKey = jumpGen + "\u0000" + published;
            if (!lyricsKey.equals(lastLyricsKey)) {
                lastLyricsKey = lyricsKey;
                lyricsSeq++;
            }
            int songId = ((title + artist).hashCode() ^ (lyricsSeq * 7919)) & 0x7fffffff;
            if (!published.isEmpty()) {
                mb.putText("ucar.media.metadata.LYRICS_WHOLE", published);
            }
            mb.putString("lyricInfo", infoJson(title, artist, published, false, songId));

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
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "PUB pos=" + posMs + " lyrics=" + showLyrics + " head=" + head);
            }
        }

        if (push) {
            proxy.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                    .setState(lastPushState, posMs, lastPushSpeed)
                    .build());
        }

        // 歌詞がなければロック画面のパネルも出ないので、無音を流す意味がない。
        // 検索中は、曲が変わるたびに止めて始め直さないよう続けておく。
        if (lastPushState == PlaybackState.STATE_PLAYING
                && (hasLyrics || lyricsStatus == LyricsStatus.SEARCHING)) {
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

    /** MediaSession が受け付ける画像の上限と同じ大きさ。超えた分は公開のたびに OS が縮小する。 */
    private int maxArtPx() {
        return Math.round(320 * getResources().getDisplayMetrics().density);
    }

    /**
     * 大きな画像は受け取ったときに一度だけ縮める。メタデータは歌詞が 1 行進むたびに
     * 公開し直すので、原寸のままだと毎回 OS に縮小させることになる。
     */
    private android.graphics.Bitmap shrinkArt(android.graphics.Bitmap b) {
        int max = maxArtPx();
        if (b == null || Math.max(b.getWidth(), b.getHeight()) <= max) {
            return b;
        }
        try {
            float k = (float) max / Math.max(b.getWidth(), b.getHeight());
            return android.graphics.Bitmap.createScaledBitmap(b,
                    Math.max(1, Math.round(b.getWidth() * k)),
                    Math.max(1, Math.round(b.getHeight() * k)), true);
        } catch (Throwable t) {
            return b;
        }
    }

    private android.graphics.Bitmap decodeArt(byte[] data) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxArtPx()) {
            sample *= 2;
        }
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        return shrinkArt(android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o));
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
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    try (java.io.InputStream in = c.getInputStream()) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0 && bos.size() < MAX_ART_BYTES) {
                            bos.write(buf, 0, n);
                        }
                    }
                    android.graphics.Bitmap bm = decodeArt(bos.toByteArray());
                    if (bm != null) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                // 読み込み中に曲が変わっていたら、別の曲の画像なので捨てる
                                if (want.equals(artUri) && artBitmap == null) {
                                    artBitmap = bm;
                                    artSeq++;
                                    wake();
                                }
                            }
                        });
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
        if (silentAudio != null && silentAudio.isAlive()) {
            return;
        }
        try {
            // Фокус НЕ запрашиваем: он приглушал настоящий плеер (duck).
            // Тихий поток нужен только чтобы система видела активное аудио.
            silentAudio = new SilentAudio();
            silentAudio.start();
            Log.i(TAG, "silent audio started");
        } catch (Throwable t) {
            silentAudio = null;
            Log.w(TAG, "silent audio failed", t);
        }
    }

    private void stopSilentAudio() {
        if (silentAudio != null) {
            silentAudio.end();
            silentAudio = null;
        }
    }

    /**
     * 無音の再生 1 回分。トラックの解放まで自分のスレッドで済ませるので、
     * 止めてすぐ始めても前の回と混ざらない。
     */
    private static final class SilentAudio extends Thread {
        private static final int RATE = 8000;
        /** 4 秒分ためて 2 秒分ずつ書く。CPU を起こす回数を減らすため。 */
        private static final int BUFFER_BYTES = RATE * 2 * 4;

        private final android.media.AudioTrack track;
        private volatile boolean running = true;

        SilentAudio() {
            super("silent-audio");
            int min = android.media.AudioTrack.getMinBufferSize(RATE,
                    android.media.AudioFormat.CHANNEL_OUT_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT);
            track = new android.media.AudioTrack.Builder()
                    .setAudioAttributes(new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new android.media.AudioFormat.Builder()
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(Math.max(min, BUFFER_BYTES))
                    .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                    .build();
        }

        @Override
        public void run() {
            try {
                track.play();
                byte[] zeros = new byte[BUFFER_BYTES / 2];
                while (running) {
                    // 負の値はエラー（オーディオサーバーの再起動など）。抜ければ次の tick で作り直される
                    if (track.write(zeros, 0, zeros.length) < 0) {
                        break;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "silent audio", t);
            } finally {
                track.release();
            }
        }

        /** 書き込み待ちのスレッドは pause で起きて終わる。 */
        void end() {
            running = false;
            try {
                track.pause();
            } catch (IllegalStateException ignored) {
            }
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
            case ERROR:
                return getString(R.string.notif_error);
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
        ensureIntents();

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_lyrics)
                .setContentTitle(head)
                .setContentText(sub)
                .setStyle(new Notification.BigTextStyle().bigText(head).setSummaryText(sub))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                // 歌詞の通知は常に Lyric Bridge を開く。タップ先の設定は代理セッション（メディア通知）だけ
                .setContentIntent(openIntent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT);

        if (!title.isEmpty()) {
            b.addAction(new Notification.Action.Builder(null,
                    getString(R.string.notif_action_search), searchIntent).build());
        }

        try {
            nm.notify(NOTIF_ID, b.build());
            posted = true;
        } catch (Throwable t) {
            Log.w(TAG, "notify", t);
        }
    }

    private void ensureIntents() {
        if (openIntent == null) {
            openIntent = activityIntent(0, null);
            searchIntent = activityIntent(1, SCREEN_SEARCH);
        }
    }

    /** "" なら Lyric Bridge を開く。それ以外は再生中のプレイヤーのパッケージ名。 */
    private String currentTapKey() {
        MediaController c = controller;
        if (c == null || !Prefs.notifTapOpensPlayer(this)) {
            return "";
        }
        return c.getPackageName();
    }

    /**
     * 代理セッション（メディア通知・ライブ通知）のタップ先を最新の状態に合わせる。
     * 設定でプレイヤーを開くと選ばれていれば TapActivity が受け、タップした時点で
     * プレイヤーの再生画面を開く（開けなければ起動画面、それも無理なら Lyric Bridge）。
     *
     * @param force 新規作成したセッションなど、tapKey が同じでも必ず渡し直したいとき true
     */
    private boolean syncProxyTapIntent(boolean force) {
        if (proxy == null) {
            return false;
        }
        ensureIntents();
        String key = currentTapKey();
        boolean changed = tapIntent == null || !key.equals(tapKey);
        if (changed) {
            tapKey = key;
            if (key.isEmpty()) {
                tapIntent = openIntent;
            } else {
                Intent i = new Intent(this, TapActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        .putExtra(TapActivity.EXTRA_PACKAGE, key);
                tapIntent = PendingIntent.getActivity(this, 2, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            }
        }
        if (changed || force) {
            proxy.setSessionActivity(tapIntent);
            return true;
        }
        return false;
    }

    private PendingIntent activityIntent(int requestCode, String screen) {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra(EXTRA_FROM_NOTIFICATION, true);
        if (screen != null) {
            i.putExtra(EXTRA_SCREEN, screen);
        }
        return PendingIntent.getActivity(this, requestCode, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void cancelNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIF_ID);
        }
        posted = false;
        stoppedSince = -1;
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
        for (Watch w : watched.values()) {
            w.stop();
        }
        watched.clear();
        controller = null;
        synchronized (this) {
            cancelFetch();
        }
        LyricBridgeState.clearTrack(); // 残すと、画面の歌詞だけが進み続ける
        fetcher.shutdown();
        releaseProxy();
        cancelNotification();
        super.onDestroy();
    }
}
