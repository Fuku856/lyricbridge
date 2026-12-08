package com.lyricbridge.app;

public final class Test {
    public static void main(String[] args) {
        check("Tracktor Bowling", "Ustala", 282, true);
        check("Tracktor Bowling", "Cherta", 0, false);
        check("Tracktor Bowling", "Cherta", 250, false);
        check("Nervepitch", "Stitches", 0, null);
    }

    private static void check(String artist, String title, long dur, Object expect) {
        long t0 = System.currentTimeMillis();
        String out = LyricsApi.fetch(artist, title, dur);
        long ms = System.currentTimeMillis() - t0;
        boolean found = out != null && !out.trim().isEmpty();
        String verdict;
        if (expect == null) {
            verdict = "n/a";
        } else if (((Boolean) expect) == found) {
            verdict = "OK";
        } else {
            verdict = "ПРОВАЛ (ждали " + expect + ")";
        }
        String sample = "";
        if (found) {
            String[] lines = out.split("\n");
            sample = lines[Math.min(1, lines.length - 1)];
            if (sample.length() > 60) {
                sample = sample.substring(0, 60);
            }
        }
        System.out.println(String.format("%-22s %-10s dur=%-4d found=%-5s %dms  %s  %s",
                artist, title, dur, found, ms, verdict, found ? "| " + sample : ""));
    }
}
