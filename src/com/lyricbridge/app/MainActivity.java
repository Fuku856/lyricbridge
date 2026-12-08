package com.lyricbridge.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Один экран: язык, статус, разрешения, перепривязка, ссылки. Без AndroidX. */
public class MainActivity extends Activity {

    private static final String PREFS = "cfg";

    private TextView title;
    private TextView status;
    private TextView help;
    private TextView credit;
    private Button btnLang;
    private Button btnAccess;
    private Button btnPerms;
    private Button btnRebind;
    private Button btnTg;
    private Button btnGh;
    private CheckBox cb;

    private String lang = "ru";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Android 15 по умолчанию рисует контент под строкой статуса — возвращаем
        // нормальные отступы, иначе верхняя панель перекрывает первые элементы.
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(true);
        }
        lang = prefs().getString("lang", "ru");
        buildUi();
        applyLang();
        askNotifications();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private String t(String ru, String en) {
        return "en".equals(lang) ? en : ru;
    }

    private void buildUi() {
        int pad = dp(20);
        // Android 15 принудительно рисует под системными панелями, а
        // setDecorFitsSystemWindows() там игнорируется - добавляем отступы сами.
        int statusBar = dimen("status_bar_height", dp(24));
        int navBar = dimen("navigation_bar_height", dp(16));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad + statusBar, pad, pad + navBar);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        title = new TextView(this);
        title.setTextSize(24);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        // --- выбор языка: одна кнопка-переключатель ---
        btnLang = new Button(this);
        btnLang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLang("ru".equals(lang) ? "en" : "ru");
            }
        });
        root.addView(btnLang);

        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(0, dp(8), 0, dp(16));
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        btnAccess = new Button(this);
        btnAccess.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } catch (Throwable t) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
            }
        });
        root.addView(btnAccess);

        btnPerms = new Button(this);
        btnPerms.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askNotifications();
            }
        });
        root.addView(btnPerms);

        btnRebind = new Button(this);
        btnRebind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rebindNow();
            }
        });
        root.addView(btnRebind);

        cb = new CheckBox(this);
        cb.setChecked(prefs().getBoolean("proxy", true));
        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean v) {
                prefs().edit().putBoolean("proxy", v).apply();
            }
        });
        root.addView(cb);

        help = new TextView(this);
        help.setTextSize(13);
        help.setPadding(0, dp(20), 0, 0);
        root.addView(help);

        btnTg = new Button(this);
        btnTg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl("https://t.me/shadow1_bonnie");
            }
        });
        root.addView(btnTg);

        btnGh = new Button(this);
        btnGh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl("https://github.com/ShadowBonn21");
            }
        });
        root.addView(btnGh);

        credit = new TextView(this);
        credit.setTextSize(13);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, dp(20), 0, 0);
        credit.setText("LyricBridge v0.4 Beta - made by @shadow1_bonnie");
        root.addView(credit);

        setContentView(root);
    }

    private void setLang(String code) {
        lang = code;
        prefs().edit().putString("lang", code).apply();
        applyLang();
    }

    private void applyLang() {
        title.setText("LyricBridge");
        btnLang.setText(t("[ RU ]  →  EN", "RU  ←  [ EN ]"));

        btnAccess.setText(t("1. Дать доступ к уведомлениям", "1. Grant notification access"));
        btnPerms.setText(t("2. Разрешить уведомления", "2. Allow notifications"));
        btnRebind.setText(t("Перепривязать службу", "Rebind service"));
        cb.setText(t("Публиковать текст как медиасессию", "Publish lyrics as media session"));
        btnTg.setText("Telegram — @shadow1_bonnie");
        btnGh.setText("GitHub — ShadowBonn21");

        help.setText(t(
                "Включите трек в любом плеере и заблокируйте экран — текст появится на локскрине.\n\n"
                        + "Текст берётся из открытой базы lrclib.net по исполнителю и названию, "
                        + "которые плеер отдаёт системе, либо из метаданных самого плеера. Root не нужен.",
                "Play a track in any player and lock the screen — the lyrics appear on the lockscreen.\n\n"
                        + "Lyrics come from the open lrclib.net database, matched by the artist and title "
                        + "the player reports to the system, or straight from the player's own metadata. "
                        + "No root required."));

        refreshStatus();
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void rebindNow() {
        requestRebind();
        Toast.makeText(this, t("Запрошена перепривязка…", "Rebind requested…"), Toast.LENGTH_SHORT).show();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (MediaListener.connected) {
                    Toast.makeText(MainActivity.this,
                            t("Служба подключена", "Service connected"), Toast.LENGTH_SHORT).show();
                    refreshStatus();
                } else {
                    // ColorOS игнорирует requestRebind — ведём в настройки, там тумблер работает.
                    try {
                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, 2500);
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        requestRebind();
        refreshStatus();
    }

    /** Просим систему перепривязать слушатель (ColorOS часто игнорирует, но пробуем). */
    private void requestRebind() {
        try {
            android.service.notification.NotificationListenerService.requestRebind(
                    new android.content.ComponentName(this, MediaListener.class));
        } catch (Throwable ignored) {
        }
    }

    private void refreshStatus() {
        if (status == null) {
            return;
        }
        boolean listener = false;
        try {
            String flat = Settings.Secure.getString(
                    getContentResolver(), "enabled_notification_listeners");
            listener = flat != null && flat.contains(getPackageName());
        } catch (Throwable ignored) {
        }
        boolean notif = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        boolean bound = MediaListener.connected;

        String on = t("ВКЛ", "ON");
        String off = t("ВЫКЛ", "OFF");

        StringBuilder sb = new StringBuilder();
        sb.append(t("Доступ к уведомлениям: ", "Notification access: ")).append(listener ? on : off);
        sb.append("\n").append(t("Уведомления: ", "Notifications: ")).append(notif ? on : off);
        sb.append("\n").append(t("Служба: ", "Service: "))
                .append(bound ? t("подключена", "connected") : t("НЕ подключена", "not connected"));

        if (listener && notif && bound) {
            sb.append("\n\n").append(t("Готово — включите музыку.", "Ready — play some music."));
        } else if (listener && !bound) {
            sb.append("\n\n").append(t(
                    "Нажмите «Перепривязать службу» выше, чтобы поднять её.",
                    "Press \u00abRebind service\u00bb above to bring it up."));
        } else {
            sb.append("\n\n").append(t("Нужны все три пункта.", "All three items are required."));
        }
        status.setText(sb.toString());
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Высота системной панели из ресурсов Android. */
    private int dimen(String name, int fallback) {
        try {
            int id = getResources().getIdentifier(name, "dimen", "android");
            if (id > 0) {
                return getResources().getDimensionPixelSize(id);
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }
}
