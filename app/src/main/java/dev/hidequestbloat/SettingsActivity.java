package dev.hidequestbloat;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Small standalone settings screen: three switches, a permission shortcut and a short note.
 * Values live in Settings.System because the hooked Quest processes cannot read this app's
 * private SharedPreferences.
 */
public class SettingsActivity extends Activity {

    private static final int SU_TIMEOUT_SEC = 8;

    private boolean syncing = false;
    private TextView status;
    private Switch profileSwitch;
    private Switch callBarSwitch;
    private Switch debugSwitch;
    private Switch librarySwitch;
    private Switch batterySwitch;
    private Switch batteryIconSwitch;
    private Switch notificationsSwitch;
    private Switch passthroughSwitch;
    private Button grantButton;
    private TextView grantNote;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncSwitches();
        updatePermission();
    }

    private boolean ru() {
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    private String t(String ru, String en) {
        return ru() ? ru : en;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, float sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        return tv;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text("HideQuestBloat", 26, true);
        root.addView(title);

        String version = "";
        try {
            version = "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            // best effort
        }
        TextView subtitle = text(t("Хуки для Horizon OS", "Hooks for Horizon OS") + "  " + version, 14, false);
        subtitle.setTextColor(0xFF888888);
        root.addView(subtitle, lp(4));

        root.addView(text(t(
                        "Скрывает кнопку профиля и плашку звонка в System UX. "
                                + "Полоски «—/✕» у окон не затрагиваются.",
                        "Hides the profile button and the call bar in System UX. "
                                + "The per-window \"— / ✕\" controls are not touched."),
                14, false), lp(16));

        profileSwitch = addSwitchRow(root,
                t("Скрыть кнопку профиля", "Hide profile button"),
                t("Аватар в док-баре System UX.", "Avatar in the System UX dock bar."),
                Keys.HIDE_PROFILE);

        batterySwitch = addSwitchRow(root,
                t("Батарея в процентах", "Battery percentage"),
                t("Показывает процент справа от иконки батареи.",
                        "Shows the percentage next to the battery icon."),
                Keys.BATTERY_PERCENT);

        batteryIconSwitch = addSwitchRow(root,
                t("Скрыть иконку батареи", "Hide battery icon"),
                t("Оставляет только процент (работает вместе с пунктом выше).",
                        "Keeps only the percentage (works together with the item above)."),
                Keys.HIDE_BATTERY_ICON);

        notificationsSwitch = addSwitchRow(root,
                t("Скрыть кнопку уведомлений", "Hide notifications button"),
                t("Убирает кнопку уведомлений из дока.",
                        "Removes the notifications button from the dock."),
                Keys.HIDE_NOTIFICATIONS);

        passthroughSwitch = addSwitchRow(root,
                t("Скрыть passthrough", "Hide passthrough"),
                t("Убирает кнопку passthrough из дока.",
                        "Removes the passthrough button from the dock."),
                Keys.HIDE_PASSTHROUGH);

        callBarSwitch = addSwitchRow(root,
                t("Скрыть плашку звонка", "Hide call bar"),
                t("Скрывает только известные id; настоящие id подтверждаются по логу.",
                        "Hides known ids only; the real ids are confirmed from the log."),
                Keys.HIDE_CALLBAR);

        librarySwitch = addSwitchRow(root,
                t("Кнопка «Библиотека»", "Library button"),
                t("Нажатие — Lightning Launcher, удержание — библиотека.",
                        "Tap opens Lightning Launcher, long press opens the Library."),
                Keys.LIBRARY_REMAP);

        debugSwitch = addSwitchRow(root,
                t("Логировать id view", "Log view ids"),
                t("Один дамп дерева при каждом resume, тег HideQuestBloat.",
                        "One view tree dump per resume, tag HideQuestBloat."),
                Keys.DEBUG_VIEWS);

        Button restart = new Button(this);
        restart.setText(t("Перезапустить System UX", "Restart System UX"));
        restart.setOnClickListener(v -> {
            restart.setEnabled(false);
            status.setText(t("Перезапускаю System UX…", "Restarting System UX…"));
            new Thread(() -> {
                final boolean ok = restartSystemUx();
                runOnUiThread(() -> {
                    restart.setEnabled(true);
                    status.setText(ok
                            ? t("System UX перезапущен.", "System UX restarted.")
                            : t("Не удалось перезапустить. Нужен root (su).",
                                "Restart failed. Root (su) is required."));
                });
            }).start();
        });
        root.addView(restart, lp(20));

        grantButton = new Button(this);
        grantButton.setText(t("Разрешить изменение системных настроек",
                "Allow modifying system settings"));
        grantButton.setOnClickListener(v -> openWriteSettings());
        root.addView(grantButton, lp(20));

        grantNote = text(t(
                        "Без этого разрешения переключатели пробуют сохраниться через su. "
                                + "На гарнитуре удобнее выдать разрешение один раз.",
                        "Without this permission the switches try to save through su. "
                                + "On the headset it is easier to grant the permission once."),
                13, false);
        grantNote.setTextColor(0xFF888888);
        root.addView(grantNote, lp(6));

        status = text("", 14, false);
        status.setPadding(0, dp(16), 0, 0);
        root.addView(status);

        TextView note = text(t(
                        "1. Включи модуль в LSPosed/Vector и добавь в область com.oculus.systemux "
                                + "и com.oculus.vrshell.\n"
                                + "2. Переключи нужное и перезапусти System UX (или гарнитуру).\n"
                                + "3. Логи: adb logcat -s HideQuestBloat или журнал LSPosed.",
                        "1. Enable the module in LSPosed/Vector and add com.oculus.systemux and "
                                + "com.oculus.vrshell to the scope.\n"
                                + "2. Flip the switches and restart System UX (or the headset).\n"
                                + "3. Logs: adb logcat -s HideQuestBloat or the LSPosed log."),
                13, false);
        note.setTextColor(0xFF888888);
        root.addView(note, lp(20));

        return scroll;
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private Switch addSwitchRow(LinearLayout root, String title, String subtitle, final String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(14), 0, dp(14));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(text(title, 18, true));
        TextView sub = text(subtitle, 13, false);
        sub.setTextColor(0xFF888888);
        column.addView(sub);
        row.addView(column, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(this);
        sw.setShowText(false);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.setMarginStart(dp(12));
        row.addView(sw, swLp);

        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (syncing) return;
                final int value = checked ? 1 : 0;
                button.setEnabled(false);
                new Thread(() -> {
                    final boolean ok = writeSetting(key, value);
                    runOnUiThread(() -> {
                        button.setEnabled(true);
                        if (!ok) {
                            syncing = true;
                            button.setChecked(!checked);
                            syncing = false;
                            status.setText(t("Не удалось сохранить. Выдай разрешение или root.",
                                    "Could not save. Grant the permission or root."));
                        } else {
                            status.setText(t("Сохранено. Перезапусти System UX.",
                                    "Saved. Restart System UX."));
                        }
                        updatePermission();
                    });
                }).start();
            }
        });

        row.setOnClickListener(v -> sw.toggle());
        root.addView(row);
        return sw;
    }

    private void syncSwitches() {
        syncing = true;
        if (profileSwitch != null) profileSwitch.setChecked(Prefs.read(this, Keys.HIDE_PROFILE) == 1);
        if (callBarSwitch != null) callBarSwitch.setChecked(Prefs.read(this, Keys.HIDE_CALLBAR) == 1);
        if (batterySwitch != null) batterySwitch.setChecked(Prefs.read(this, Keys.BATTERY_PERCENT) == 1);
        if (batteryIconSwitch != null) {
            batteryIconSwitch.setChecked(Prefs.read(this, Keys.HIDE_BATTERY_ICON) == 1);
        }
        if (notificationsSwitch != null) {
            notificationsSwitch.setChecked(Prefs.read(this, Keys.HIDE_NOTIFICATIONS) == 1);
        }
        if (passthroughSwitch != null) {
            passthroughSwitch.setChecked(Prefs.read(this, Keys.HIDE_PASSTHROUGH) == 1);
        }
        if (debugSwitch != null) debugSwitch.setChecked(Prefs.read(this, Keys.DEBUG_VIEWS) == 1);
        if (librarySwitch != null) {
            librarySwitch.setChecked(Prefs.read(this, Keys.LIBRARY_REMAP, 1) == 1);
        }
        syncing = false;
    }

    private void updatePermission() {
        boolean can = Settings.System.canWrite(this);
        if (grantButton != null) grantButton.setVisibility(can ? View.GONE : View.VISIBLE);
        if (grantNote != null) grantNote.setVisibility(can ? View.GONE : View.VISIBLE);
    }

    private void openWriteSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {
                status.setText(t("Настройки не открылись. Выдай разрешение через adb.",
                        "Settings did not open. Grant the permission through adb."));
            }
        }
    }

    private boolean writeSetting(String key, int value) {
        if (Settings.System.canWrite(this)) {
            try {
                Settings.System.putInt(getContentResolver(), key, value);
            } catch (Throwable ignored) {
                // fall through to su
            }
        }
        if (Prefs.read(this, key) == value) return true;
        return writeViaSu(key, value);
    }

    /**
     * Kills the SystemUX process; the system restarts it with the module loaded. The dock comes
     * back in a few seconds, so nothing else needs to be touched.
     */
    private boolean restartSystemUx() {
        if (runSu("killall com.oculus.systemux")) return true;
        // killall may be missing from the ROM's toybox: fall back to pidof + kill.
        String pids = execSu("pidof com.oculus.systemux");
        if (pids == null) return false;
        pids = pids.trim();
        if (pids.isEmpty()) return true;
        for (String pid : pids.split("\\s+")) {
            if (!pid.matches("\\d+")) continue;
            runSu("kill -9 " + pid);
        }
        return true;
    }

    private boolean runSu(String cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            if (!p.waitFor(SU_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                p.destroy();
                return false;
            }
            return true;
        } catch (Throwable t) {
            if (p != null) p.destroy();
            return false;
        }
    }

    private String execSu(String cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            if (!p.waitFor(SU_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                p.destroy();
                return null;
            }
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            if (p != null) p.destroy();
            return null;
        }
    }

    private boolean writeViaSu(String key, int value) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "settings put system " + key + " " + value)
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            if (!p.waitFor(SU_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                p.destroy();
                return false;
            }
        } catch (Throwable t) {
            if (p != null) p.destroy();
            return false;
        }
        return Prefs.read(this, key) == value;
    }
}
