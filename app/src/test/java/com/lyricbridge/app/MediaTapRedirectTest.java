package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class MediaTapRedirectTest {

    private static MediaTapRedirect.LaunchSignal signal(
            String action,
            boolean hasLauncherCategory,
            boolean hasMusicAppCategory,
            boolean launchedFromHistory,
            boolean hasSourceBounds,
            boolean hasScreenExtra,
            boolean isFromLyricsNotification,
            boolean isFromOplusSeedling,
            boolean hasMediaSeedlingExtra,
            String referrerPackage,
            String homeLauncherPackage) {
        return new MediaTapRedirect.LaunchSignal(
                action,
                hasLauncherCategory,
                hasMusicAppCategory,
                launchedFromHistory,
                hasSourceBounds,
                hasScreenExtra,
                isFromLyricsNotification,
                isFromOplusSeedling,
                hasMediaSeedlingExtra,
                referrerPackage,
                homeLauncherPackage);
    }

    @Test
    public void oplusSeedlingMediaLaunchRedirects() {
        MediaTapRedirect.LaunchSignal s = signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                true, true, null, "com.android.launcher");
        assertTrue(MediaTapRedirect.shouldRedirect(s));
    }

    @Test
    public void oplusSeedlingWithoutMediaExtraDoesNotRedirect() {
        MediaTapRedirect.LaunchSignal s = signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                true, false, "com.android.launcher", "com.android.launcher");
        assertFalse(MediaTapRedirect.shouldRedirect(s));

        MediaTapRedirect.LaunchSignal noRef = signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                true, false, null, "com.android.launcher");
        assertFalse(MediaTapRedirect.shouldRedirect(noRef));

        // 非メディア Seedling は referrer が Pantanal / Seedling でも Rule 3 へ流さない
        MediaTapRedirect.LaunchSignal pantanal = signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                true, false, "com.oplus.pantanal.ums", "com.android.launcher");
        assertFalse(MediaTapRedirect.shouldRedirect(pantanal));

        MediaTapRedirect.LaunchSignal seedlingRef = signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                true, false, "com.oplus.seedling.service", "com.android.launcher");
        assertFalse(MediaTapRedirect.shouldRedirect(seedlingRef));
    }

    @Test
    public void standardMusicIntentsRedirect() {
        assertTrue(MediaTapRedirect.shouldRedirect(signal(
                MediaTapRedirect.ACTION_MUSIC_PLAYER, false, false, false, false, false, false,
                false, false, null, "com.android.launcher")));
        assertTrue(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, false, true, false, false, false, false,
                false, false, null, "com.android.launcher")));
    }

    @Test
    public void systemUiAndColorOsLiveAlertReferrersRedirectWithoutSourceBounds() {
        String[] referrers = {
                "com.android.systemui",
                "com.coloros.systemui",
                "com.oplus.systemui",
                "com.oplus.systemui.plugins",
                "com.oplus.pantanal",
                "com.oplus.pantanal.ums",
                "com.oplus.seedling",
                "com.oplus.seedling.service",
                "com.oplus.livealert",
                "com.oplus.livealert.service",
        };
        for (String ref : referrers) {
            assertTrue("expected redirect for " + ref, MediaTapRedirect.shouldRedirect(signal(
                    Intent.ACTION_MAIN, true, false, false, false, false, false,
                    false, false, ref, "com.android.launcher")));
            assertTrue("expected systemUi referrer for " + ref,
                    MediaTapRedirect.isSystemUiMediaReferrer(ref, "com.android.launcher"));
        }
        // ドット区切りでない別パッケージ名は弾く
        String[] spoofed = {
                "com.oplus.systemui2",
                "com.oplus.pantanalx",
                "com.oplus.seedlingfoo",
                "com.oplus.livealertbar",
        };
        for (String ref : spoofed) {
            assertFalse("expected no match for " + ref,
                    MediaTapRedirect.isSystemUiMediaReferrer(ref, "com.android.launcher"));
        }
    }

    @Test
    public void partialLauncherAndQsTileIntentsDoNotRedirect() {
        // LyricsTileService.openApp() 相当
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                null, false, false, false, false, false, false,
                false, false, "com.android.systemui", "com.android.launcher")));
        // ACTION_MAIN のみ（CATEGORY_LAUNCHER なし）
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, false, false, false, false, false, false,
                false, false, "com.android.systemui", "com.android.launcher")));
        // CATEGORY_LAUNCHER のみ（ACTION_MAIN なし）
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                null, true, false, false, false, false, false,
                false, false, "com.android.systemui", "com.android.launcher")));
    }

    @Test
    public void homeLauncherAndSourceBoundsDoNotRedirect() {
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, true, false, false, true, false, false,
                false, false, "com.android.systemui", "com.android.launcher")));
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                false, false, "com.android.launcher", "com.android.launcher")));
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, true, false, false, false, false, false,
                false, false, "com.oplus.pantanal.ums", "com.oplus.pantanal.ums")));
    }

    @Test
    public void unrelatedReferrersDoNotRedirect() {
        String[] referrers = {
                null,
                "",
                "   ",
                "com.android.settings",
                "com.android.packageinstaller",
                "com.android.launcher",
        };
        for (String ref : referrers) {
            assertFalse("expected no redirect for " + ref,
                    MediaTapRedirect.isSystemUiMediaReferrer(ref, "com.android.launcher"));
            assertFalse(MediaTapRedirect.shouldRedirect(signal(
                    Intent.ACTION_MAIN, true, false, false, false, false, false,
                    false, false, ref, "com.android.launcher")));
        }
    }

    @Test
    public void exclusionsAlwaysWin() {
        // 履歴復帰
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, true, true, true, false, false, false,
                true, true, "com.android.systemui", "com.android.launcher")));
        // 歌詞の通知本体タップ
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, true, true, false, false, false, true,
                true, true, "com.android.systemui", "com.android.launcher")));
        // 「歌詞を検索」などの画面指定
        assertFalse(MediaTapRedirect.shouldRedirect(signal(
                Intent.ACTION_MAIN, true, true, false, false, true, false,
                true, true, "com.android.systemui", "com.android.launcher")));
    }

    @Test
    public void truthyFlagHandlesBooleanAndString() {
        assertTrue(MediaTapRedirect.isTruthyFlag(Boolean.TRUE));
        assertTrue(MediaTapRedirect.isTruthyFlag("true"));
        assertTrue(MediaTapRedirect.isTruthyFlag("TRUE"));
        assertFalse(MediaTapRedirect.isTruthyFlag(Boolean.FALSE));
        assertFalse(MediaTapRedirect.isTruthyFlag("false"));
        assertFalse(MediaTapRedirect.isTruthyFlag(null));
        assertFalse(MediaTapRedirect.isTruthyFlag(1));
    }

    @Test
    public void mediaSeedlingKeyDetection() {
        assertTrue(MediaTapRedirect.hasMediaSeedlingKey(Collections.singletonList("mediaId")));
        assertTrue(MediaTapRedirect.hasMediaSeedlingKey(Collections.singletonList("playerId")));
        assertTrue(MediaTapRedirect.hasMediaSeedlingKey(Collections.singletonList("cardMediaPlayerId")));
        assertFalse(MediaTapRedirect.hasMediaSeedlingKey(
                Collections.singletonList(MediaTapRedirect.EXTRA_OPLUS_SEEDLING)));
        assertFalse(MediaTapRedirect.hasMediaSeedlingKey(
                Arrays.asList("from_notification", "screen")));
        assertFalse(MediaTapRedirect.hasMediaSeedlingKey(Collections.emptyList()));
    }

    @Test
    public void extractReferrerPackageFromStringParsesAndroidAppAndPlainPackage() {
        assertEquals("com.android.systemui",
                MediaTapRedirect.extractReferrerPackageFromString("android-app://com.android.systemui"));
        assertEquals("com.oplus.pantanal.ums",
                MediaTapRedirect.extractReferrerPackageFromString("android-app://com.oplus.pantanal.ums/path?x=1"));
        assertEquals("com.oplus.seedling.service",
                MediaTapRedirect.extractReferrerPackageFromString("com.oplus.seedling.service"));
        assertNull(MediaTapRedirect.extractReferrerPackageFromString("https://example.com/foo"));
        assertNull(MediaTapRedirect.extractReferrerPackageFromString("android-app://"));
        assertNull(MediaTapRedirect.extractReferrerPackageFromString(""));
        assertNull(MediaTapRedirect.extractReferrerPackageFromString("   "));
        assertNull(MediaTapRedirect.extractReferrerPackageFromString(null));
    }
}
