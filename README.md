# HideQuestBloat

[![Download APK](https://img.shields.io/badge/Download-APK-brightgreen?style=for-the-badge&logo=android)](https://github.com/mazepaa/hidequestbloat/releases/latest)
[![Telegram](https://img.shields.io/badge/Telegram-@mazepaa-blue?style=for-the-badge&logo=telegram)](https://t.me/mazepaa)

[English](#english) | [Русский](#русский)

<a id="english"></a>

## English

**HideQuestBloat** is an LSPosed module for Meta Quest (Horizon OS). It customizes the system dock, battery display, Library button, pause card and startup transition directly inside the system UI.

### Features

- **Dock** — stock or expanded mode. In expanded mode, pinned and recent apps are centered between the status group and Library, and Library stays pinned on the right.
- **Dock controls** — pinned limit 5–8, recent apps 3–5, dock length slider (0 = Auto), hide notifications, unread badge, passthrough and call indicator.
- **Battery** — percentage in the status pill and optional hiding of the battery icon.
- **Library button** — short tap opens Lightning Launcher (install it separately); long press opens the stock Library.
- **Pause and transition** — transparent pause placeholder, custom transition colour, toggles for snowflakes, upper clouds and wind.
- **Guardian boundaries** — separate colours for the roomscale (with movement) and stationary (without movement) boundaries, each with its own switch. Both are enabled by default in white `#FFFFFF`; turn a switch off for the stock look.
- **Settings** — Russian/English or system language; diagnostic logging is off by default.

**Defaults:** expanded dock, profile hidden, pinned limit 8, recent limit 5, dock length 0, system language, diagnostics off, both Guardian boundaries enabled in white.

### Requirements

Rooted Meta Quest 3 / 3S with Zygisk and an active LSPosed framework. Enable HideQuestBloat in LSPosed and select `com.oculus.systemux`, `com.oculus.vrshell` and `com.oculus.guardian`. Reboot after the first enable or scope change.

### Installation

1. Download the [latest APK](https://github.com/mazepaa/hidequestbloat/releases/latest).
2. Enable the module in LSPosed and select all three packages above.
3. Open HideQuestBloat, configure the features and press **Apply settings**.

Horizon OS is proprietary and its internal interface may change. Compatibility with every headset model or future system update is not guaranteed.

### Acknowledgements

Thanks to [Lumince](https://github.com/Lumince) for the root app [Singularity](https://github.com/Lumince/singularity) and [Quest UX Patcher](https://github.com/Lumince/Quest-UX-Patcher).

<a id="screenshots"></a>

### Screenshots

| English | Русский |
|---|---|
| ![Dock settings](docs/screenshots/1en.jpg) | ![Настройки дока](docs/screenshots/1ru.jpg) |
| ![Dock controls](docs/screenshots/2en.jpg) | ![Слайдеры дока](docs/screenshots/2ru.jpg) |
| ![Animation and effects](docs/screenshots/3en.jpg) | ![Анимация и эффекты](docs/screenshots/3ru.jpg) |
| ![Pause placeholder](docs/screenshots/pause.jpg) | ![Transition](docs/screenshots/transition.jpg) |

<a id="русский"></a>

## Русский

**HideQuestBloat** — LSPosed-модуль для Meta Quest (Horizon OS). Настраивает системный док, отображение батареи, кнопку Library, карточку паузы и стартовый переход прямо внутри системного интерфейса.

### Возможности

- **Док** — стоковый или расширенный режим. В расширенном закреплённые и недавние приложения центрируются между статус-группой и Library, а Library закреплена справа.
- **Настройки дока** — лимит закреплённых 5–8, недавние приложения 3–5, длина дока (0 = авто), скрытие уведомлений, счётчика непрочитанных, passthrough и индикатора звонка.
- **Батарея** — процент в статус-панели и скрытие значка батареи.
- **Кнопка Library** — короткое нажатие открывает Lightning Launcher (установите его отдельно), долгое — стоковую Library.
- **Пауза и переход** — прозрачная заглушка паузы, свой цвет перехода, отключение снежинок, верхних облаков и ветра.
- **Границы Guardian** — отдельные цвета для границ с перемещением (румскейл) и без перемещения (стоячая), у каждой свой переключатель. По умолчанию обе включены и белые `#FFFFFF`; выключите переключатель, чтобы вернуть исходный вид.
- **Настройки** — русский/английский или язык системы; диагностические логи по умолчанию выключены.

**По умолчанию:** расширенный док, профиль скрыт, лимит закреплённых 8, лимит недавних 5, длина дока 0, язык системы, диагностика выключена, обе границы Guardian включены и белые.

### Требования

Meta Quest 3 / 3S с root, Zygisk и активным LSPosed. Включите HideQuestBloat в LSPosed и выберите пакеты `com.oculus.systemux`, `com.oculus.vrshell` и `com.oculus.guardian`. После первого включения или изменения scope перезагрузите шлем.

### Установка

1. Скачайте [последний APK](https://github.com/mazepaa/hidequestbloat/releases/latest).
2. Включите модуль в LSPosed и отметьте три пакета выше.
3. Откройте HideQuestBloat, настройте нужные пункты и нажмите **«Применить настройки»**.

Horizon OS — проприетарная система, её внутренний интерфейс может меняться. Совместимость со всеми моделями шлемов и будущими обновлениями не гарантируется.

### Благодарности

Спасибо [Lumince](https://github.com/Lumince) за рут-приложение [Singularity](https://github.com/Lumince/singularity) и [Quest UX Patcher](https://github.com/Lumince/Quest-UX-Patcher).

[Скриншоты](#screenshots) · [Telegram](https://t.me/mazepaa) · [Releases](https://github.com/mazepaa/hidequestbloat/releases)
