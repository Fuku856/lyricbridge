package com.lyricbridge.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Один экран: статус доступа + кнопки включения. Без AndroidX и layout-файлов. */
public class MainActivity extends Activity {

    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("LyricBridge");
        title.setTextSize(24);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(0, dp(16), 0, dp(16));
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button access = new Button(this);
        access.setText("1. Дать доступ к уведомлениям");
        access.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } catch (Throwable t) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
            }
        });
        root.addView(access);

        Button perms = new Button(this);
        perms.setText("2. Разрешить уведомления");
        perms.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askNotifications();
            }
        });
        root.addView(perms);

        android.widget.CheckBox cb = new android.widget.CheckBox(this);
        cb.setText("Публиковать текст как медиасессию");
        final android.content.SharedPreferences sp = getSharedPreferences("cfg", MODE_PRIVATE);
        cb.setChecked(sp.getBoolean("proxy", false));
        cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                sp.edit().putBoolean("proxy", v).apply();
            }
        });
        root.addView(cb);

        TextView help = new TextView(this);        help.setTextSize(13);
        help.setPadding(0, dp(24), 0, 0);
        help.setText("После обоих шагов включите трек в любом плеере — "
                + "на экране блокировки появится строка текста.\n\n"
                + "Текст берётся из открытой базы lrclib.net по исполнителю "
                + "и названию, которые плеер отдаёт системе. Root не нужен.");
        root.addView(help);

        Button rebind = new Button(this);
        rebind.setText("Перепривязать службу");
        rebind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestRebind();
                android.widget.Toast.makeText(MainActivity.this,
                        "Запрошена перепривязка…", android.widget.Toast.LENGTH_SHORT).show();
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        new Runnable() {
                            @Override
                            public void run() {
                                if (MediaListener.connected) {
                                    android.widget.Toast.makeText(MainActivity.this,
                                            "Служба подключена", android.widget.Toast.LENGTH_SHORT).show();
                                    refreshStatus();
                                } else {
                                    // ColorOS игнорирует requestRebind - ведём в настройки,
                                    // там тумблер работает всегда.
                                    try {
                                        startActivity(new Intent(
                                                Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        }, 2500);
            }
        });
        root.addView(rebind);

        Button tg = new Button(this);
        tg.setText("@shadow1_bonnie — Telegram");
        tg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://t.me/shadow1_bonnie"));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {
                }
            }
        });
        root.addView(tg);

        TextView credit = new TextView(this);
        credit.setText("LyricBridge v0.4 Beta - made by @shadow1_bonnie");
        credit.setTextSize(13);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, dp(20), 0, 0);
        root.addView(credit);

        setContentView(root);
        askNotifications();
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

    /**
     * Просим систему перепривязать наш слушатель. Без этого после обновления
     * приложения ColorOS его не поднимает, и всё «оживает» только после
     * очистки данных.
     */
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

        status.setText("Доступ к уведомлениям: " + (listener ? "ВКЛ" : "ВЫКЛ")
                + "\nУведомления: " + (notif ? "ВКЛ" : "ВЫКЛ")
                + "\nСлужба: " + (bound ? "подключена" : "НЕ подключена")
                + (listener && notif && bound
                    ? "\n\nГотово — включите музыку."
                    : (listener && !bound
                        ? "\n\nВыключите и снова включите доступ к уведомлениям — ColorOS не привязывает службу после обновления."
                        : "\n\nНужны все три пункта.")));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
