package dev.hidequestbloat;

import android.app.Activity;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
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
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Standalone settings screen for dock, pause-card and diagnostic options.
 * Values live in Settings.System because the hooked Quest processes cannot read this app's
 * private SharedPreferences.
 */
public class SettingsActivity extends Activity {

    private static final int SU_TIMEOUT_SEC = 8;

    private boolean syncing = false;
    private TextView status;
    private Switch profileSwitch;
    private Switch callBarSwitch;
    private Switch librarySwitch;
    private Switch batterySwitch;
    private Switch batteryIconSwitch;
    private Switch notificationsSwitch;
    private Switch notificationBadgeSwitch;
    private Switch passthroughSwitch;
    private Switch logsSwitch;
    private Switch destinationCardSwitch;
    private Switch moduleSwitch;
    private Switch systemUxSwitch;
    private Switch vrShellSwitch;
    private Button grantButton;
    private TextView grantNote;
    private SeekBar pinLimitSeek;
    private TextView pinLimitValue;
    private Button languageButton;
    private Switch pathwaySwitch;
    private Button pathwayApplyButton;
    private Button pathwayRestoreButton;
    private Button pathwayCopyLogsButton;
    private String lastPathwayDiagnostic = "";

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
        String language = getSharedPreferences("settings", MODE_PRIVATE)
                .getString("language", "");
        if ("ru".equals(language)) return true;
        if ("en".equals(language)) return false;
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    private void updateLanguageButton() {
        if (languageButton != null) {
            languageButton.setText(ru() ? "Язык: Русский" : "Language: English");
        }
    }

