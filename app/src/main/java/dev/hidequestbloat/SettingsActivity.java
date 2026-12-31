package dev.hidequestbloat;

import java.util.Locale;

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
import android.widget.TextView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;

import java.util.concurrent.TimeUnit;

/**
 * Standalone settings screen for dock, pause-card and diagnostic options.
 * Values live in Settings.System because the hooked Quest processes cannot read this app's
 * private SharedPreferences.
 */
public class SettingsActivity extends Activity {

    static {
        System.loadLibrary("vrshell_pathway");
    }

    private static native int nativeParseColour(String raw);
    private static native int[] nativeColourPresets();

    private static final int SU_TIMEOUT_SEC = 8;

    private boolean syncing = false;
    private TextView status;
    private TextView moduleStatus;
    private CompoundButton profileSwitch;
    private CompoundButton stockDockSwitch;
    private CompoundButton callBarSwitch;
    private CompoundButton librarySwitch;
    private CompoundButton launcherDockSwitch;
    private CompoundButton batterySwitch;
    private CompoundButton batteryIconSwitch;
    private CompoundButton notificationsSwitch;
    private CompoundButton notificationBadgeSwitch;
    private CompoundButton passthroughSwitch;
    private CompoundButton logsSwitch;
    private CompoundButton destinationCardSwitch;
    private CompoundButton snowflakesSwitch;
    private CompoundButton topCloudsSwitch;
    private CompoundButton windSwitch;
    private CompoundButton transitionSwitch;
    private CompoundButton sphericalWipeColourSwitch;
    private CompoundButton sphericalWipeDisabledSwitch;
    private CompoundButton guardianRoomscaleColorSwitch;
    private CompoundButton guardianStationaryColorSwitch;
    private MaterialButton grantButton;
    private MaterialButton copyLogsButton;
    private TextView grantNote;
    private MaterialButton languageButton;
    private View dockLengthControl;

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
        updateModuleStatus();
    }

    private boolean moduleActiveInSystemUx() {
        try {
            int boot = Settings.Global.getInt(getContentResolver(),
                    Settings.Global.BOOT_COUNT, -1);
            int active = Settings.System.getInt(getContentResolver(),
                    Keys.MODULE_ACTIVE_BOOT, -1);
            return boot >= 0 && boot == active;
        } catch (Throwable t) {
            return false;
        }
    }

    private void updateModuleStatus() {
        if (moduleStatus == null) return;
        if (moduleActiveInSystemUx()) {
            moduleStatus.setText(t("Модуль применён.", "Module applied."));
            moduleStatus.setTextColor(0xFF64FF64);
        } else {
            moduleStatus.setText(t(
                    "Модуль не активен в System UX. Включи HideQuestBloat в Vector Manager "
                            + "и добавь com.oculus.systemux, com.oculus.vrshell и com.oculus.guardian в его scope.",
                    "Module is not active in System UX. Enable HideQuestBloat in Vector Manager "
                            + "and add com.oculus.systemux, com.oculus.vrshell and com.oculus.guardian to its scope."));
            moduleStatus.setTextColor(0xFFFF7043);
        }
    }

    private boolean ru() {
        int language = NativeSettings.nativeNormalizeLanguage(Prefs.readLanguage(this));
        if (language >= 0) return language == 1;

        // Compatibility with the app-local language preference from older builds.
        String legacy = getSharedPreferences("settings", MODE_PRIVATE)
                .getString("language", "");
        language = NativeSettings.nativeNormalizeLanguage(legacy);
        if (language >= 0) return language == 1;
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    private void updateLanguageButton() {
        if (languageButton != null) {
            languageButton.setText(ru() ? "RUS" : "ENG");
        }
    }


    private void showHelpDialog() {
        String help = t(
                "КАК РАБОТАЕТ HIDEQUESTBLOAT\n\n"
                + "Модуль состоит из приложения настроек и LSPosed-модуля. Настройки хранятся в Settings.System, доступном системным процессам. Запись выполняется через разрешение Android или root-команду su.\n\n"
                + "ОБЛАСТЬ LSPOSED\n"
                + "Отметь пакеты com.oculus.systemux, com.oculus.vrshell и com.oculus.guardian. System UX отвечает за док и карточку паузы, VrShell — за домашнюю среду и Pathway, Guardian — за пользовательские цвета границ. После первой активации или изменения Scope перезагрузи шлем.\n\n"
                + "ГРАНИЦЫ GUARDIAN\n"
                + "Отдельные цвета для границ с перемещением (румскейл) и без перемещения (стоячая). По умолчанию обе включены и окрашены в белый #FFFFFF. Выключи переключатель, чтобы вернуть исходный вид границы. Цвета применяются сразу после выбора или переключения; изменение scope требует перезагрузки шлема.\n\n"
                + "ДОК И ЗАКРЕПЛЁННЫЕ ПРИЛОЖЕНИЯ\n"
                + "Скрытие профиля убирает аватар и освобождает его место. Процент батареи добавляет текущее значение с адаптивной шириной. Скрытие значка оставляет только процент и требует включённого отображения процентов. Скрытие уведомлений убирает всю кнопку, а скрытие счётчика — только бейдж. Скрытие passthrough убирает соответствующую кнопку. Скрытие точки активности убирает индикатор перед глазами при звонке, записи экрана и других активных состояниях; элементы управления внутри окон не затрагиваются. Переназначение «Библиотеки»: короткое нажатие открывает Lightning Launcher, удержание — штатную библиотеку. Прозрачная заглушка паузы убирает только фон карточки и тёмный слой; изображение, заголовок и кнопки остаются. Встроенные Browser, Store, Messenger и Share автоматически исключаются из динамического списка закреплённых. Лимит закреплённых приложений — от 5 до 8; до 5 недавних приложений добавляются автоматически по активности. Док центрирует иконки и автоматически расширяется по длине: хватает места закреплённым, недавним и кнопке «Библиотека», и он не перекрывает часы. Слайдер «Длина дока»: отрицательное значение равномерно сжимает боковые поля до границы часов (до 48 px), положительное добавляет длину; авто = 0, шаг 25 пунктов.\n\n"
                + "АНИМАЦИЯ И ЭФФЕКТЫ\n"
                + "Патч читает FBCLAY-ресурс из APK VrShell или его split APK, меняет только выбранные данные в памяти и передаёт буфер нативному перехватчику. Исходный APK не переписывается. Нативный код ждёт загрузки libshell.so и перехватывает вызовы AAsset для открытия, чтения, получения длины, перемотки и закрытия ресурса. VrShell получает изменённый буфер как исходный ресурс. Перед патчем проверяются заголовок FBCLAY, номера блоков, размеры и маркеры сцены; при несовпадении патч отменяется, а не пытается угадать структуру. Цвет меняет пол Pathway. Переключатели независимы: «Отключить снежинки» удаляет снежинки; «Отключить облака сверху» — верхние облака; «Отключить потоки ветра» — боковые потоки. Если переключатель выключен, эффект сохраняется.\n\n"
                + "КАК ПРИМЕНЯЮТСЯ ИЗМЕНЕНИЯ\n"
                + "Изменения дока применяются при перестроении System UX, изменения анимации и эффектов — при старте VrShell. Нажми «Применить настройки»: VrShell и System UX перезапустятся оба, шлем при этом не перезагружается.\n\n"
                + "ДИАГНОСТИКА И ОГРАНИЧЕНИЯ\n"
                + "Логи выключены по умолчанию; включай их только для диагностики. Файловый лог ограничен по размеру и ротируется. Модуль не меняет системные APK на диске, но зависит от внутренних ресурсов Horizon OS — после обновления Meta совместимость может измениться. При сбое выключи модуль в LSPosed и перезагрузи гарнитуру.",
                "HOW HIDEQUESTBLOAT WORKS\n\n"
                + "The module has a settings app and an LSPosed component. Options are stored in Settings.System for the targeted system processes. Writes use Android's permission or root through su.\n\n"
                + "LSPOSED SCOPE\n"
                + "Select com.oculus.systemux, com.oculus.vrshell and com.oculus.guardian. System UX handles the dock and pause card; VrShell handles the home environment and Pathway; Guardian applies custom boundary colours. Reboot after first activation or changing the LSPosed scope.\n\n"
                + "GUARDIAN BOUNDARIES\n"
                + "Separate colours for the with-movement (roomscale) and without-movement (stationary) boundaries. Both are enabled by default and set to white #FFFFFF. Turn a switch off to restore its stock look. Colours apply immediately after selection or toggling; a scope change still requires a headset reboot.\n\n"
                + "DOCK AND PINNED APPS\n"
                + "Hide profile removes the avatar and collapses its slot. Battery percentage adds a live, width-adaptive value beside the battery icon. Hide battery icon leaves only that value and requires battery percentage. Hide notifications removes the whole notifications button; Hide unread counter removes only its badge. Hide passthrough removes that dock button. Hide Activity dot removes the indicator from your field of view during calls, screen recording and other active states; in-window controls are unaffected. Library remapping opens Lightning Launcher on tap and the stock Library on long press. Transparent pause placeholder removes only the card background and dark overlay; its image, title and actions remain. Browser, Store, Messenger and Share are automatically filtered from the dynamic pinned list. The pinned-app limit is 5–8 icons; up to five recent apps are added automatically as they become active. The Dock centers the icons and grows automatically to fit pinned apps, recent apps and the Library button without overlapping the clock. The Dock length slider compresses both side gaps evenly on its negative half (up to 48 px, never crossing the clock) and adds literal width on its positive half; Auto = 0, 25-point steps.\n\n"
                + "ANIMATION AND EFFECTS\n"
                + "The patch reads the FBCLAY asset from the VrShell APK or a split APK, edits selected data in memory and passes the buffer to the native interceptor. It never rewrites the installed APK. Native code waits for libshell.so and hooks AAsset open, read, length, seek and close calls so VrShell receives the patched buffer as its original asset. The patch validates the FBCLAY header, block indices, sizes and scene markers; on mismatch it aborts instead of guessing. The animation option changes the Pathway floor colour. Effects are independent: Disable snowflakes removes snowflakes; Disable upper clouds removes upper clouds; Disable wind streams removes side wind. An off switch keeps its effect visible.\n\n"
                + "APPLYING CHANGES\n"
                + "Dock changes apply when System UX rebuilds the dock; animation and environment effects apply when VrShell starts. Use Apply settings: it restarts both VrShell and System UX, and does not reboot the headset.\n\n"
                + "DIAGNOSTICS AND LIMITATIONS\n"
                + "Logging is off by default and should only be enabled while troubleshooting. The file log is size-limited and rotated. The module does not modify system APK files, but depends on internal Horizon OS resources that may change after Meta updates. If the interface becomes unstable, disable the module in LSPosed and reboot."
        );
        TextView body = text(help, 14, false);
        body.setPadding(dp(20), dp(12), dp(20), dp(12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new MaterialAlertDialogBuilder(this)
                .setTitle(t("Справка HideQuestBloat", "HideQuestBloat help"))
                .setView(scroll)
                .setPositiveButton(t("Закрыть", "Close"), null)
                .show();
    }

    private void chooseLanguage() {
        final String[] labels = {"Русский", "English"};
        final String[] values = {"ru", "en"};
        int selected = ru() ? 0 : 1;
        new MaterialAlertDialogBuilder(this)
                .setTitle(t("Язык приложения", "App language"))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    String selectedLanguage = values[which];
                    getSharedPreferences("settings", MODE_PRIVATE).edit()
                            .putString("language", selectedLanguage).apply();
                    writeLanguageSetting(selectedLanguage);
                    dialog.dismiss();
                    recreate();
                })
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .show();
    }

    /** Store the selected language in Settings.System so the hooked SystemUX process can read it. */
    private boolean writeLanguageSetting(String language) {
        if (NativeSettings.nativeNormalizeLanguage(language) < 0) return false;
        try {
            Settings.System.putString(getContentResolver(), Keys.APP_LANGUAGE, language);
        } catch (Throwable ignored) {
            // Fall back to the already available root path.
        }
        if (language.equals(Settings.System.getString(getContentResolver(), Keys.APP_LANGUAGE))) {
            return true;
        }
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c",
                    "settings put system " + Keys.APP_LANGUAGE + " " + language)
                    .redirectErrorStream(true).start();
            if (!process.waitFor(SU_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                process.destroy();
                return false;
            }
        } catch (Throwable t) {
            if (process != null) process.destroy();
            return false;
        }
        return language.equals(Settings.System.getString(getContentResolver(), Keys.APP_LANGUAGE));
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

        final boolean[] open = {false};
        body.setVisibility(View.GONE);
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
        // Keep the title and both controls on one optical centre line.
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(4), 0, dp(4));
        header.addView(text("HideQuestBloat", 20, true));
        TextView versionText = text("  " + version, 12, false);
        versionText.setTextColor(0xFF888888);
        header.addView(versionText);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        MaterialButton helpButton = actionButton("?", v -> showHelpDialog());
        helpButton.setTextSize(18);
        helpButton.setMinWidth(0);
        helpButton.setMinimumWidth(0);
        helpButton.setMinimumHeight(0);
        // Keep the content and layout square; this Material Components version
        // does not expose horizontal insets or the touch-target toggle.
        helpButton.setInsetTop(0);
        helpButton.setInsetBottom(0);
        helpButton.setPadding(0, 0, 0, 0);
        helpButton.setCornerRadius(dp(18));
        helpButton.setStrokeWidth(dp(1));
        header.addView(helpButton, new LinearLayout.LayoutParams(dp(36), dp(36)));
        languageButton = actionButton("", v -> chooseLanguage());
        languageButton.setTextSize(12);
        languageButton.setMinWidth(0);
        languageButton.setMinimumWidth(0);
        languageButton.setMinimumHeight(0);
        languageButton.setPadding(0, 0, 0, 0);
        languageButton.setInsetTop(0);
        languageButton.setInsetBottom(0);
        languageButton.setCornerRadius(dp(18));
        languageButton.setStrokeWidth(dp(1));
        LinearLayout.LayoutParams languageLp =
                new LinearLayout.LayoutParams(dp(52), dp(36));
        languageLp.setMarginStart(dp(6));
        header.addView(languageButton, languageLp);
        updateLanguageButton();
        root.addView(header);

        final LinearLayout dockCard = addGroup(root, t("Док", "Dock"));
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
                t("Скрыть точку активности", "Activity dot"),
                t("Скрывает точку активности перед глазами, которая отображается при звонке, записи экрана и в других активных состояниях.",
                        "Hides the activity dot in your field of view, shown during calls, screen recording and other active states."),
                Keys.HIDE_CALLBAR);

        librarySwitch = addSwitchRow(dockCard,
                t("Кнопка «Библиотека»", "Library button"),
                t("Нажатие — Lightning Launcher, удержание — библиотека.",
                        "Tap opens Lightning Launcher, long press opens the Library."),
                Keys.LIBRARY_REMAP);

        // Default off: Lightning is opened from the Library button, so its own dock tile is
        // redundant. Enable to keep that tile in the dock's recently-used list.
        launcherDockSwitch = addSwitchRow(dockCard,
                t("Показывать лаунчер в доке", "Show launcher in dock"),
                t("Выкл — Lightning не появляется в доке после запуска из «Библиотеки».",
                        "Off keeps Lightning out of the dock after launching it from the Library."),
                Keys.SHOW_LAUNCHER_IN_DOCK);

        destinationCardSwitch = addSwitchRow(dockCard,
                t("Прозрачная заглушка паузы", "Transparent pause placeholder"),
                t("Убирает фон заглушки паузы в приложении. Выключи, чтобы вернуть обычный вид.",
                        "Removes the pause placeholder background in the app. Turn it off to restore the normal appearance."),
                Keys.TRANSPARENT_DESTINATION_CARD);

        addPinLimitControl(dockCard);
        addTransitionControls(root);
        addPulseControls(root);
        addEffectsControls(root);
        addGuardianControls(root);

        final LinearLayout diagCard = addGroup(root, t("Диагностика", "Diagnostics"));
        logsSwitch = addSwitchRow(diagCard,
                t("Диагностические логи", "Diagnostic logging"),
                t("Подробный файл HQB выключен по умолчанию. Важные ошибки и статус хуков всё равно попадают в системный logcat.",
                        "Detailed HQB file logging is off by default. Essential errors and hook status still go to system logcat."),
                Keys.DIAGNOSTIC_LOGS);

        copyLogsButton = actionButton(t("Скопировать логи", "Copy logs"),
                v -> copyDiagnostics(copyLogsButton));
        addWideButton(diagCard, copyLogsButton, 8);

        addRestartVrShellControl(root);

        moduleStatus = text("", 13, false);
        moduleStatus.setPadding(0, dp(8), 0, 0);
        root.addView(moduleStatus);

        status = text("", 13, false);
        status.setPadding(0, dp(8), 0, 0);
        root.addView(status);

        TextView note = text(t(
                        "Область LSPosed: com.oculus.systemux, com.oculus.vrshell, com.oculus.guardian.",
                        "LSPosed scope: com.oculus.systemux, com.oculus.vrshell, com.oculus.guardian."),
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
                    + "Animation enabled: " + Prefs.read(this, Keys.VRSHELL_ANIMATION_ENABLED, 1) + System.lineSeparator()
                    + "Transition colour: " + colourLabel(Prefs.vrShellPathwayColor(this)) + System.lineSeparator()
                    + "Snowflakes disabled: " + Prefs.read(this, Keys.VRSHELL_SNOWFLAKES_DISABLED, 0) + System.lineSeparator()
                    + "Top clouds disabled: " + Prefs.read(this, Keys.VRSHELL_TOP_CLOUDS_DISABLED, 1) + System.lineSeparator()
                    + "Wind disabled: " + Prefs.read(this, Keys.VRSHELL_WIND_DISABLED, 1) + System.lineSeparator()
                    + "Pulse custom enabled: " + Prefs.read(this, Keys.VRSHELL_SPHERICAL_WIPE_ENABLED, 0) + System.lineSeparator()
                    + "Pulse colour: " + colourLabel(Prefs.vrShellSphericalWipeColor(this)) + System.lineSeparator()
                    + "Pulse disabled: " + Prefs.read(this, Keys.VRSHELL_SPHERICAL_WIPE_DISABLED, 0) + System.lineSeparator()
                    + "Launcher in dock: " + Prefs.read(this, Keys.SHOW_LAUNCHER_IN_DOCK, 0) + System.lineSeparator()
                    + "Patcher status: process-local state is reported by the VrShell log and NATIVE_STATUS markers below"
                    + System.lineSeparator()
                    + "Diagnostic logging: " + Prefs.read(this, Keys.DIAGNOSTIC_LOGS) + System.lineSeparator() + System.lineSeparator()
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

    /** Restarts VrShell so its direct transition hooks are attached to the new process. */
    private boolean restartVrShell() {
        // This is an intentional force-stop/relaunch, not a spontaneous VrShell crash.
        android.util.Log.i("HideQuestBloat/Apply", "requesting explicit VrShell force-stop/relaunch");
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c",
                    "am force-stop com.oculus.vrshell && "
                            + "am start -n com.oculus.vrshell/.MainActivity")
                    .redirectErrorStream(true)
                    .redirectOutput(new java.io.File("/dev/null"))
                    .start();
            boolean completed = process.waitFor(8, TimeUnit.SECONDS);
            int exitCode = completed ? process.exitValue() : -1;
            android.util.Log.i("HideQuestBloat/Apply", "VrShell restart completed="
                    + completed + " exitCode=" + exitCode);
            return completed && exitCode == 0;
        } catch (Throwable t) {
            android.util.Log.e("HideQuestBloat/Apply", "VrShell restart failed", t);
            return false;
        } finally {
            if (process != null) process.destroy();
        }
    }

    /**
     * Restarts System UX, which re-runs the module's dock hooks.
     *
     * <p>The process is named {@code com.oculus.systemux:SystemUX}, so pidof on the package
     * name alone misses it. The system respawns the process after the kill request; no
     * explicit launch or fixed sleep is needed.
     */
    private boolean restartSystemUx() {
        android.util.Log.i("HideQuestBloat/Apply", "requesting explicit SystemUX process restart");
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c",
                    "pids=\"$(pidof 'com.oculus.systemux:SystemUX' 2>/dev/null; "
                            + "pidof com.oculus.systemux 2>/dev/null)\"; "
                            + "[ -z \"$pids\" ] || kill -TERM $pids")
                    .redirectErrorStream(true)
                    .redirectOutput(new java.io.File("/dev/null"))
                    .start();
            boolean completed = process.waitFor(8, TimeUnit.SECONDS);
            int exitCode = completed ? process.exitValue() : -1;
            android.util.Log.i("HideQuestBloat/Apply", "SystemUX restart completed="
                    + completed + " exitCode=" + exitCode);
            return completed && exitCode == 0;
        } catch (Throwable t) {
            android.util.Log.e("HideQuestBloat/Apply", "SystemUX restart failed", t);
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
        showColourDialog(colourValue, Prefs.vrShellPathwayColor(this),
                Keys.VRSHELL_PATHWAY_COLOR, t("Цвет перехода", "Transition colour"),
                Keys.VRSHELL_ANIMATION_ENABLED, transitionSwitch, null, null);
    }

    /** Shared colour dialog used by both the transition and launch-pulse colours. */
    private void showColourDialog(TextView colourValue, int currentRgb, String colourKey,
                                  String title, String enableKey, CompoundButton enableSwitch,
                                  String clearKey, CompoundButton clearSwitch) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(12));
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView current = note(t("Текущий: ", "Current: ")
                + colourLabel(currentRgb));
        content.addView(current);

        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("#RRGGBB");
        input.setText(colourLabel(currentRgb).replace("#", ""));
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        content.addView(input, lp(12));

        TextView presetTitle = text(t("Готовые цвета", "Presets"), 14, true);
        presetTitle.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF9A9AA3));
        content.addView(presetTitle, lp(16));

        final String[] presetLabels = {
                t("графит", "graphite"), t("красный", "red"), t("синий", "blue"),
                t("зелёный", "green"), t("фиолетовый", "violet")};
        int[] loadedPresets = nativeColourPresets();
        if (loadedPresets == null || loadedPresets.length == 0) {
            loadedPresets = new int[]{0x121214, 0xF50010, 0x1E88E5, 0x43A047, 0x8E24AA};
        }
        final int[] presets = loadedPresets;

        final MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setView(scroll)
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .setPositiveButton(t("Применить цвет", "Apply colour"), null);

        final androidx.appcompat.app.AlertDialog dialog = builder.create();
        for (int i = 0; i < presets.length; i++) {
            final int rgbValue = presets[i];
            final String label = presetLabels[i % presetLabels.length];
            MaterialButton chip = actionButton(label + "  " + colourLabel(rgbValue),
                    v -> applyColour(rgbValue, colourValue, dialog, colourKey,
                            enableKey, enableSwitch, clearKey, clearSwitch));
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
                    applyColour(rgb, colourValue, dialog, colourKey,
                            enableKey, enableSwitch, clearKey, clearSwitch);
                });

        if (dialog.getWindow() != null) {
            // Fill the panel rather than wrapping the content.
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    /** Saves the colour off the UI thread; VrShell applies it on the next shell start. */
    private void applyColour(int rgb, TextView colourValue, androidx.appcompat.app.AlertDialog dialog,
                             String colourKey, String enableKey, CompoundButton enableSwitch,
                             String clearKey, CompoundButton clearSwitch) {
        dialog.dismiss();
        status.setText(t("Сохраняю цвет…", "Saving colour…"));
        new Thread(() -> {
            boolean saved = writeSetting(colourKey, rgb);
            boolean enabled = saved && (enableKey == null || writeSetting(enableKey, 1));
            boolean cleared = saved && (clearKey == null || writeSetting(clearKey, 0));
            final boolean ok = saved && enabled && cleared;
            runOnUiThread(() -> {
                if (!ok) {
                    status.setText(t("Не удалось сохранить цвет.", "Could not save the colour."));
                    return;
                }
                colourValue.setText(t("Текущий цвет: ", "Current colour: ") + colourLabel(rgb));
                if (enableSwitch != null) {
                    syncing = true;
                    enableSwitch.setChecked(true);
                    syncing = false;
                }
                if (clearSwitch != null) {
                    syncing = true;
                    clearSwitch.setChecked(false);
                    syncing = false;
                }
                status.setText(t("Цвет сохранён. Нажми «Применить настройки».",
                        "Colour saved. Press Apply settings."));
            });
        }, "hqb-save-colour").start();
    }

    /** Parses "RRGGBB" or "#RRGGBB"; returns -1 when the text is not a colour. */
    private int parseColour(String raw) {
        return nativeParseColour(raw);
    }

    private void addPulseControls(LinearLayout root) {
        final LinearLayout pulseCard = addGroup(root, t("Пульс запуска", "Launch pulse"));
        sphericalWipeColourSwitch = addSwitchRow(pulseCard,
                t("Настроить цвет импульса", "Customize launch pulse colour"),
                t("Выкл — сток. Вкл — выбранный цвет. Выбор цвета включает переключатель.",
                        "Off — stock. On — selected colour. Picking a colour enables this switch."),
                Keys.VRSHELL_SPHERICAL_WIPE_ENABLED);
        sphericalWipeDisabledSwitch = addSwitchRow(pulseCard,
                t("Отключить импульс", "Disable launch pulse"),
                t("Скрывает круглую подсветку при запуске игры.",
                        "Hides the circular glow when a game launches."),
                Keys.VRSHELL_SPHERICAL_WIPE_DISABLED);

        pulseCard.addView(text(t("Цвет импульса", "Launch pulse colour"), 15, true));
        TextView subtitle = text(t(
                "Тот же набор пресетов и hex-ввод, что и у цвета перехода.",
                "Same presets and hex input as the transition colour."), 11, false);
        subtitle.setTextColor(0xFF888888);
        pulseCard.addView(subtitle);

        final TextView colourValue = text(
                t("Текущий цвет: ", "Current colour: ")
                        + colourLabel(Prefs.vrShellSphericalWipeColor(this)), 13, false);
        colourValue.setTextColor(0xFFCCCCCC);
        pulseCard.addView(colourValue, lp(4));

        MaterialButton choose = actionButton(t("Выбрать цвет", "Choose colour"),
                v -> showColourDialog(colourValue, Prefs.vrShellSphericalWipeColor(this),
                        Keys.VRSHELL_SPHERICAL_WIPE_COLOR,
                        t("Цвет импульса", "Launch pulse colour"),
                        Keys.VRSHELL_SPHERICAL_WIPE_ENABLED, sphericalWipeColourSwitch,
                        Keys.VRSHELL_SPHERICAL_WIPE_DISABLED, sphericalWipeDisabledSwitch));
        pulseCard.addView(choose, lp(4));
    }

    private void addGuardianControls(LinearLayout root) {
        final LinearLayout card = addGroup(root, t("Границы Guardian", "Guardian boundaries"));
        card.addView(text(t("С перемещением (румскейл)", "With movement (roomscale)"), 15, true));
        guardianRoomscaleColorSwitch = addSwitchRow(card,
                t("Свой цвет", "Custom colour"),
                t("Выкл — исходный вид, вкл — выбранный цвет. Выбор цвета включает переключатель.",
                        "Off — stock, on — selected colour. Picking a colour enables this switch."),
                Keys.GUARDIAN_ROOMSCALE_COLOR_ENABLED);
        addGuardianColourPicker(card, "Цвет румскейла", "Roomscale boundary colour",
                Keys.GUARDIAN_ROOMSCALE_COLOR, Keys.GUARDIAN_ROOMSCALE_COLOR_ENABLED,
                guardianRoomscaleColorSwitch);

        card.addView(text(t("Без перемещения (стоячая)", "Without movement (stationary)"), 15, true));
        guardianStationaryColorSwitch = addSwitchRow(card,
                t("Свой цвет", "Custom colour"),
                t("Выкл — исходный градиент, вкл — выбранный цвет. Выбор цвета включает переключатель.",
                        "Off — stock gradient, on — selected colour. Picking a colour enables this switch."),
                Keys.GUARDIAN_STATIONARY_COLOR_ENABLED);
        addGuardianColourPicker(card, "Цвет стоячей границы", "Stationary boundary colour",
                Keys.GUARDIAN_STATIONARY_COLOR, Keys.GUARDIAN_STATIONARY_COLOR_ENABLED,
                guardianStationaryColorSwitch);

        TextView note = text(t("По умолчанию обе границы белые (#FFFFFF). Нужен com.oculus.guardian в scope Vector Manager; после первого добавления перезагрузи шлем. Цвета применяются сразу после выбора.",
                "Both boundaries default to white (#FFFFFF). Requires com.oculus.guardian in the Vector Manager scope; reboot after adding it for the first time. Colours apply immediately after selection."), 11, false);
        note.setTextColor(0xFF888888);
        card.addView(note, lp(8));
    }

    private void addGuardianColourPicker(LinearLayout card, String titleRu, String titleEn,
            String colourKey, String enableKey, CompoundButton enableSwitch) {
        final TextView colourValue = text(t("Текущий цвет: ", "Current colour: ")
                + colourLabel(Prefs.read(this, colourKey, 0x00FFFFFF)), 13, false);
        colourValue.setTextColor(0xFFCCCCCC);
        card.addView(colourValue, lp(4));
        MaterialButton choose = actionButton(t("Выбрать цвет", "Choose colour"),
                v -> showColourDialog(colourValue, Prefs.read(this, colourKey, 0x00FFFFFF),
                        colourKey, t(titleRu, titleEn), enableKey, enableSwitch, null, null));
        card.addView(choose, lp(4));
    }

    private void addEffectsControls(LinearLayout root) {
        final LinearLayout effectsCard = addGroup(root, t("Эффекты", "Effects"));
        snowflakesSwitch = addSwitchRow(effectsCard,
                t("Отключить снежинки", "Disable snowflakes"),
                t("Убирает снежинки.", "Removes the snowflakes."),
                Keys.VRSHELL_SNOWFLAKES_DISABLED);
        topCloudsSwitch = addSwitchRow(effectsCard,
                t("Отключить облака сверху", "Disable upper clouds"),
                t("Убирает верхние облачные эффекты.", "Removes the upper cloud effects."),
                Keys.VRSHELL_TOP_CLOUDS_DISABLED);
        windSwitch = addSwitchRow(effectsCard,
                t("Отключить потоки ветра", "Disable wind streams"),
                t("Убирает боковые потоки ветра.", "Removes the side wind streams."),
                Keys.VRSHELL_WIND_DISABLED);
    }

    private void addTransitionControls(LinearLayout root) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(12), 0, dp(10));

        final LinearLayout transitionCard = addGroup(root, t("Анимация", "Animation"));

        transitionSwitch = addSwitchRow(section,
                t("Изменить анимацию перехода", "Customize transition"),
                t("Выкл — сток. Вкл — кастомный цвет.",
                        "Off — stock. On — custom colour."),
                Keys.VRSHELL_ANIMATION_ENABLED);

        section.addView(text(t("Цвет анимации перехода", "Transition animation colour"), 15, true));
        TextView subtitle = text(t(
                "Цвет пола перехода. Остальные эффекты настраиваются отдельно.",
                "Transition floor colour. Other effects are configured separately."),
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

        MaterialButton choose = actionButton(t("Выбрать цвет", "Choose colour"),
                v -> showColourDialog(colourValue));
        buttons.addView(choose, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        section.addView(buttons, lp(4));

        transitionCard.addView(section);
    }

        /** Adds the VrShell restart action below all four settings groups. */
    private void addRestartVrShellControl(LinearLayout root) {
        MaterialButton apply = actionButton(
                t("Применить настройки", "Apply settings"), null);
        apply.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle(t("Применить настройки", "Apply settings"))
                .setMessage(t("Перезапустятся VrShell и System UX. Шлем не перезагружается, "
                                + "настройки сохраняются; переход и док применят изменения.",
                        "VrShell and System UX will restart. The headset is not rebooted and "
                                + "settings stay; the transition and the dock pick up the changes."))
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .setPositiveButton(t("Применить", "Apply"), (dialog, which) -> {
                    apply.setEnabled(false);
                    status.setText(t("Перезапускаю VrShell и System UX…",
                            "Restarting VrShell and System UX…"));
                    new Thread(() -> {
                        // Restart SystemUX while VrShell is still alive; then restart VrShell
                        // so its startup re-establishes the SystemUX service relationship.
                        boolean systemUx = restartSystemUx();
                        boolean shell = restartVrShell();
                        runOnUiThread(() -> {
                            apply.setEnabled(true);
                            updateModuleStatus();
                            if (shell && systemUx) {
                                if (moduleActiveInSystemUx()) {
                                    status.setText(t("Настройки применены.",
                                            "Settings applied."));
                                    status.setTextColor(0xFF64FF64);
                                } else {
                                    status.setText(t(
                                            "VrShell и System UX перезапущены, но модуль не активен "
                                                    + "в System UX. Включи HideQuestBloat в Vector Manager "
                                                    + "и добавь com.oculus.systemux, com.oculus.vrshell и com.oculus.guardian в scope.",
                                            "VrShell and System UX restarted, but the module is not active "
                                                    + "in System UX. Enable HideQuestBloat in Vector Manager "
                                                    + "and scope it to com.oculus.systemux, com.oculus.vrshell and com.oculus.guardian."));
                                }
                            } else if (shell || systemUx) {
                                status.setText(t("Применено частично: не удалось перезапустить "
                                                + (shell ? "System UX" : "VrShell") + ".",
                                        "Partly applied: could not restart "
                                                + (shell ? "System UX" : "VrShell") + "."));
                            } else {
                                status.setText(t("Не удалось перезапустить VrShell и System UX. "
                                                + "Перезапусти их вручную.",
                                        "Could not restart VrShell or System UX. "
                                                + "Restart them manually."));
                            }
                        });
                    }, "hqb-apply").start();
                }).show());
        addWideButton(root, apply, 12);

        // Sits directly under Apply: granting the write permission is what makes the saved
        // switches actually persist, so it belongs next to the button that applies them.
        grantButton = actionButton(t("Разрешить запись настроек", "Allow settings write"),
                v -> openWriteSettings());
        addWideButton(root, grantButton, 8);

        grantNote = text(t("Разрешение на запись системных настроек (иначе через su).",
                        "System settings write permission (otherwise su)."),
                12, false);
        grantNote.setTextColor(0xFF888888);
        root.addView(grantNote, lp(4));
    }

    /** Selects the stock or expanded Dock arrangement and persists it in Settings.System. */
    private void addDockModeControl(LinearLayout root) {
        stockDockSwitch = addSwitchRow(root,
                t("Стоковый док", "Stock dock"),
                t("Возвращает стоковый док без изменений. Если выключить — расширенный док: часы слева, приложения по центру, «Библиотека» закреплена справа.",
                        "Returns the stock dock unchanged. When off, the expanded dock is used: clock on the left, apps centered, and Library pinned on the right."),
                Keys.DOCK_LAYOUT_MODE, true, checked -> {
                    if (dockLengthControl != null) {
                        dockLengthControl.setVisibility(checked ? View.GONE : View.VISIBLE);
                    }
                });
    }

    /** Pinned-app limit; recent apps are included automatically as they become active. */
    private void addPinLimitControl(LinearLayout root) {
        addDockModeControl(root);
        addCountSlider(root,
                t("Закреплённые приложения", "Pinned apps"),
                Keys.DOCK_PIN_LIMIT, 8, 5, 8);
        addCountSlider(root,
                t("Недавние приложения", "Recent apps"),
                Keys.DOCK_RECENT_LIMIT, 5, 3, 5);
        root.addView(text(t(
                "Максимум недавних приложений в доке. Если недавних меньше — покажутся все.",
                "Maximum recent apps in the dock. If fewer exist, all are shown."),
                11, false), lp(2));
        addDockLengthSlider(root);
    }

        /** Manual extra Dock length (px): 0 = Auto, 25 px steps. */
        private void addDockLengthSlider(LinearLayout root) {
            final TextView value = text("", 16, false);
            final Slider slider = new Slider(this);
            slider.setValueFrom(0f);
            slider.setValueTo(100f);
            slider.setTickVisible(false);
            slider.setTrackStopIndicatorSize(0);
            slider.setLabelBehavior(
                    com.google.android.material.slider.LabelFormatter.LABEL_GONE);

            int current = Prefs.read(this, Keys.DOCK_LENGTH, 0);
            slider.setValue(dockLengthTrackPosition(current));
            value.setText(dockLengthLabel(current));
            final int initial = current;
            final int[] selectedPx = {current};

            slider.addOnChangeListener((s, v, fromUser) -> {
                int px = dockLengthValueFromTrack(v);
                boolean changed = selectedPx[0] != px;
                selectedPx[0] = px;
                value.setText(dockLengthLabel(px));
                value.setTextColor(MaterialColors.getColor(this,
                        com.google.android.material.R.attr.colorOnSurface, 0xFFE6E1E5));
                if (fromUser && changed) s.performHapticFeedback(
                        android.view.HapticFeedbackConstants.CLOCK_TICK);
                float snapped = dockLengthTrackPosition(px);
                if (Math.abs(v - snapped) > 0.001f) s.setValue(snapped);
            });

            slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
                @Override public void onStartTrackingTouch(Slider s) {
                    s.animate().scaleY(1.05f).setDuration(100).start();
                }
                @Override public void onStopTrackingTouch(Slider s) {
                    s.animate().scaleY(1f).setDuration(100).start();
                    final int px = selectedPx[0];
                    if (px == initial) return;
                    new Thread(() -> {
                        final boolean ok = writeSetting(Keys.DOCK_LENGTH, px);
                        runOnUiThread(() -> {
                            if (ok) {
                                status.setText(t("Сохранено: ", "Saved: ")
                                        + dockLengthLabel(px)
                                        + t(". Перезапусти System UX.", ". Restart System UX."));
                            } else {
                                selectedPx[0] = initial;
                                s.setValue(dockLengthTrackPosition(initial));
                                value.setText(dockLengthLabel(initial));
                                status.setText(t("Не удалось сохранить. Проверьте root.",
                                        "Could not save. Check root."));
                            }
                        });
                    }).start();
                }
            });

            LinearLayout controls = new LinearLayout(this);
            controls.setOrientation(LinearLayout.VERTICAL);
            controls.addView(text(t("Длина дока", "Dock length"), 15, true), lp(18));
        controls.addView(text(t(
                "0 — авто. Левее — короче (до −48 px), правее — длиннее (до +200 px). Шаг 25 px.",
                "0 = auto. Left = shorter (down to −48 px), right = longer (up to +200 px). Step 25 px."),
                11, false), lp(2));
            controls.addView(value, lp(2));
            controls.addView(slider, lp(4));
            dockLengthControl = controls;
            controls.setVisibility(Prefs.read(this, Keys.DOCK_LAYOUT_MODE, 1) == 1
                    ? View.VISIBLE : View.GONE);
            root.addView(controls, lp(4));
        }

        private String dockLengthLabel(int px) {
            if (px == 0) return t("Авто", "Auto");
            if (px < 0) {
                int compactPx = Math.round(Math.abs(px) * 48f / 100f);
                return "−" + compactPx + " px";
            }
            return "+" + px + " px";
        }

        /** Map the asymmetric [-100, +200] values to a symmetric track with Auto at 50%. */
        private float dockLengthTrackPosition(int px) {
            int value = Math.max(-100, Math.min(200, px));
            if (value <= 0) return (value + 100) * 0.5f;
            return 50f + value * 0.25f;
        }

        /** Snap the custom track to 25 px values while keeping zero at its visual midpoint. */
        private int dockLengthValueFromTrack(float position) {
            float clamped = Math.max(0f, Math.min(100f, position));
            if (clamped <= 50f) {
                return -100 + Math.round(clamped / 12.5f) * 25;
            }
            return Math.round((clamped - 50f) / 6.25f) * 25;
        }

        private void addCountSlider(LinearLayout root, String title, final String key,
                                    int defaultValue, int min, int max) {
            final TextView value = text("", 16, false);
            final Slider slider = new Slider(this);
            slider.setValueFrom((float) min);
            slider.setValueTo((float) max);
            slider.setStepSize(1f);
            slider.setTickVisible(true);
            slider.setTrackStopIndicatorSize(0);
            slider.setLabelBehavior(
                    com.google.android.material.slider.LabelFormatter.LABEL_GONE);

            int current = Prefs.read(this, key, defaultValue);
            current = Math.max(min, Math.min(max, current));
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
                        final boolean ok = writeSetting(key, count);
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

            root.addView(text(title, 15, true), lp(18));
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
        return addSwitchRow(root, title, subtitle, key, false, null);
    }

    /** Switch row for boolean settings; inverted writes 0 for checked and 1 for unchecked. */
    private CompoundButton addSwitchRow(LinearLayout root, String title, String subtitle,
                                        final String key, final boolean inverted,
                                        final java.util.function.Consumer<Boolean> afterChange) {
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
                final int value = (inverted ? !checked : checked) ? 1 : 0;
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
                            final boolean vrShellSetting =
                                    Keys.VRSHELL_ANIMATION_ENABLED.equals(key)
                                    || Keys.VRSHELL_SNOWFLAKES_DISABLED.equals(key)
                                    || Keys.VRSHELL_TOP_CLOUDS_DISABLED.equals(key)
                                    || Keys.VRSHELL_WIND_DISABLED.equals(key)
                                    || Keys.VRSHELL_SPHERICAL_WIPE_ENABLED.equals(key)
                                    || Keys.VRSHELL_SPHERICAL_WIPE_DISABLED.equals(key);
                            status.setText(vrShellSetting
                                    ? t("Сохранено. Нажми «Применить настройки».",
                                        "Saved. Press Apply settings.")
                                    : t("Сохранено. Нажми «Применить настройки».",
                                        "Saved. Press Apply settings."));
                            if (afterChange != null) afterChange.accept(checked);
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
        if (launcherDockSwitch != null) {
            launcherDockSwitch.setChecked(Prefs.read(this, Keys.SHOW_LAUNCHER_IN_DOCK) == 1);
        }
        if (logsSwitch != null) {
            logsSwitch.setChecked(Prefs.read(this, Keys.DIAGNOSTIC_LOGS) == 1);
        }
        if (destinationCardSwitch != null) {
            destinationCardSwitch.setChecked(Prefs.read(this, Keys.TRANSPARENT_DESTINATION_CARD, 1) == 1);
        }
        if (snowflakesSwitch != null) {
            snowflakesSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_SNOWFLAKES_DISABLED) == 1);
        }
        if (topCloudsSwitch != null) {
            topCloudsSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_TOP_CLOUDS_DISABLED, 1) == 1);
        }
        if (windSwitch != null) {
            windSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_WIND_DISABLED, 1) == 1);
        }
        if (transitionSwitch != null) {
            transitionSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_ANIMATION_ENABLED, 1) == 1);
        }
        if (sphericalWipeColourSwitch != null) {
            sphericalWipeColourSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_SPHERICAL_WIPE_ENABLED) == 1);
        }
        if (sphericalWipeDisabledSwitch != null) {
            sphericalWipeDisabledSwitch.setChecked(Prefs.read(this, Keys.VRSHELL_SPHERICAL_WIPE_DISABLED) == 1);
        }
        if (guardianRoomscaleColorSwitch != null) {
            guardianRoomscaleColorSwitch.setChecked(
                    Prefs.read(this, Keys.GUARDIAN_ROOMSCALE_COLOR_ENABLED) == 1);
        }
        if (guardianStationaryColorSwitch != null) {
            guardianStationaryColorSwitch.setChecked(
                    Prefs.read(this, Keys.GUARDIAN_STATIONARY_COLOR_ENABLED) == 1);
        }
        if (stockDockSwitch != null) {
            stockDockSwitch.setChecked(Prefs.read(this, Keys.DOCK_LAYOUT_MODE, 1) == 0);
        }
        if (dockLengthControl != null) {
            dockLengthControl.setVisibility(Prefs.read(this, Keys.DOCK_LAYOUT_MODE, 1) == 1
                    ? View.VISIBLE : View.GONE);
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
                Prefs.invalidate();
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
        Prefs.invalidate();
        return Prefs.read(this, key) == value;
    }
}
