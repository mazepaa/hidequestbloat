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
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;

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
    private CompoundButton snowflakesSwitch;
    private CompoundButton windEffectSwitch;
    private CompoundButton skyCloudsSwitch;
    private CompoundButton pulseSwitch;
    private CompoundButton cloudsSwitch;
    private MaterialButton grantButton;
    private MaterialButton copyLogsButton;
    private TextView grantNote;
    private TextView pinLimitValue;
    private MaterialButton languageButton;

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
        new MaterialAlertDialogBuilder(this)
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

    /** Press feedback matching ShadeAlpha: the view dips slightly while touched. */
    private void addPressPhysics(View v) {
        v.setOnTouchListener((view, event) -> {
            switch (event.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(80).start();
                    break;
            }
            return false;
        });
    }

    /** A Material 3 button with the shared press feedback. */
    private MaterialButton actionButton(String label, View.OnClickListener l) {
        MaterialButton b = new MaterialButton(this);
        b.setText(label);
        b.setTextSize(13);
        b.setAllCaps(false);
        addPressPhysics(b);
        b.setOnClickListener(l);
        return b;
    }

    /** Full-width button placed inside a card. */
    private void addWideButton(LinearLayout box, View button, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        box.addView(button, p);
    }

    /** Two buttons side by side, as ShadeAlpha lays them out. */
    private void addButtonRow(LinearLayout box, View left, View right, int topDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        l.setMarginEnd(dp(4));
        LinearLayout.LayoutParams r = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r.setMarginStart(dp(4));
        row.addView(left, l);
        row.addView(right, r);
        box.addView(row, lp(topDp));
    }

    /**
     * Collapsible group card in the same style as ShadeAlpha: a filled Material 3 surface with
     * a tappable header and an animated body. Returns the body container.
     */
    private LinearLayout addGroup(LinearLayout root, String title) {
        // Groups start collapsed so the screen opens compact.
        return addGroup(root, title, false);
    }

    private LinearLayout addGroup(LinearLayout root, String title, boolean initiallyOpen) {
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

        final boolean[] open = {initiallyOpen};
        body.setVisibility(initiallyOpen ? View.VISIBLE : View.GONE);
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
        languageButton = actionButton("", v -> chooseLanguage());
        languageButton.setTextSize(12);
        languageButton.setMinWidth(0);
        languageButton.setMinimumWidth(0);
        languageButton.setPadding(dp(14), dp(4), dp(14), dp(4));
        languageButton.setInsetTop(0);
        languageButton.setInsetBottom(0);
        header.addView(languageButton);

        MaterialButton helpButton = actionButton("?", v -> showHelp());
        helpButton.setTextSize(15);
        helpButton.setMinWidth(0);
        helpButton.setMinimumWidth(0);
        helpButton.setPadding(dp(12), dp(4), dp(12), dp(4));
        helpButton.setInsetTop(0);
        helpButton.setInsetBottom(0);
        // A circular outline reads as an info affordance next to the language chip.
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpLp.setMarginStart(dp(8));
        header.addView(helpButton, helpLp);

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
        addPinLimitControl(dockCard);

        final LinearLayout diagCard = addGroup(root, t("Диагностика", "Diagnostics"), false);
        logsSwitch = addSwitchRow(diagCard,
                t("Диагностические логи", "Diagnostic logging"),
                t("По умолчанию выключены. Включай только для поиска проблем; выключение останавливает новые записи.",
                        "Off by default. Enable only when troubleshooting; turning this off stops new log entries."),
                Keys.DIAGNOSTIC_LOGS);

        copyLogsButton = actionButton(t("Скопировать логи", "Copy logs"),
                v -> copyDiagnostics(copyLogsButton));
        addWideButton(diagCard, copyLogsButton, 8);

        grantButton = actionButton(t("Разрешить запись настроек", "Allow settings write"),
                v -> openWriteSettings());
        addWideButton(diagCard, grantButton, 8);

        grantNote = text(t("Разрешение на запись системных настроек (иначе через su).",
                        "System settings write permission (otherwise su)."),
                12, false);
        grantNote.setTextColor(0xFF888888);
        diagCard.addView(grantNote, lp(4));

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
    private void copyDiagnostics(View button) {
        button.setEnabled(false);
        status.setText(t("Собираю логи…", "Collecting logs…"));
        new Thread(() -> {
            String result = "HideQuestBloat diagnostics" + System.lineSeparator()
                    + "Pathway enabled: " + Prefs.read(this, Keys.VRSHELL_PATHWAY_ENABLED, 1) + System.lineSeparator()
                    + "Diagnostic logging: " + Prefs.read(this, Keys.DIAGNOSTIC_LOGS) + System.lineSeparator()
                    + "Snowflakes: " + Prefs.read(this, Keys.VRSHELL_SNOWFLAKES, 0) + System.lineSeparator()
                    + "Pulse: " + Prefs.read(this, Keys.VRSHELL_PULSE, 1) + System.lineSeparator()
                    + "Wind: " + Prefs.read(this, Keys.VRSHELL_WIND, 0) + System.lineSeparator()
                    + "Clouds: " + Prefs.read(this, Keys.VRSHELL_CLOUDS, 1) + System.lineSeparator()
                    + "NUXD hide clouds: " + Prefs.read(this, Keys.NUXD_HIDE_CLOUDS, 0) + System.lineSeparator() + System.lineSeparator()
                    + DiagnosticsCollector.collect();
            final String copied = result;
            runOnUiThread(() -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("HideQuestBloat logs", copied));
                    status.setText(t("Логи скопированы", "Logs copied"));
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

    /** Full-screen colour dialog; picking a colour applies it right away. */
    private void showColourDialog(TextView colourValue) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(12));
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView current = note(t("Текущий: ", "Current: ")
                + colourLabel(Prefs.vrShellPathwayColor(this)));
        content.addView(current);

        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("#RRGGBB");
        input.setText(colourLabel(Prefs.vrShellPathwayColor(this)).replace("#", ""));
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        content.addView(input, lp(12));

        TextView presetTitle = text(t("Готовые цвета", "Presets"), 14, true);
        presetTitle.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF9A9AA3));
        content.addView(presetTitle, lp(16));

        final String[] presets = {"121214", "F50010", "1E88E5", "43A047", "8E24AA"};
        final String[] presetLabels = {
                t("графит", "graphite"), t("красный", "red"), t("синий", "blue"),
                t("зелёный", "green"), t("фиолетовый", "violet")};

        final MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(t("Цвет перехода", "Transition colour"))
                .setView(scroll)
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .setPositiveButton(t("Применить цвет", "Apply colour"), null);

        final androidx.appcompat.app.AlertDialog dialog = builder.create();
        for (int i = 0; i < presets.length; i++) {
            final String hex = presets[i];
            MaterialButton chip = actionButton(presetLabels[i] + "  #" + hex, v -> {
                int rgb = parseColour(hex);
                if (rgb >= 0) applyColour(rgb, colourValue, dialog);
            });
            content.addView(chip, lp(i == 0 ? 10 : 6));
        }

        dialog.show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int rgb = parseColour(input.getText().toString());
                    if (rgb < 0) {
                        status.setText(t("Неверный цвет. Пример: F50010",
                                "Invalid colour. Example: F50010"));
                        return;
                    }
                    applyColour(rgb, colourValue, dialog);
                });

        if (dialog.getWindow() != null) {
            // Fill the panel rather than wrapping the content.
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    /** Saves the colour and enables the hook; VrShell applies it on its next start. */
    private void applyColour(int rgb, TextView colourValue, androidx.appcompat.app.AlertDialog dialog) {
        dialog.dismiss();
        status.setText(t("Сохраняю цвет ", "Saving colour ") + colourLabel(rgb) + "…");
        new Thread(() -> {
            boolean colourSaved = writeSetting(Keys.VRSHELL_PATHWAY_COLOR, rgb);
            boolean pathwayEnabled = colourSaved
                    && writeSetting(Keys.VRSHELL_PATHWAY_ENABLED, 1);
            runOnUiThread(() -> {
                if (!colourSaved) {
                    status.setText(t("Не удалось сохранить цвет.", "Could not save the colour."));
                    return;
                }
                colourValue.setText(t("Текущий цвет: ", "Current colour: ") + colourLabel(rgb));
                if (!pathwayEnabled) {
                    status.setText(t("Цвет сохранён, но не удалось включить изменение перехода.",
                            "Colour saved, but the transition override could not be enabled."));
                } else {
                    status.setText(t("Цвет сохранён, изменение включено. Перезапусти VrShell.",
                            "Colour saved and override enabled. Restart VrShell to apply it."));
                }
            });
        }, "hqb-save-colour").start();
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
        status.setText(t("Цвет сохранён. Перезапусти VrShell.", "Colour saved. Restart VrShell."));
    }

    /** Full description of what the module changes and how each setting behaves. */
    private void showHelp() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(12));
        scroll.addView(content);

        content.addView(text(t("Как работает HideQuestBloat",
                        "How HideQuestBloat works"), 17, true));

        content.addView(note(t(
                "Модуль работает через LSPosed внутри System UX и VrShell. Он меняет только "
                        + "внешний вид оболочки: кнопки дока, панель переходов и карточку паузы. "
                        + "Системные файлы не изменяются, откат — выключить переключатель.",
                "The module runs through LSPosed inside System UX and VrShell. It only changes "
                        + "how the shell looks: dock buttons, the transition panel and the pause "
                        + "card. No system file is modified; turning a switch off reverts it.")),
                lp(8));

        content.addView(text(t("Док-бар", "Dock"), 15, true), lp(16));
        content.addView(note(t(
                "• Кнопка профиля — аватар в левом краю дока.\n"
                        + "• Батарея в процентах — число рядом со значком батареи, само число "
                        + "берётся из системы.\n"
                        + "• Иконка батареи — скрывает только значок, процент остаётся.\n"
                        + "• Кнопка уведомлений — значок колокольчика в доке.\n"
                        + "• Счётчик непрочитанных — красный кружок с числом на колокольчике.\n"
                        + "• Passthrough — кнопка включения камер в доке.\n"
                        + "• Плашка звонка — небольшая панель, которая всплывает во время звонка.\n"
                        + "• Кнопка «Библиотека» — обычное нажатие открывает Lightning Launcher, "
                        + "долгое удержание — штатную библиотеку.\n"
                        + "• Закреплённые приложения — сколько приложений помещается в доке (5–8).",
                "• Profile button — the avatar at the left edge of the dock.\n"
                        + "• Battery percentage — a number next to the battery icon, read from "
                        + "the system.\n"
                        + "• Battery icon — hides only the icon, the number stays.\n"
                        + "• Notifications button — the bell in the dock.\n"
                        + "• Unread badge — the red counter on that bell.\n"
                        + "• Passthrough — the camera toggle button in the dock.\n"
                        + "• Call banner — the small panel that appears during a call.\n"
                        + "• Library button — a tap opens Lightning Launcher, a long press opens "
                        + "the stock library.\n"
                        + "• Pinned apps — how many apps fit in the dock (5–8).")),
                lp(4));

        content.addView(text(t("Переход", "Transition"), 15, true), lp(16));
        content.addView(note(t(
                "Анимация запуска и выхода из игры рисуется движком VrShell. Модуль подменяет "
                        + "её ресурс-контейнер прямо в памяти, поэтому шлем не перезагружается "
                        + "целиком — достаточно перезапустить VrShell.\n\n"
                        + "• Облака — небо перехода. Если выключить, верхний купол и слой "
                        + "sky_paint скрываются, остаётся ровный фон выбранного цвета.\n"
                        + "• Снежинки — летящие частицы в двух группах сфер.\n"
                        + "• Ветер — боковые потоки по краям экрана.\n"
                        + "• Пульс — свечение вокруг логотипа.\n"
                        + "• Цвет фона — цвет, в который красится небо и пол перехода. "
                        + "Нажми «Выбрать цвет», введи HEX или выбери готовый — он применится сразу.",
                "The enter/exit animation is drawn by the VrShell engine. The module replaces its "
                        + "resource container in memory, so the headset does not need a full "
                        + "reboot — restarting VrShell is enough.\n\n"
                        + "• Clouds — the transition sky. Turning it off hides the upper dome and "
                        + "the sky_paint layer, leaving a flat background of the chosen colour.\n"
                        + "• Snowflakes — the floating particles in both sphere groups.\n"
                        + "• Wind — the side streams along the screen edges.\n"
                        + "• Pulse — the glow around the logo.\n"
                        + "• Background colour — the colour applied to the sky and floor of the "
                        + "transition. Press Choose colour, then type a HEX value or pick a "
                        + "preset; it applies immediately.")),
                lp(4));

        content.addView(text(t("Диагностика", "Diagnostics"), 15, true), lp(16));
        content.addView(note(t(
                "• Диагностические логи — подробная запись работы модуля. Включённые логи "
                        + "пишутся в файл и помогают разобрать проблему.\n"
                        + "• Скопировать логи — кладёт свежую сводку в буфер обмена.\n"
                        + "• Разрешить запись настроек — стандартное разрешение Android на запись "
                        + "системных настроек, без него переключатели не сохранятся.",
                "• Diagnostic logging — a detailed record of what the module does. It is written "
                        + "to a file and helps diagnose a problem.\n"
                        + "• Copy logs — puts a fresh summary on the clipboard.\n"
                        + "• Allow settings write — the standard Android permission for writing "
                        + "system settings; without it switches cannot be saved.")),
                lp(4));

        content.addView(text(t("После изменения переходовых настроек",
                        "After changing transition settings"), 15, true), lp(16));
        content.addView(note(t(
                "Нажми «Перезапустить VrShell» в разделе «Переход». Оболочка закроется и "
                        + "запустится заново; настройки и открытые приложения не пострадают.",
                "Press Restart VrShell in the Transition section. The shell closes and starts "
                        + "again; settings and open apps are not affected.")),
                lp(4));

        new MaterialAlertDialogBuilder(this)
                .setView(scroll)
                .setPositiveButton(t("Понятно", "Got it"), null)
                .show();
    }

    private void addTransitionControls(LinearLayout root) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(12), 0, dp(10));

        final LinearLayout transitionCard = addGroup(root, t("Переход", "Transition"));

        transitionCard.addView(note(t(
                "Эффекты анимации перехода. После изменения перезапусти VrShell.",
                "Transition animation effects. Restart VrShell after changing them.")), lp(4));

        skyCloudsSwitch = addSwitchRow(transitionCard,
                t("Облака", "Clouds"),
                t("Небо и облачный купол перехода. Включай, если фон должен быть с облаками.",
                        "The sky dome of the transition. Keep on for the cloudy background."),
                Keys.VRSHELL_CLOUDS, true);

        snowflakesSwitch = addSwitchRow(transitionCard,
                t("Снежинки", "Snowflakes"),
                t("Летящие частицы в обеих группах.",
                        "Floating particles from both sphere groups."),
                Keys.VRSHELL_SNOWFLAKES, false);

        windEffectSwitch = addSwitchRow(transitionCard,
                t("Ветер", "Wind"),
                t("Боковые потоки ветра по краям экрана.",
                        "Side wind streams along the screen edges."),
                Keys.VRSHELL_WIND, false);

        pulseSwitch = addSwitchRow(transitionCard,
                t("Пульс", "Pulse"),
                t("Пульсирующее свечение вокруг логотипа.",
                        "The pulsing glow around the logo."),
                Keys.VRSHELL_PULSE, true);

        transitionCard.addView(text(t("Цвет фона", "Background colour"), 15, true), lp(18));


        final TextView colourValue = text(
                t("Текущий цвет: ", "Current colour: ")
                        + colourLabel(Prefs.vrShellPathwayColor(this)), 13, false);
        colourValue.setTextColor(0xFFCCCCCC);
        transitionCard.addView(colourValue, lp(4));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);

        MaterialButton choose = actionButton(t("Выбрать цвет", "Choose colour"),
                v -> showColourDialog(colourValue));
        buttons.addView(choose, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        transitionCard.addView(buttons, lp(4));

        MaterialButton restore = actionButton(t("Вернуть оригинал", "Restore original"), null);
        LinearLayout.LayoutParams restoreLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        restoreLp.topMargin = dp(8);
        section.addView(restore, restoreLp);
        restore.setOnClickListener(v -> runTransitionOperation(false, restore));

        MaterialButton enable = actionButton(
                t("Включить изменение цвета", "Enable transition colour"), null);
        LinearLayout.LayoutParams enableLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        enableLp.topMargin = dp(6);
        section.addView(enable, enableLp);
        enable.setOnClickListener(v -> runTransitionOperation(true, enable));

        // The shell restart belongs next to the colour controls: that is the step the
        // new colour needs before it becomes visible.
        MaterialButton restartShell = actionButton(
                t("Перезапустить VrShell", "Restart VrShell"), null);
        restartShell.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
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
        addWideButton(section, restartShell, 8);

        transitionCard.addView(section);

        LinearLayout environmentCard = addGroup(root, t("Окружение", "Environment"));
        cloudsSwitch = addSwitchRow(environmentCard,
                t("Скрыть облака окружения (эксперимент)", "Hide environment clouds (experimental)"),
                t("Проверяет отдельный верхний купол в NUXD. После изменения перезапусти окружение.",
                  "Tests the separate upper dome in NUXD. Restart the environment after changing."),
                Keys.NUXD_HIDE_CLOUDS,
                t("Сохранено. Перезапусти NUXD, чтобы применить.",
                  "Saved. Restart NUXD to apply."));
    }

    private void runTransitionOperation(boolean enable, View restore) {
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
                restore.setEnabled(true);
                status.setText(success
                        ? t(enable ? "Изменение включено. Перезапусти VrShell для применения."
                                  : "Оригинальный переход восстановлен. Перезапусти VrShell.",
                            enable ? "Override enabled. Restart VrShell to apply it."
                                   : "Original transition restored. Restart VrShell.")
                        : t("Ошибка: ", "Error: ") +
                            (detail == null || detail.isEmpty()
                                ? t("неизвестная ошибка", "unknown error") : detail));
            });
        }, "hqb-transition-patch").start();
    }

        /** Dock pin limit as a Material slider, matching ShadeAlpha's rhythm. */
        private void addPinLimitControl(LinearLayout root) {
            final TextView value = text("", 16, false);
            final Slider slider = new Slider(this);
            slider.setValueFrom(5f);
            slider.setValueTo(8f);
            slider.setStepSize(1f);
            slider.setTickVisible(true);
            slider.setTrackStopIndicatorSize(0);
            slider.setLabelBehavior(
                    com.google.android.material.slider.LabelFormatter.LABEL_GONE);

            int current = Prefs.read(this, Keys.DOCK_PIN_LIMIT, 8);
            current = Math.max(5, Math.min(8, current));
            slider.setValue((float) current);
            value.setText(current + " " + t("прил.", "apps"));
            final int initial = current;

            slider.addOnChangeListener((s, v, fromUser) -> {
                int count = (int) v;
                value.setText(count + " " + t("прил.", "apps"));
                value.setTextColor(MaterialColors.getColor(this,
                        com.google.android.material.R.attr.colorOnSurface, 0xFFE6E1E5));
                if (fromUser) s.performHapticFeedback(
                        android.view.HapticFeedbackConstants.CLOCK_TICK);
            });

            slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
                @Override public void onStartTrackingTouch(Slider s) {
                    s.animate().scaleY(1.05f).setDuration(100).start();
                }
                @Override public void onStopTrackingTouch(Slider s) {
                    s.animate().scaleY(1f).setDuration(100).start();
                    final int count = (int) s.getValue();
                    new Thread(() -> {
                        final boolean ok = writeSetting(Keys.DOCK_PIN_LIMIT, count);
                        runOnUiThread(() -> {
                            if (ok) {
                                status.setText(t("Сохранено: ", "Saved: ")
                                        + count + " " + t("прил.", "apps")
                                        + t(". Перезапусти System UX.", ". Restart System UX."));
                            } else {
                                status.setText(t("Не удалось сохранить. Проверьте root.",
                                        "Could not save. Check root."));
                                s.setValue((float) initial);
                            }
                        });
                    }).start();
                }
            });

            root.addView(text(t("Закреплённые приложения", "Pinned apps"), 15, true), lp(18));
            root.addView(value, lp(2));
            root.addView(slider, lp(4));
        }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private CompoundButton addSwitchRow(LinearLayout root, String title, String subtitle,
                                        final String key) {
        return addSwitchRow(root, title, subtitle, key, false);
    }

    private CompoundButton addSwitchRow(LinearLayout root, String title, String subtitle,
                                        final String key, final boolean restartVrShell) {
        return addSwitchRow(root, title, subtitle, key,
                restartVrShell
                        ? t("Сохранено. Перезапусти VrShell для применения.", "Saved. Restart VrShell to apply.")
                        : t("Сохранено. Перезапусти System UX.", "Saved. Restart System UX."));
    }

    private CompoundButton addSwitchRow(LinearLayout root, String title, String subtitle,
                                        final String key, final String restartMessage) {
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
                            status.setText(restartMessage);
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

    private CompoundButton addCombinedSwitchRow(LinearLayout root, String title, String subtitle,
                                                   String firstKey, String secondKey,
                                                   boolean restartVrShell) {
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

        sw.setOnCheckedChangeListener((button, checked) -> {
            if (syncing) return;
            final int value = checked ? 1 : 0;
            final int oldFirst = Prefs.read(this, firstKey, 0);
            final int oldSecond = Prefs.read(this, secondKey, 0);
            button.setEnabled(false);
            new Thread(() -> {
                boolean ok = writeSetting(firstKey, value);
                if (ok) ok = writeSetting(secondKey, value);
                if (!ok) {
                    writeSetting(firstKey, oldFirst);
                    writeSetting(secondKey, oldSecond);
                }
                final boolean success = ok;
                runOnUiThread(() -> {
                    button.setEnabled(true);
                    if (!success) {
                        syncing = true;
                        button.setChecked(oldFirst == 1 || oldSecond == 1);
                        syncing = false;
                        status.setText(t("Не сохранено: нет доступа или root.",
                                "Not saved: no permission or root."));
                    } else {
                        status.setText(restartVrShell
                                ? t("Сохранено. Перезапусти VrShell для применения.",
                                    "Saved. Restart VrShell to apply.")
                                : t("Сохранено. Перезапусти System UX.",
                                    "Saved. Restart System UX."));
                    }
                    updatePermission();
                });
            }).start();
        });

        row.setOnClickListener(v -> sw.toggle());
        root.addView(row, lp(0));
        View divider = new View(this);
        divider.setBackgroundColor(0x22888888);
        root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return sw;
    }

    private void syncSwitches() {
        syncing = true;
        if (profileSwitch != null) profileSwitch.setChecked(Prefs.read(this, Keys.HIDE_PROFILE, 1) == 1);
        if (callBarSwitch != null) callBarSwitch.setChecked(Prefs.read(this, Keys.HIDE_CALLBAR, 1) == 1);
        if (batterySwitch != null) batterySwitch.setChecked(Prefs.read(this, Keys.BATTERY_PERCENT, 1) == 1);
        if (batteryIconSwitch != null) {
            batteryIconSwitch.setChecked(Prefs.read(this, Keys.HIDE_BATTERY_ICON) == 1);
        }
        if (notificationsSwitch != null) {
            notificationsSwitch.setChecked(Prefs.read(this, Keys.HIDE_NOTIFICATIONS) == 1);
        }
        if (notificationBadgeSwitch != null) {
            notificationBadgeSwitch.setChecked(Prefs.read(this, Keys.HIDE_NOTIFICATION_BADGE, 1) == 1);
        }
        if (passthroughSwitch != null) {
            passthroughSwitch.setChecked(Prefs.read(this, Keys.HIDE_PASSTHROUGH, 1) == 1);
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
        if (snowflakesSwitch != null) {
            snowflakesSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_SNOWFLAKES, 0) == 1);
        }
        if (windEffectSwitch != null) {
            windEffectSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_WIND, 0) == 1);
        }
        if (skyCloudsSwitch != null) {
            skyCloudsSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_CLOUDS, 1) == 1);
        }
        if (pulseSwitch != null) {
            pulseSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_PULSE, 1) == 1);
        }
        if (cloudsSwitch != null) {
            cloudsSwitch.setChecked(Prefs.read(this, Keys.NUXD_HIDE_CLOUDS, 0) == 1);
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

    private static final int MISSING_SETTING = Integer.MIN_VALUE;

    /** Reads a stored value without confusing a missing key with a real zero. */
    private int readStoredSetting(String key) {
        try {
            return Settings.System.getInt(getContentResolver(), key, MISSING_SETTING);
        } catch (Throwable ignored) {
            return MISSING_SETTING;
        }
    }

    private boolean writeSetting(String key, int value) {
        if (Settings.System.canWrite(this)) {
            try {
                if (Settings.System.putInt(getContentResolver(), key, value)
                        && readStoredSetting(key) == value) {
                    return true;
                }
            } catch (Throwable ignored) {
                // Fall through to the root writer.
            }
        }
        if (readStoredSetting(key) == value) return true;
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
            if (p.exitValue() != 0) return false;
        } catch (Throwable t) {
            if (p != null) p.destroy();
            return false;
        }
        return readStoredSetting(key) == value;
    }
}
