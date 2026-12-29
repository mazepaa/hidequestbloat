# HideQuestBloat

[English](#english) | [Русский](#русский)

<a id="english"></a>

# English

**HideQuestBloat** is an LSPosed module for customizing the system dock and selected interface elements on Meta Quest running Horizon OS. It works inside the headset's system processes and applies changes directly to the existing interface — no replacement launcher or modified system APK is required.

The module lets you customize the dock, battery display, pinned apps and Library action, and replace the bright Horizon OS transition with a dark animation while preserving its snowflakes, loading dots and logo.

> **Requirements:** a rooted headset, Zygisk, and an active LSPosed framework. This app does not root the headset or install the framework for you.

## Features

### Dock appearance

- **Hide profile button** — hides the avatar/profile element from the dock.
- **Hide Notifications button** — removes the Notifications button from the dock.
- **Hide unread counter** — hides only the unread-count badge while leaving the Notifications button visible.
- **Hide passthrough** — removes the passthrough button from the dock.
- **Activity dot** — hides the indicator in your field of view during calls, screen recording and other active states. Window control buttons are not affected.

### Battery display

- **Battery percentage** — adds a numeric battery level next to the battery icon.
- **Hide battery icon** — hides the battery icon while keeping the percentage visible. Enable **Battery percentage** as well; this option is intended to work together with it.
- **Adaptive width** — the percentage area follows the actual text width. For example, a low value such as 9% does not reserve the same space as 100%.

### Pinned apps and Library

- **Pinned-app limit** — choose a maximum of 3 to 20 pinned apps. The default is 8. The dock grows automatically to fit the icons without covering the clock.
- **Recent-app limit** — choose how many recent (dynamic) apps the dock shows, from 3 to 5. The default is 5.
- **Dock length** — auto centers the icons and grows to fit pinned apps, recent apps and the Library button; the slider adds or removes up to 200 px (or −100 px) manually in 25 px steps.
- **Built-in app filtering** — removes Browser, Store, Messenger, and Share entries only from the recent-app list; pinned apps are never filtered.
- **Library button remapping** — a short tap opens Lightning Launcher; a long press opens the stock Horizon OS Library.

Lightning Launcher can be installed either as a sideloaded APK or from the Meta Quest Store. Supported package names:
- Sideloaded version: `com.threethan.launcher`
- Meta Quest Store version: `com.threethan.launcher.metastore`

If both versions are installed, the sideloaded version is preferred. The Library remapping option is enabled by default; install Lightning Launcher if you want to use the remapped short-tap action.

### Pause destination placeholder

- **Transparent pause placeholder** — enabled by default. It clears the pause destination card surface and hides its separate dark image overlay. Turn it off to restore the original Horizon OS appearance. The destination image, title, and action controls are kept. Reopen the pause card after changing the setting.
### Transition animation

- **Customize transition** — enabled by default. Hides the white dome in the three-dot Pathway transition while preserving the snowflakes, loading dots and logo.
- **Transition colour** — choose a preset or enter a custom hexadecimal colour. Black `#000000` is the default.
- **Disable snowflakes**, **Disable upper clouds** and **Disable wind streams** are independent. The upper-cloud and side-wind switches are enabled by default; snowflakes remain visible.
- Turn off **Customize transition** to restore the stock transition. Press **Apply settings** after changing these switches or the colour.

### Pinned apps and Library

- **Show launcher in dock** — off by default. Lightning Launcher does not return to the dock's recently-used list after it is opened from the Library button. Turn it on to keep the app tile.

### App settings

- **Russian / English interface** — switch the language from the button in the settings header. The selection is saved between launches.
- **Apply settings** — restarts VrShell and System UX, so transition and dock changes take effect without rebooting the headset.
- **Allow settings write** — grants the Android permission that lets saved switches persist. It sits directly under **Apply settings** and is hidden once granted.
- **In-app help** — the `?` button in the settings header opens a Russian or English guide to the available options and their behaviour.
- **Diagnostic logging** — optional troubleshooting logs. Logging is off by default; enable it only when investigating a problem. Turning it off stops new diagnostic entries.

## Screenshots

![HideQuestBloat settings in English — 1](docs/screenshots/1en.jpg)

![HideQuestBloat settings in English — 2](docs/screenshots/2en.jpg)

## Compatibility

- **Headsets:** Meta Quest 3 and Meta Quest 3S.
- **Operating system:** Horizon OS.
- **Root:** root access is required. The module does not provide root itself.
- **Framework:** Zygisk and LSPosed 1.9.x or a compatible fork.
- **Android API level:** the app declares Android 12 (API 31) as its minimum platform level.

Tested on **Meta Quest 3S**, Horizon OS build `3697600032300610`.

Horizon OS is proprietary software and its internal interface can change between system updates. Compatibility with every headset model or future Horizon OS release is not guaranteed.

## Installation

### Before you start

Make sure that:
1. The headset has working root access.
2. Zygisk is enabled in your root manager.
3. LSPosed is installed and its framework is active.

HideQuestBloat is a configuration app plus an LSPosed module. Installing the APK alone is not enough: LSPosed must load the module into the Horizon OS processes listed below.

### Install and activate

1. Install the latest **HideQuestBloat APK** from the [Releases](https://github.com/mazepaa/hidequestbloat/releases) page.
2. Open LSPosed and find HideQuestBloat in the module list.
3. Enable the module.
4. Open the module's scope settings and select both system packages:
   - `com.oculus.systemux`
   - `com.oculus.vrshell`
5. Make sure the LSPosed framework is active. If you have just enabled the module or changed its scope, reboot the headset so the framework can load it into the target processes.
6. Launch HideQuestBloat.
7. If Android asks for permission to modify system settings, grant it. The app can also try to write settings through root access.
8. Enable the features you want.
9. For transition and sky changes, press **Apply settings**. Dock changes apply when the dock is rebuilt; **Apply settings** also restarts System UX.

The app displays a status message after attempting to save a setting or restart the interface. If a setting cannot be saved, check root access and the system-settings permission.

## Settings reference

| Setting | What it does | Default |
|---|---|---|
| Hide profile button | Hides the avatar/profile area in the dock | On |
| Battery percentage | Displays the battery level as text | On |
| Hide battery icon | Hides the icon while leaving the percentage | Off |
| Hide Notifications button | Hides the Notifications button | Off |
| Hide unread counter | Hides only the unread badge | On |
| Hide passthrough | Hides the passthrough button | On |
| Activity dot | Hides the activity indicator during calls, screen recording and other active states; window controls are unaffected | On |
| Library button | Tap: Lightning Launcher; long press: stock Library | On |
| Show launcher in dock | Keeps the Lightning tile after it is opened from the Library | Off |
| Pinned-app limit | Sets the maximum to 3–20 pinned apps | 8 |
| Recent-app limit | Sets how many recent (dynamic) apps the dock shows, 3–5 | 5 |
| Dock length | Extra Dock length in px (−100…+200, 25 px steps, 0 = auto) | Auto (0) |
| Transparent pause placeholder | Clears the pause-card surface and overlay | On |
| Customize transition | Hides the white dome; keeps snowflakes, dots and logo | On |
| Transition colour | Sets the transition floor colour | `#000000` |
| Disable snowflakes | Removes transition snowflakes | Off |
| Disable upper clouds | Removes upper cloud effects | On |
| Disable wind streams | Removes side wind streams | On |
| Diagnostic logging | Enables additional troubleshooting messages | Off |

### How settings are applied

The settings screen stores values in Android's system settings so that the hooked Horizon OS processes can read them. Depending on the headset's permission state, the app uses the system-settings write permission or falls back to root.

Dock changes are read by the hooked System UX process and may need its next activity or dock rebuild. Transition and sky changes are applied inside VrShell. **Apply settings** restarts both shells, not the headset.

A full headset reboot is normally not needed once the module is active. A reboot may still be necessary after first enabling the LSPosed module or changing its scope.

## Troubleshooting

### The settings change, but the dock does not

- Confirm that HideQuestBloat is enabled in LSPosed.
- Confirm that **both** `com.oculus.systemux` and `com.oculus.vrshell` are selected in the module scope.
- Make sure the LSPosed framework is active.
- For transition and sky options, press **Apply settings**. For dock options, reopen the dock; **Apply settings** restarts System UX as well. If the module was just activated or its scope changed, reboot the headset.

### A setting does not save

- Confirm that root access is working.
- If Android shows a system-settings permission prompt, grant the permission to HideQuestBloat.
- Try changing the setting again. The app reports whether the value was saved.

### The Library button does not open Lightning Launcher

- Install Lightning Launcher.
- Check that the installed version is either the sideloaded package `com.threethan.launcher` or the Meta Quest Store package `com.threethan.launcher.metastore`.
- If both are installed, the module tries the sideloaded version first.
- The long-press action is reserved for the stock Horizon OS Library.

### Something stopped working after a Horizon OS update

Horizon OS updates can change internal view identifiers or layouts used by the system dock. This can affect individual hooks even if the module itself still loads. Check for a newer HideQuestBloat release before assuming that the headset or LSPosed installation is broken.

### How to collect diagnostic information

1. Open HideQuestBloat.
2. Enable **Diagnostic logging**.
3. Reproduce the issue.
4. Collect the relevant LSPosed logs and include your headset model, Horizon OS build number, and the steps that caused the problem.
5. Turn diagnostic logging off again when finished.

Diagnostic logging is disabled by default to avoid unnecessary log entries during normal use. Do not share personal data or unrelated system logs when reporting an issue.

## Known limitations

- The module modifies internal Horizon OS interface components. A system update can change those components and require a compatibility update.
- The tested configuration is Meta Quest 3S on Horizon OS build `3697600032300610`; other builds and models may behave differently.
- Library remapping requires a supported Lightning Launcher package for the short-tap action.
- The built-in recent-app filter is fixed to Browser, Store, Messenger, and Share; pinned apps are never filtered and the filter entries cannot currently be edited in the app.
- The pinned-app limit is intentionally restricted to 3–20 and the recent-app limit to 3–5; the dock centers the icons and expands automatically to fit them without covering the clock.
- The pause placeholder can be switched between transparent and the original Horizon OS appearance in app settings.
- Transition and sky patches target the FBCLAY layout verified on the tested Quest 3S firmware. A future Horizon OS update may change the asset structure and require a compatibility update.
- The module requires root, Zygisk, and LSPosed. It cannot work as a regular standalone Android app.

## Updating

Install newer releases from the [GitHub Releases](https://github.com/mazepaa/hidequestbloat/releases) page.

**One-time signing-key migration:** version **1.3.4** introduced the project's private release signing key. If you are upgrading from **1.3.3 or any earlier build**, uninstall the old app before installing 1.3.4. Android does not allow an app signed with a different certificate to be installed as an in-place update. Uninstalling the old app also clears its app-local preferences, such as the selected interface language.

After moving to 1.3.4, future releases signed with the same project key can be installed normally, without uninstalling first. Your LSPosed module scope may need to be checked again after reinstalling.

## Credits

Some of the technical approaches used to inspect and modify the Horizon OS dock are based on research and ideas from [Quest-UX-Patcher](https://github.com/Lumince/Quest-UX-Patcher). HideQuestBloat is an independent implementation. Thanks to Lumince for sharing the original research and project.

## Disclaimer

HideQuestBloat modifies the Horizon OS system interface through root access and LSPosed. Use it at your own risk. Features may behave differently across Horizon OS versions. If enabling the module causes problems, disable it in LSPosed and reboot the headset.

---

<a id="русский"></a>

# Русский

**HideQuestBloat** — LSPosed-модуль для настройки системной док-панели и отдельных элементов интерфейса Meta Quest на Horizon OS. Он работает внутри системных процессов гарнитуры и изменяет существующий интерфейс — без установки стороннего лаунчера вместо системного и без модификации системных APK.

Модуль позволяет настроить док-панель, отображение заряда, закреплённые приложения и кнопку «Библиотека», а также заменить яркий переход Horizon OS на тёмную анимацию, сохранив снежинки, точки загрузки и логотип.

> **Что потребуется:** root-доступ, Zygisk и работающий фреймворк LSPosed. Само приложение не получает root и не устанавливает фреймворк за тебя.

## Возможности

### Внешний вид док-панели

- **Скрытие кнопки профиля** — убирает аватар и элемент профиля из док-панели.
- **Скрытие кнопки уведомлений** — полностью убирает кнопку уведомлений.
- **Скрытие счётчика непрочитанных** — скрывает только бейдж со счётчиком, оставляя саму кнопку уведомлений.
- **Скрытие passthrough** — убирает кнопку passthrough из док-панели.
- **Точка активности** — скрывает индикатор перед глазами при звонке, записи экрана и других активных состояниях. Кнопки управления окнами не затрагиваются.

### Отображение заряда батареи

- **Батарея в процентах** — добавляет числовое значение заряда рядом со значком батареи.
- **Скрыть иконку батареи** — убирает значок, оставляя процент. Для этого также нужно включить пункт «Батарея в процентах»: настройка предназначена для совместной работы с ним.
- **Адаптивная ширина** — область процента подстраивается под фактическую ширину текста. Например, при 9% не резервируется столько же места, сколько потребовалось бы для 100%.

### Закреплённые приложения и «Библиотека»

- **Лимит закреплённых приложений** — позволяет выбрать максимум от 3 до 20 приложений. По умолчанию установлено 8. Док автоматически расширяется по числу иконок и не перекрывает часы.
- **Лимит недавних приложений** — сколько недавних (динамических) приложений показывает док: от 3 до 5. По умолчанию 5.
- **Длина дока** — авто центрирует иконки и подстраивается под закреплённые, недавние и кнопку «Библиотека»; слайдер добавляет или убирает до 200 px (или −100 px) вручную шагом 25 px.
- **Фильтрация встроенных приложений** — убирает Browser, Store, Messenger и Share только из списка недавних приложений; закреплённые не фильтруются.
- **Переназначение кнопки «Библиотека»** — короткое нажатие открывает Lightning Launcher, долгое нажатие — штатную библиотеку Horizon OS.

Lightning Launcher можно установить обычным APK-файлом или из Meta Quest Store. Поддерживаются следующие идентификаторы пакетов:
- Обычная версия (sideload): `com.threethan.launcher`
- Версия из Meta Quest Store: `com.threethan.launcher.metastore`

Если установлены обе версии, приоритет отдаётся обычной APK-сборке. Переназначение кнопки «Библиотека» включено по умолчанию; для действия по короткому нажатию установи Lightning Launcher.

### Заглушка карточки паузы

- **Прозрачная заглушка паузы** — включена по умолчанию. Делает фон карточки назначения прозрачным и скрывает отдельный тёмный слой поверх изображения. Выключи настройку, чтобы вернуть исходный вид Horizon OS. Изображение, заголовок и кнопки действий сохраняются. После изменения заново открой карточку паузы.

### Анимация перехода

- **Изменить анимацию перехода** — включено по умолчанию. Скрывает белый купол в переходе Pathway с тремя точками, сохраняя снежинки, точки загрузки и логотип.
- **Цвет перехода** — можно выбрать готовый цвет или указать собственный HEX-код. По умолчанию используется чёрный `#000000`.
- **Отключить снежинки**, **Отключить облака сверху** и **Отключить потоки ветра** — независимые настройки. Облака сверху и боковые потоки отключены по умолчанию; снежинки остаются видимыми.
- Выключи **«Изменить анимацию перехода»**, чтобы вернуть штатный переход. После изменения этих настроек перезапусти VrShell.

### Настройки приложения

- **Русский / английский язык** — переключается кнопкой в шапке настроек. Выбор сохраняется между запусками.
- **Перезапуск VrShell** — перезапускает оболочку, чтобы применить изменения перехода и неба без перезагрузки гарнитуры.
- **Справка в приложении** — кнопка `?` в верхней панели открывает руководство на русском или английском языке с описанием настроек.
- **Диагностические логи** — дополнительные записи для поиска проблем. По умолчанию выключены; включай их только при диагностике. После отключения новые диагностические записи прекращаются.

## Скриншоты

![Настройки HideQuestBloat на русском — 1](docs/screenshots/1ru.jpg)

![Настройки HideQuestBloat на русском — 2](docs/screenshots/2ru.jpg)

## Совместимость

- **Гарнитуры:** Meta Quest 3 и Meta Quest 3S.
- **Операционная система:** Horizon OS.
- **Root:** необходим root-доступ. Модуль не предоставляет его самостоятельно.
- **Фреймворк:** Zygisk и LSPosed 1.9.x либо совместимый форк.
- **Минимальная версия Android:** Android 12 (API 31).

Проверено на **Meta Quest 3S**, Horizon OS build `3697600032300610`.

Horizon OS — закрытая система, а её внутренний интерфейс может меняться после обновлений. Совместимость со всеми моделями гарнитур и будущими версиями Horizon OS не гарантируется.

## Установка

### Перед установкой

Убедись, что:
1. На гарнитуре работает root-доступ.
2. В менеджере root включён Zygisk.
3. LSPosed установлен, а его фреймворк активен.

HideQuestBloat состоит из приложения с настройками и LSPosed-модуля. Просто установить APK недостаточно: LSPosed должен загрузить модуль в указанные ниже системные процессы Horizon OS.

### Установка и активация

1. Скачай последнюю версию **HideQuestBloat APK** со страницы [Releases](https://github.com/mazepaa/hidequestbloat/releases).
2. Открой LSPosed и найди HideQuestBloat в списке модулей.
3. Включи модуль.
4. Открой настройки области действия модуля и отметь оба системных пакета:
   - `com.oculus.systemux`
   - `com.oculus.vrshell`
5. Убедись, что фреймворк LSPosed активен. Если ты только что включил модуль или изменил его область действия, перезагрузи гарнитуру, чтобы фреймворк загрузил модуль в нужные процессы.
6. Запусти HideQuestBloat.
7. Если Android запросит разрешение на изменение системных настроек, предоставь его. При необходимости приложение также пытается записывать настройки через root.
8. Включи нужные функции.
9. Для перехода и неба нажми **«Применить настройки»**. Изменения док-панели применяются при её перестроении; «Применить настройки» перезапускает и System UX.

После попытки сохранить настройку или перезапустить интерфейс приложение показывает статус операции. Если настройка не сохраняется, проверь root-доступ и разрешение на изменение системных настроек.

## Справочник настроек

| Настройка | Что делает | По умолчанию |
|---|---|---|
| Скрыть кнопку профиля | Убирает аватар и область профиля из док-панели | Вкл. |
| Батарея в процентах | Показывает заряд числом | Вкл. |
| Скрыть иконку батареи | Убирает значок, оставляя процент | Выкл. |
| Скрыть кнопку уведомлений | Убирает кнопку уведомлений | Выкл. |
| Скрыть счётчик непрочитанных | Убирает только бейдж со счётчиком | Вкл. |
| Скрыть passthrough | Убирает кнопку passthrough | Вкл. |
| Точка активности | Скрывает индикатор при звонке, записи экрана и других активных состояниях; кнопки окон не затрагиваются | Вкл. |
| Кнопка «Библиотека» | Нажатие — Lightning Launcher; удержание — штатная библиотека | Вкл. |
| Показывать лаунчер в доке | Оставляет иконку Lightning после запуска из «Библиотеки» | Выкл. |
| Лимит закреплённых приложений | Максимум от 3 до 20 приложений в доке | 8 |
| Лимит недавних приложений | Сколько недавних приложений показывает док, от 3 до 5 | 5 |
| Длина дока | Добавка к длине дока в px (−300…+600, шаг 5 px, 0 = авто) | Авто (0) |
| Прозрачная заглушка паузы | Убирает фон и затемнение карточки паузы | Вкл. |
| Изменить анимацию перехода | Скрывает белый купол, сохраняя снежинки, точки и логотип | Вкл. |
| Отключить снежинки | Убирает снежинки перехода | Выкл. |
| Отключить облака сверху | Убирает верхние облачные эффекты | Вкл. |
| Отключить потоки ветра | Убирает боковые потоки ветра | Вкл. |
| Диагностические логи | Включает дополнительные сообщения для поиска проблем | Выкл. |

### Как применяются настройки

Экран настроек сохраняет значения в системных настройках Android, чтобы системные процессы Horizon OS, в которые загружен модуль, могли их прочитать. В зависимости от разрешений гарнитуры приложение использует разрешение на запись системных настроек или пытается выполнить запись через root.

Изменения док-панели считываются процессом System UX и могут примениться после следующего обновления дока или активности. Изменения перехода и неба применяются внутри VrShell. **«Применить настройки»** перезапускает обе оболочки, а не всю гарнитуру.

Полная перезагрузка обычно не нужна, если модуль уже активен. Она может потребоваться после первой активации модуля в LSPosed или изменения его области действия.

## Решение проблем

### Настройки меняются, но док-панель не обновляется

- Проверь, что HideQuestBloat включён в LSPosed.
- Убедись, что в области действия модуля выбраны **оба** пакета: `com.oculus.systemux` и `com.oculus.vrshell`.
- Проверь, что фреймворк LSPosed активен.
- Для перехода и неба нажми **«Применить настройки»**. Для док-панели открой её заново; «Применить настройки» перезапускает и System UX. Если модуль только что был включён или менялась область действия, перезагрузи гарнитуру.

### Настройка не сохраняется

- Проверь, что root-доступ работает.
- Если Android показывает запрос на разрешение изменения системных настроек, выдай его приложению HideQuestBloat.
- Попробуй изменить настройку ещё раз. Приложение сообщает, удалось ли сохранить значение.

### Кнопка «Библиотека» не открывает Lightning Launcher

- Установи Lightning Launcher.
- Проверь, что установлен один из поддерживаемых пакетов: `com.threethan.launcher` или `com.threethan.launcher.metastore`.
- Если установлены обе версии, модуль сначала пытается открыть обычную APK-сборку.
- Долгое нажатие предназначено для открытия штатной библиотеки Horizon OS.

### После обновления Horizon OS что-то перестало работать

Обновления Horizon OS могут менять внутренние идентификаторы элементов или структуру системной док-панели. Из-за этого отдельные функции могут перестать работать, даже если сам модуль продолжает загружаться. Перед тем как искать проблему в гарнитуре или LSPosed, проверь, не вышла ли новая версия HideQuestBloat.

### Как собрать диагностическую информацию

1. Открой HideQuestBloat.
2. Включи **«Диагностические логи»**.
3. Повтори действие, при котором возникает проблема.
4. Собери соответствующие логи LSPosed и приложи модель гарнитуры, номер сборки Horizon OS и последовательность действий, приводящую к ошибке.
5. После диагностики снова выключи логирование.

По умолчанию диагностические логи отключены, чтобы не создавать лишние записи при обычном использовании. Не прикладывай к отчёту личные данные и посторонние системные логи, не относящиеся к проблеме.

## Известные ограничения

- Модуль изменяет внутренние компоненты интерфейса Horizon OS. После обновления системы их структура может измениться, и модулю потребуется адаптация.
- Проверенная конфигурация — Meta Quest 3S с Horizon OS build `3697600032300610`; на других моделях и сборках поведение может отличаться.
- Для короткого нажатия кнопки «Библиотека» с переназначением нужен поддерживаемый пакет Lightning Launcher.
- Список встроенных приложений для фильтрации недавних фиксированный: Browser, Store, Messenger и Share. Закреплённые приложения не фильтруются; изменить список через приложение пока нельзя.
- Заглушку карточки паузы можно переключать между прозрачным и исходным видом в настройках приложения.
- Лимит закреплённых приложений намеренно ограничен диапазоном 3–20, а недавних — 3–5; док автоматически расширяется по числу иконок и не перекрывает часы.
- Патчи перехода и неба рассчитаны на структуру FBCLAY, проверенную на указанной сборке Quest 3S. После обновления Horizon OS структура ресурсов может измениться, и потребуется обновление совместимости.
- Для работы необходимы root, Zygisk и LSPosed. Как обычное самостоятельное Android-приложение модуль не работает.

## Обновление

Устанавливай новые версии со страницы [GitHub Releases](https://github.com/mazepaa/hidequestbloat/releases).

**Однократный переход на новый ключ подписи:** в версии **1.3.4** был введён приватный ключ подписи релизов проекта. Если обновляешься с **1.3.3 или любой более ранней сборки**, сначала удали старое приложение, а затем установи 1.3.4. Android не позволяет установить поверх приложение, подписанное другим сертификатом. Удаление старой версии также сбросит локальные настройки самого приложения, например выбранный язык интерфейса.

После перехода на 1.3.4 последующие релизы с тем же ключом можно устанавливать обычным обновлением, без предварительного удаления. После переустановки проверь, что область действия модуля в LSPosed осталась включена.

## Благодарности

Некоторые технические подходы к исследованию и изменению док-панели Horizon OS основаны на исследованиях и идеях проекта [Quest-UX-Patcher](https://github.com/Lumince/Quest-UX-Patcher). HideQuestBloat — самостоятельная реализация. Спасибо Lumince за опубликованные исследования и исходный проект.

## Предупреждение

HideQuestBloat изменяет системный интерфейс Horizon OS с помощью root-доступа и LSPosed. Используй модуль на свой риск. Поведение функций может различаться в зависимости от версии Horizon OS. Если после включения модуля возникнут проблемы, отключи его в LSPosed и перезагрузи гарнитуру.
