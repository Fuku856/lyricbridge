import io

p = r'src\com\lyricbridge\app\MediaListener.java'
s = io.open(p, encoding='utf-8').read()

# 1) вынести загрузку текста в метод
start = '        final String fa = a;'
end = '        }, "lyrics-fetch").start();\n'
i = s.index(start)
j = s.index(end, i) + len(end)
s = s[:i] + '        fetchLyrics(a, t, durMs > 0 ? durMs / 1000L : 0L);\n' + s[j:]

# 2) детектор перезапуска -> полный цикл "новая песня"
js = s.index('                forcePush = true;\n                jumpGen++;')
je = s.index('                }, 700);\n', js) + len('                }, 700);\n')
s = s[:js] + '                restartAsNewSong();\n' + s[je:]

# 3) методы
anchor = '    /** Диагностика'
methods = '''    private int fetchGen;

    /** Загружает текст трека: кэш -> сеть -> публикация. */
    private void fetchLyrics(final String fa, final String ft, final long fsec) {
        final int myGen = ++fetchGen;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String raw = readCache(fa, ft, fsec);
                if (raw == null) {
                    raw = LyricsApi.fetch(fa, ft, fsec);
                    if (raw != null) {
                        writeCache(fa, ft, fsec, raw);
                    }
                }
                List<Lrc.Line> parsed = Lrc.parse(raw);
                if (parsed.size() > 0 && parsed.get(0).timeMs > 0) {
                    raw = "[00:00.00]" + ft + "\\n" + raw;
                    parsed = Lrc.parse(raw);
                }
                synchronized (MediaListener.this) {
                    if (myGen != fetchGen) {
                        return;
                    }
                    lines = parsed.isEmpty() ? null : parsed;
                    lrcRaw = parsed.isEmpty() ? null : raw;
                    status = parsed.isEmpty() ? "\\u0422\\u0435\\u043a\\u0441\\u0442 \\u043d\\u0435 \\u043d\\u0430\\u0439\\u0434\\u0435\\u043d" : "";
                }
            }
        }, "lyrics-fetch").start();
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

'''
s = s.replace(anchor, methods + anchor, 1)

io.open(p, 'w', encoding='utf-8').write(s)
print('refactor done, len', len(s))
