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

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;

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
    private CompoundButton profileSwitch;
    private CompoundButton callBarSwitch;
    private CompoundButton librarySwitch;
    private CompoundButton batterySwitch;
    private CompoundButton batteryIconSwitch;
    private CompoundButton notificationsSwitch;
    private CompoundButton notificationBadgeSwitch;
    private CompoundButton passthroughSwitch;
    private CompoundButton logsSwitch;
    private CompoundButton destinationCardSwitch;
    private Button grantButton;
    private TextView grantNote;
    private SeekBar pinLimitSeek;
    private TextView pinLimitValue;
    private Button languageButton;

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

    /** Small caption used under a row title. */
    private TextView note(String s) {
        TextView tv = text(s, 12, false);
        tv.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF9A9AA3));
        return tv;
    }

    /**
     * Collapsible group card in the same style as ShadeAlpha: a filled Material 3 surface with
     * a tappable header and an animated body. Returns the body container.
     */
    private LinearLayout addGroup(LinearLayout root, String title) {
        final MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(24));
        card.setCardElevation(0f);
        card.setStrokeWidth(0);
        card.setCardBackgroundColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceContainer, 0xFF1A1A1E));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(12);
        root.addView(card, cardLp);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        card.addView(column, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(16), dp(20), dp(16));
        header.setClickable(true);
        header.setFocusable(true);
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        header.setBackgroundResource(ripple.resourceId);

        TextView titleTv = text(title, 17, true);
        titleTv.setGravity(Gravity.CENTER);
        header.addView(titleTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        column.addView(header);

        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), 0, dp(20), dp(16));
        column.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final boolean[] open = {true};
        header.setOnClickListener(v -> {
            open[0] = !open[0];
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            android.transition.TransitionManager.beginDelayedTransition(root,
                    new android.transition.AutoTransition().setDuration(180));
            body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
        });
        return body;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(10), dp(16), dp(20));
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

        final LinearLayout dockCard = addGroup(root, t("Док-бар", "Dock"));
        profileSwitch = addSwitchRow(dockCard,
                t("Скрыть кнопку профиля", "Hide profile button"),
                t("Аватар в док-баре System UX.", "Avatar in the System UX dock bar."),
                Keys.HIDE_PROFILE);

        batterySwitch = addSwitchRow(dockCard,
                t("Батарея в процентах", "Battery percentage"),
                t("Показывает процент справа от иконки батареи.",
                        "Shows the percentage next to the battery icon."),
                Keys.BATTERY_PERCENT);

        batteryIconSwitch = addSwitchRow(dockCard,
                t("Скрыть иконку батареи", "Hide battery icon"),
                t("Оставляет только процент (работает вместе с пунктом выше).",
                        "Keeps only the percentage (works together with the item above)."),
                Keys.HIDE_BATTERY_ICON);

        notificationsSwitch = addSwitchRow(dockCard,
                t("Скрыть кнопку уведомлений", "Hide notifications button"),
                t("Убирает кнопку уведомлений из дока.",
                        "Removes the notifications button from the dock."),
                Keys.HIDE_NOTIFICATIONS);

        notificationBadgeSwitch = addSwitchRow(dockCard,
                t("Скрыть счётчик непрочитанных", "Hide unread counter"),
                t("Убирает бейдж со счётчиком на кнопке уведомлений.",
                        "Hides the unread-count badge on the notifications button."),
                Keys.HIDE_NOTIFICATION_BADGE);

        passthroughSwitch = addSwitchRow(dockCard,
                t("Скрыть passthrough", "Hide passthrough"),
                t("Убирает кнопку passthrough из дока.",
                        "Removes the passthrough button from the dock."),
                Keys.HIDE_PASSTHROUGH);

        callBarSwitch = addSwitchRow(dockCard,
                t("Скрыть плашку звонка", "Hide call banner"),
                t("Скрывает плавающую точку-индикатор звонка, которая обычно постоянно находится перед глазами.",
                        "Hides the floating call indicator dot that normally stays in your field of view."),
                Keys.HIDE_CALLBAR);

        librarySwitch = addSwitchRow(dockCard,
                t("Кнопка «Библиотека»", "Library button"),
                t("Нажатие — Lightning Launcher, удержание — библиотека.",
                        "Tap opens Lightning Launcher, long press opens the Library."),
                Keys.LIBRARY_REMAP);

        destinationCardSwitch = addSwitchRow(dockCard,
                t("Прозрачная заглушка паузы", "Transparent pause placeholder"),
                t("Убирает цветной фон и затемняющий слой карточки. Выключи, чтобы вернуть обычный вид.",
                        "Removes the pause card's coloured surface and dark image overlay. Turn off to restore the original appearance."),
                Keys.TRANSPARENT_DESTINATION_CARD);

        addTransitionControls(root);
        addPinLimitControl(root);

        final LinearLayout diagCard = addGroup(root, t("Диагностика", "Diagnostics"));
        logsSwitch = addSwitchRow(diagCard,
                t("Диагностические логи", "Diagnostic logging"),
                t("По умолчанию выключены. Включай только для поиска проблем; выключение останавливает новые записи.",
                        "Off by default. Enable only when troubleshooting; turning this off stops new log entries."),
                Keys.DIAGNOSTIC_LOGS);

        Button copyLogs = new Button(this);
        copyLogs.setText(t("Скопировать диагностические логи", "Copy diagnostic logs"));
        copyLogs.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        copyLogs.setOnClickListener(v -> copyDiagnostics(copyLogs));
        root.addView(copyLogs, lp(4));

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


    /** Reads the LSPosed module log and relevant logcat entries through root, then copies them. */
    private void copyDiagnostics(Button button) {
        button.setEnabled(false);
        status.setText(t("Собираю логи…", "Collecting logs…"));
        new Thread(() -> {
            String result = "HideQuestBloat diagnostics" + System.lineSeparator()
                    + "Pathway enabled: " + Prefs.read(this, Keys.VRSHELL_PATHWAY_ENABLED) + System.lineSeparator()
                    + "Diagnostic logging: " + Prefs.read(this, Keys.DIAGNOSTIC_LOGS) + System.lineSeparator() + System.lineSeparator()
                    + DiagnosticsCollector.collect();
            final String copied = result;
            runOnUiThread(() -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("HideQuestBloat logs", copied));
                    status.setText(t("Логи скопированы. Вставь их сюда сообщением.", "Logs copied. Paste them here."));
                } else {
                    status.setText(t("Не удалось открыть буфер обмена.", "Clipboard is unavailable."));
                }
                button.setEnabled(true);
            });
        }, "hqb-copy-diagnostics").start();
    }

    /** Applies only the VrShell FBCLAY transition replacement or restores the stock asset. */
    private boolean restartVrShell() {
        // Killing the shell restarts it through the shell service; the headset itself
        // stays up, so the user keeps their session and no module switch changes.
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c",
                    "kill $(pidof com.oculus.vrshell); sleep 2; nohup am start -n "
                            + "com.oculus.vrshell/.MainActivity >/dev/null 2>&1")
                    .redirectErrorStream(true)
                    .redirectOutput(new java.io.File("/dev/null"))
                    .start();
            return process.waitFor(8, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Throwable t) {
            return false;
        } finally {
            if (process != null) process.destroy();
        }
    }

    /** Human-readable form of a packed 0xRRGGBB colour. */
    private String colourLabel(int rgb) {
        return String.format(java.util.Locale.US, "#%06X", rgb & 0xFFFFFF);
    }

    /** Offers a hex input plus a few presets; the value is stored immediately. */
    private void showColourDialog(TextView colourValue) {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("#RRGGBB");
        input.setText(colourLabel(Prefs.vrShellPathwayColor(this)).replace("#", ""));
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);

        final String[] presets = {"121214", "F50010", "1E88E5", "43A047", "8E24AA"};
        final String[] presetLabels = {"графит / graphite", "красный / red", "синий / blue",
                "зелёный / green", "фиолетовый / violet"};

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this)
                .setTitle(t("Цвет перехода", "Transition colour"))
                .setView(input)
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .setNeutralButton(t("Палитра", "Presets"), null)
                .setPositiveButton(t("Сохранить", "Save"), (dialog, which) -> {
                    final int rgb = parseColour(input.getText().toString());
                    if (rgb < 0) {
                        status.setText(t("Неверный цвет. Пример: F50010",
                                "Invalid colour. Example: F50010"));
                        return;
                    }
                    saveColour(rgb, colourValue);
                });

        final android.app.AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                            .setTitle(t("Готовые цвета", "Preset colours"))
                            .setItems(presetLabels, (d, index) -> {
                                input.setText(presets[index]);
                                final int rgb = parseColour(presets[index]);
                                if (rgb >= 0) saveColour(rgb, colourValue);
                                d.dismiss();
                                dialog.dismiss();
                            })
                            .show());
        });
        dialog.show();
    }

    /** Parses "RRGGBB" or "#RRGGBB"; returns -1 when the text is not a colour. */
    private int parseColour(String raw) {
        if (raw == null) return -1;
        String text = raw.trim();
        if (text.startsWith("#")) text = text.substring(1);
        if (text.startsWith("0x") || text.startsWith("0X")) text = text.substring(2);
        if (text.length() != 6) return -1;
        try {
            return Integer.parseInt(text, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void saveColour(int rgb, TextView colourValue) {
        if (!writeSetting(Keys.VRSHELL_PATHWAY_COLOR, rgb)) {
            status.setText(t("Не удалось сохранить цвет.", "Could not save the colour."));
            return;
        }
        colourValue.setText(colourLabel(rgb));
        status.setText(t("Цвет сохранён. Нажми «Применить цвет», затем перезапусти VrShell.",
                "Colour saved. Press \"Apply colour\", then restart VrShell."));
    }

    private void addTransitionControls(LinearLayout root) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(12), 0, dp(10));

        final LinearLayout transitionCard = addGroup(root, t("Переход", "Transition"));

        section.addView(text(t("Цвет анимации перехода", "Transition animation colour"), 15, true));
        TextView subtitle = text(t(
                "Цвет фона перехода. Боковые потоки скрыты, снежинки и логотип остаются.",
                "Transition background colour. Side streams are hidden; snowflakes and logo stay."),
                11, false);
        subtitle.setTextColor(0xFF888888);
        section.addView(subtitle);

        final TextView colourValue = text(
                t("Текущий цвет: ", "Current colour: ")
                        + colourLabel(Prefs.vrShellPathwayColor(this)), 13, false);
        colourValue.setTextColor(0xFFCCCCCC);
        section.addView(colourValue, lp(4));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);

        Button choose = new Button(this);
        choose.setText(t("Выбрать цвет", "Choose colour"));
        choose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        choose.setOnClickListener(v -> showColourDialog(colourValue));
        buttons.addView(choose, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button apply = new Button(this);
        apply.setText(t("Применить цвет", "Apply colour"));
        apply.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams applyLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        applyLp.setMarginStart(dp(8));
        buttons.addView(apply, applyLp);

        Button restore = new Button(this);
        restore.setText(t("Вернуть оригинал", "Restore original"));
        apply.setOnClickListener(v -> runTransitionOperation(true, apply, restore));
        restore.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams restoreLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        restoreLp.setMarginStart(dp(8));
        buttons.addView(restore, restoreLp);
        restore.setOnClickListener(v -> runTransitionOperation(false, apply, restore));

        section.addView(buttons, lp(4));

        // The shell restart belongs next to the colour controls: that is the step the
        // new colour needs before it becomes visible.
        Button restartShell = new Button(this);
        restartShell.setText(t("Перезапустить VrShell", "Restart VrShell"));
        restartShell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        restartShell.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(t("Перезапуск VrShell", "Restart VrShell"))
                .setMessage(t("Оболочка закроется и запустится заново. Шлем не перезагружается, настройки сохраняются.",
                        "The shell will close and start again. The headset is not rebooted and settings stay."))
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .setPositiveButton(t("Перезапустить", "Restart"), (dialog, which) -> {
                    restartShell.setEnabled(false);
                    status.setText(t("Перезапускаю VrShell…", "Restarting VrShell…"));
                    new Thread(() -> {
                        restartVrShell();
                        runOnUiThread(() -> restartShell.setEnabled(true));
                    }, "hqb-vrshell-restart").start();
                }).show());
        section.addView(restartShell, lp(4));

        transitionCard.addView(section);
    }

    private void runTransitionOperation(boolean enable, Button apply, Button restore) {
        apply.setEnabled(false);
        restore.setEnabled(false);
        status.setText(enable
                ? t("Включаю изменение цвета перехода…", "Enabling the transition colour…")
                : t("Отключаю изменение цвета перехода…", "Disabling the transition colour…"));
        new Thread(() -> {
            boolean ok = writeSetting(Keys.VRSHELL_PATHWAY_ENABLED, enable ? 1 : 0);
            String error = ok ? null
                    : t("Не удалось сохранить настройку перехода.",
                        "Could not save the transition setting.");
            final boolean success = ok;
            final String detail = error;
            runOnUiThread(() -> {
                apply.setEnabled(true);
                restore.setEnabled(true);
                status.setText(success
                        ? t("Готово. Изменение применится после обычной перезагрузки шлема.",
                            "Done. The change applies after a normal headset reboot.")
                        : t("Ошибка: ", "Error: ") +
                            (detail == null || detail.isEmpty()
                                ? t("неизвестная ошибка", "unknown error") : detail));
            });
        }, "hqb-transition-patch").start();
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
        divider.setBackgroundColor(0x1AFFFFFF);
        root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private CompoundButton addSwitchRow(LinearLayout root, String title, String subtitle,
                                        final String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), dp(8), dp(10));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(text(title, 14, true));
        TextView sub = text(subtitle, 11, false);
        sub.setTextColor(0xFF888888);
        column.addView(sub);
        row.addView(column, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final MaterialSwitch sw = new MaterialSwitch(this);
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
                            status.setText(t("Сохранено. Перезапусти System UX.",
                                    "Saved. Restart System UX."));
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