    private void chooseLanguage() {
        final String[] labels = {"Русский", "English"};
        final String[] values = {"ru", "en"};
        int selected = ru() ? 0 : 1;
        new android.app.AlertDialog.Builder(this)
                .setTitle(t("Язык приложения", "App language"))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    getSharedPreferences("settings", MODE_PRIVATE).edit()
                            .putString("language", values[which]).apply();
                    dialog.dismiss();
                    recreate();
                })
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .show();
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
        root.setPadding(dp(14), dp(12), dp(14), dp(16));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Compact header: title and version on one line, no long intro paragraph.
        String version = "";
        try {
            version = "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            // best effort
        }
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.BOTTOM);
        header.addView(text("HideQuestBloat", 22, true));
        TextView versionText = text("  " + version, 12, false);
        versionText.setTextColor(0xFF888888);
        header.addView(versionText);
        header.addView(new View(this), new LinearLayout.LayoutParams(
                0, 1, 1f));
        languageButton = new Button(this);
        languageButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        languageButton.setOnClickListener(v -> chooseLanguage());
        header.addView(languageButton);
        updateLanguageButton();
        root.addView(header);

        moduleSwitch = addSwitchRow(root,
                t("Главный выключатель модуля", "Enable HideQuestBloat"),
                t("По умолчанию выключен. Без него никакие хуки не устанавливаются.",
                        "Off by default. No hooks are installed while this is off."),
                Keys.MODULE_ENABLED);

        systemUxSwitch = addSwitchRow(root,
                t("Изменения System UX", "System UX hooks"),
                t("Отдельное разрешение на изменение системной оболочки. По умолчанию выключено.",
                        "Explicit permission to modify the system shell. Off by default."),
                Keys.SYSTEMUX_ENABLED);

        vrShellSwitch = addSwitchRow(root,
                t("Изменения VrShell", "VrShell hooks"),
                t("Отдельное разрешение на хуки VrShell. По умолчанию выключено.",
                        "Explicit permission for VrShell hooks. Off by default."),
                Keys.VRSHELL_ENABLED);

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

        notificationBadgeSwitch = addSwitchRow(root,
                t("Скрыть счётчик непрочитанных", "Hide unread counter"),
                t("Убирает бейдж со счётчиком на кнопке уведомлений.",
                        "Hides the unread-count badge on the notifications button."),
                Keys.HIDE_NOTIFICATION_BADGE);

        passthroughSwitch = addSwitchRow(root,
                t("Скрыть passthrough", "Hide passthrough"),
                t("Убирает кнопку passthrough из дока.",
                        "Removes the passthrough button from the dock."),
                Keys.HIDE_PASSTHROUGH);

        callBarSwitch = addSwitchRow(root,
                t("Скрыть плашку звонка", "Hide call banner"),
                t("Скрывает плавающую точку-индикатор звонка, которая обычно постоянно находится перед глазами.",
                        "Hides the floating call indicator dot that normally stays in your field of view."),
                Keys.HIDE_CALLBAR);

        librarySwitch = addSwitchRow(root,
                t("Кнопка «Библиотека»", "Library button"),
                t("Нажатие — Lightning Launcher, удержание — библиотека.",
                        "Tap opens Lightning Launcher, long press opens the Library."),
                Keys.LIBRARY_REMAP);

        destinationCardSwitch = addSwitchRow(root,
                t("Прозрачная заглушка паузы", "Transparent pause placeholder"),
                t("Убирает цветной фон и затемняющий слой карточки. Выключи, чтобы вернуть обычный вид.",
                        "Removes the pause card's coloured surface and dark image overlay. Turn off to restore the original appearance."),
                Keys.TRANSPARENT_DESTINATION_CARD);

        addVrshellPathwayControls(root);
        addPinLimitControl(root);

        logsSwitch = addSwitchRow(root,
                t("Диагностические логи", "Diagnostic logging"),
                t("По умолчанию выключены. Включай только для поиска проблем; выключение останавливает новые записи.",
                        "Off by default. Enable only when troubleshooting; turning this off stops new log entries."),
                Keys.DIAGNOSTIC_LOGS);

        // Deliberately no force-stop/restart button: restarting System UX from here
        // previously left the headset without a working shell. Use a normal headset reboot.
        grantButton = new Button(this);
        grantButton.setText(t("Разрешить запись настроек", "Allow settings write"));
        grantButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        grantButton.setOnClickListener(v -> openWriteSettings());
        root.addView(grantButton, lp(12));

        grantNote = text(t("Разрешение на запись системных настроек (иначе через su).",
                        "System settings write permission (otherwise su)."),
                12, false);
        grantNote.setTextColor(0xFF888888);
        root.addView(grantNote, lp(4));

        status = text("", 13, false);
        status.setPadding(0, dp(8), 0, 0);
        root.addView(status);

        TextView note = text(t(
                        "Область LSPosed: com.oculus.systemux, com.oculus.vrshell.",
                        "LSPosed scope: com.oculus.systemux, com.oculus.vrshell."),
                12, false);
        note.setTextColor(0xFF888888);
        root.addView(note, lp(10));

        return scroll;
    }

    /** In-app patcher for the VrShell launch transition. No PC or external resource file needed. */
    private void addVrshellPathwayControls(LinearLayout root) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(12), 0, dp(10));

        section.addView(text(t("Анимация загрузки VrShell", "VrShell loading animation"), 16, true));
        TextView subtitle = text(t(
                "Тёмный фон #121214 и скрытие боковых потоков. Логотип, три точки и частицы сохраняются.",
                "Dark #121214 background and hidden side streams. The logo, three dots and particles stay unchanged."),
                11, false);
        subtitle.setTextColor(0xFF888888);
        section.addView(subtitle);

        pathwaySwitch = new Switch(this);
        pathwaySwitch.setText(t("Изменить анимацию", "Modify loading animation"));
        pathwaySwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pathwaySwitch.setChecked(Prefs.read(this, Keys.VRSHELL_PATHWAY_ENABLED, 0) == 1);
        pathwaySwitch.setOnCheckedChangeListener((button, checked) ->
                getSharedPreferences("settings", MODE_PRIVATE).edit()
                        .putBoolean("vrshell_pathway_enabled", checked).apply());
        section.addView(pathwaySwitch, lp(4));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);

        pathwayApplyButton = new Button(this);
        pathwayApplyButton.setText(t("Применить", "Apply"));
        pathwayApplyButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pathwayApplyButton.setOnClickListener(v -> {
            if (pathwaySwitch == null || !pathwaySwitch.isChecked()) {
                status.setText(t("Сначала включи «Изменить анимацию».",
                        "Enable “Modify loading animation” first."));
                return;
            }
            runPathwayOperation(true);
        });
        buttons.addView(pathwayApplyButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        pathwayRestoreButton = new Button(this);
        pathwayRestoreButton.setText(t("Вернуть оригинал", "Restore original"));
        pathwayRestoreButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pathwayRestoreButton.setOnClickListener(v -> runPathwayOperation(false));
        LinearLayout.LayoutParams restoreLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        restoreLp.setMarginStart(dp(8));
        buttons.addView(pathwayRestoreButton, restoreLp);
        section.addView(buttons, lp(2));

        Button pathwayCheckButton = new Button(this);
        pathwayCheckButton.setText(t("Проверить перехват VrShell", "Check VrShell hook"));
        pathwayCheckButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pathwayCheckButton.setOnClickListener(v -> {
            pathwayCheckButton.setEnabled(false);
            status.setText(t("Читаю состояние перехватчика…", "Reading hook status…"));
            new Thread(() -> {
                String diagnostic = VrshellPathway.getRuntimeStatus();
                runOnUiThread(() -> {
                    pathwayCheckButton.setEnabled(true);
                    lastPathwayDiagnostic = t("Диагностика VrShell:\\n", "VrShell diagnostics:\\n") + diagnostic;
                    status.setText(lastPathwayDiagnostic);
                    if (pathwayCopyLogsButton != null) pathwayCopyLogsButton.setEnabled(!lastPathwayDiagnostic.isEmpty());
                });
            }, "hqb-vrshell-status").start();
        });
        section.addView(pathwayCheckButton, lp(2));

        pathwayCopyLogsButton = new Button(this);
        pathwayCopyLogsButton.setText(t("Скопировать логи", "Copy logs"));
        pathwayCopyLogsButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pathwayCopyLogsButton.setEnabled(false);
        pathwayCopyLogsButton.setOnClickListener(v -> {
            if (lastPathwayDiagnostic == null || lastPathwayDiagnostic.isEmpty()) {
                status.setText(t("Сначала нажми «Проверить перехват VrShell».",
                        "Run “Check VrShell hook” first."));
                return;
            }
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("HideQuestBloat VrShell logs",
                        lastPathwayDiagnostic));
                status.setText(t("Логи скопированы. Теперь просто вставь их в чат.",
                        "Logs copied. You can now paste them into the chat."));
            } else {
                status.setText(t("Не удалось открыть буфер обмена.",
                        "Could not access the clipboard."));
            }
        });
        section.addView(pathwayCopyLogsButton, lp(2));

        View divider = new View(this);
        divider.setBackgroundColor(0x22888888);
        section.addView(divider, lp(8));
        root.addView(section);
    }

    private void runPathwayOperation(boolean enable) {
        if (pathwayApplyButton != null) pathwayApplyButton.setEnabled(false);
        if (pathwayRestoreButton != null) pathwayRestoreButton.setEnabled(false);
        status.setText(enable
                ? t("Подготавливаю ресурс VrShell на устройстве…", "Preparing the VrShell resource on-device…")
                : t("Удаляю замену и возвращаю оригинал…", "Removing the replacement and restoring the original…"));
        new Thread(() -> {
            String pathwayError = enable ? VrshellPathway.apply(this) : null;
            boolean ok = enable ? pathwayError == null : VrshellPathway.restore();
            String error = enable ? pathwayError : VrshellPathway.getLastError();
            runOnUiThread(() -> {
                if (pathwayApplyButton != null) pathwayApplyButton.setEnabled(true);
                if (pathwayRestoreButton != null) pathwayRestoreButton.setEnabled(true);
                if (ok) {
                    if (!writeSetting(Keys.VRSHELL_PATHWAY_ENABLED, enable ? 1 : 0)) {
                        status.setText(t("Не удалось сохранить переключатель VrShell.",
                                "Could not save the VrShell safety setting."));
                        return;
                    }
                    getSharedPreferences("settings", MODE_PRIVATE).edit()
                            .putBoolean("vrshell_pathway_enabled", enable).apply();
                    if (pathwaySwitch != null) {
                        pathwaySwitch.setOnCheckedChangeListener(null);
                        pathwaySwitch.setChecked(enable);
                        pathwaySwitch.setOnCheckedChangeListener((button, checked) ->
                                getSharedPreferences("settings", MODE_PRIVATE).edit()
                                        .putBoolean("vrshell_pathway_enabled", checked).apply());
                    }
                    status.setText(enable
                            ? t("Готово. Перезагрузи шлем обычным способом, чтобы применить изменение.",
                                "Done. Restart System UX to see the modified animation.")
                            : t("Оригинальный ресурс восстановлен. Перезагрузи шлем обычным способом.",
                                "Original resource restored. Restart System UX."));
                } else {
                    status.setText(t("Ошибка: ", "Error: ") +
                            (error == null || error.isEmpty()
                                    ? t("неизвестная ошибка", "unknown error") : error));
                }
            });
        }, "hqb-vrshell-pathway").start();
    }

    private void addPinLimitControl(LinearLayout root) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(10), 0, dp(8));

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(t("Закреплённые приложения", "Pinned apps limit"), 15, true);
        heading.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pinLimitValue = text("8", 15, true);
        heading.addView(pinLimitValue);
        section.addView(heading);

        TextView subtitle = text(t("От 5 до 8 приложений в доке.",
                "Choose between 5 and 8 apps in the dock."), 11, false);
        subtitle.setTextColor(0xFF888888);
        section.addView(subtitle);

        pinLimitSeek = new SeekBar(this);
        pinLimitSeek.setMax(3);
        pinLimitSeek.setProgress(Math.max(0, Math.min(3,
                Prefs.read(this, Keys.DOCK_PIN_LIMIT, 8) - 5)));
        pinLimitValue.setText(String.valueOf(pinLimitSeek.getProgress() + 5));
        pinLimitSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                pinLimitValue.setText(String.valueOf(progress + 5));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                final int value = seekBar.getProgress() + 5;
                seekBar.setEnabled(false);
                new Thread(() -> {
                    final boolean ok = writeSetting(Keys.DOCK_PIN_LIMIT, value);
                    runOnUiThread(() -> {
                        seekBar.setEnabled(true);
                        status.setText(ok
                                ? t("Лимит сохранён. Перезапусти System UX.",
                                    "Limit saved. Restart System UX.")
                                : t("Не удалось сохранить лимит.",
                                    "Could not save the limit."));
                        if (!ok) {
                            int saved = Prefs.read(SettingsActivity.this, Keys.DOCK_PIN_LIMIT, 8);
                            seekBar.setProgress(Math.max(0, Math.min(3, saved - 5)));
                            pinLimitValue.setText(String.valueOf(seekBar.getProgress() + 5));
                        }
                        updatePermission();
                    });
                }, "hqb-pin-limit").start();
            }
        });
        section.addView(pinLimitSeek);
        root.addView(section, lp(2));

        View divider = new View(this);
        divider.setBackgroundColor(0x22888888);
        root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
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
        row.setPadding(0, dp(6), 0, dp(6));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(text(title, 15, true));
        TextView sub = text(subtitle, 11, false);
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
                            status.setText(t("Не сохранено: нет доступа или root.",
                                    "Not saved: no permission or root."));
                        } else {
                            status.setText(t("Сохранено. Перезагрузи шлем обычным способом для безопасного применения.",
                                    "Saved. Reboot the headset normally to apply safely."));
                        }
                        updatePermission();
                    });
                }).start();
            }
        });

        row.setOnClickListener(v -> sw.toggle());
        root.addView(row, lp(0));
        // Thin divider so compact rows stay readable.
        View divider = new View(this);
        divider.setBackgroundColor(0x22888888);
        root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return sw;
    }

    private void syncSwitches() {
        syncing = true;
        if (moduleSwitch != null) moduleSwitch.setChecked(Prefs.read(this, Keys.MODULE_ENABLED, 0) == 1);
        if (systemUxSwitch != null) systemUxSwitch.setChecked(Prefs.read(this, Keys.SYSTEMUX_ENABLED, 0) == 1);
        if (vrShellSwitch != null) vrShellSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_ENABLED, 0) == 1);
        if (profileSwitch != null) profileSwitch.setChecked(Prefs.read(this, Keys.HIDE_PROFILE) == 1);
        if (callBarSwitch != null) callBarSwitch.setChecked(Prefs.read(this, Keys.HIDE_CALLBAR) == 1);
        if (batterySwitch != null) batterySwitch.setChecked(Prefs.read(this, Keys.BATTERY_PERCENT) == 1);
        if (batteryIconSwitch != null) {
            batteryIconSwitch.setChecked(Prefs.read(this, Keys.HIDE_BATTERY_ICON) == 1);
        }
        if (notificationsSwitch != null) {
            notificationsSwitch.setChecked(Prefs.read(this, Keys.HIDE_NOTIFICATIONS) == 1);
        }
        if (notificationBadgeSwitch != null) {
            notificationBadgeSwitch.setChecked(Prefs.read(this, Keys.HIDE_NOTIFICATION_BADGE) == 1);
        }
        if (passthroughSwitch != null) {
            passthroughSwitch.setChecked(Prefs.read(this, Keys.HIDE_PASSTHROUGH) == 1);
        }
        if (librarySwitch != null) {
            librarySwitch.setChecked(Prefs.read(this, Keys.LIBRARY_REMAP, 1) == 1);
        }
        if (logsSwitch != null) {
            logsSwitch.setChecked(Prefs.read(this, Keys.DIAGNOSTIC_LOGS) == 1);
        }
        if (destinationCardSwitch != null) {
            destinationCardSwitch.setChecked(Prefs.read(this, Keys.TRANSPARENT_DESTINATION_CARD, 1) == 1);
        }
        if (pathwaySwitch != null) {
            pathwaySwitch.setChecked(Prefs.read(this, Keys.VRSHELL_PATHWAY_ENABLED, 0) == 1);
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

    /** Panels first, VrShell last: it relaunches SystemUX and the rest of the shell. */
    private static final String[] RESTART_ORDER = {
            "com.oculus.vralertservice",
            "com.oculus.panelapp.settings",
            "com.oculus.browser",
            "com.oculus.metacam",
            "com.oculus.hzosgallery",
            "com.oculus.store",
            "com.oculus.tv",
            "com.oculus.helpcenter",
            "com.oculus.systemutilities",
            "com.oculus.socialplatform",
            "com.oculus.horizon",
            "com.oculus.systemux",
            "com.oculus.panelapp.library",
            "com.oculus.os.vrlockscreen",
            "com.oculus.vrshell",
    };

    /** Runs `su -c cmd` and waits for the exit code; false on timeout or a missing su. */
    private static boolean runAsRoot(String cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            try {
                p.getOutputStream().close();
            } catch (Throwable ignored) {
                // already closed
            }
            java.io.BufferedReader out = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            java.io.BufferedReader err = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getErrorStream()));
            String line;
            while ((line = out.readLine()) != null) android.util.Log.d("HideQuestBloat", "su: " + line);
            while ((line = err.readLine()) != null) android.util.Log.w("HideQuestBloat", "su: " + line);
            if (!p.waitFor(SU_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                p.destroy();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Throwable t) {
            android.util.Log.e("HideQuestBloat", "runAsRoot failed: " + cmd, t);
            if (p != null) p.destroy();
            return false;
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
