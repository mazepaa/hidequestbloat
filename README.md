# HideQuestBloat

**HideQuestBloat** is an LSPosed module for customizing the Meta Quest dock on Horizon OS. It runs in the headset's system processes and lets you hide selected dock elements, change battery display, and configure the number of pinned apps.

## Features

- Hide the avatar and profile button from the dock.
- Remap the **Library** button: tap to open Lightning Launcher, long-press to open the stock Horizon OS Library.
- Display the battery level as a percentage.
- Hide the battery icon while keeping the percentage visible.
- Independently hide the Notifications button or only its unread counter.
- Hide the passthrough button.
- Hide the floating call indicator dot without affecting window control buttons.
- Set the pinned-app limit from **5 to 8**. The default is 8.
- Remove four built-in entries (Browser, Store, Messenger, and Share) from the dynamic pinned-app list.

Changes are applied to the system interface after restarting System UX. The app includes a button to do this.

## Compatibility

- Meta Quest 3 and Quest 3S.
- Horizon OS.
- Root access through Singularity.
- Magisk/Zygisk and LSPosed 1.9.x or a compatible fork.

Tested on **Meta Quest 3S**, Horizon OS build `3697600032300610`.

The module does not provide root access. Root and LSPosed must be installed and running separately.

## Installation

1. Install and launch Singularity Magisk to obtain root access.
2. Enable Zygisk.
3. Install LSPosed (Zygisk version) and make sure the framework is active.
4. Install the HideQuestBloat APK.
5. Open LSPosed and enable the module for both system packages:
   - `com.oculus.systemux`
   - `com.oculus.vrshell`
6. Open HideQuestBloat and grant the system-settings modification permission if Android requests it.
7. Enable the features you need and tap **Restart System UX**.

After updating the APK, simply reopen the app and restart System UX. Uninstalling the previous version is usually unnecessary: project builds use the same signing key.

## Settings

| Setting | Description | Default |
|---|---|---|
| Hide profile button | Removes the avatar and its dock area | Off |
| Battery percentage | Adds a numeric battery level | Off |
| Hide battery icon | Shows the percentage without the battery icon | Off |
| Hide Notifications button | Removes the Notifications button | Off |
| Hide unread counter | Hides the badge while keeping the Notifications button | Off |
| Hide passthrough | Removes the passthrough button | Off |
| Hide call indicator | Hides the floating call dot without affecting window controls | Off |
| Library button | Tap: Lightning Launcher; long-press: stock Library | On |
| Pinned-app limit | Maximum number of pinned dock apps, from 5 to 8 | 8 |

The app interface can be switched between Russian and English. The selected language is saved across restarts.

Either version of Lightning Launcher can be used for the Library button remapping:
- Sideloaded APK: `com.threethan.launcher`.
- Meta Quest Store version: `com.threethan.launcher.metastore`.

If both versions are installed, the module prefers the sideloaded build.

## Build

Builds are handled by GitHub Actions:

- A push to `main` or `feature/**` creates an APK artifact.
- A pull request targeting `main` runs a validation build.
- Pushing a tag matching `v*` builds the APK and publishes a GitHub Release.
- You can also start the workflow manually via **Actions → Build HideQuestBloat APK → Run workflow**.

The APK is signed with the project's persistent signing key so updates can be installed over previous versions. This key is intended for manual installation on a device, not for Google Play publishing.

## Known limitations

- Horizon OS updates may change internal dock element identifiers. Individual features may need adjustments after such updates.
- Lightning Launcher is required for Library button remapping.
- The list of built-in apps that can be filtered is hard-coded and cannot be edited in the app.

## Credits

Some technical approaches to working with the dock are based on research and ideas from [Quest-UX-Patcher](https://github.com/Lumince/Quest-UX-Patcher). HideQuestBloat is developed independently. Thanks to Lumince for the published research and original project.

## Disclaimer

This module modifies the Horizon OS system interface and uses root/LSPosed. Use it at your own risk. If enabling a feature causes problems, disable the module in LSPosed and reboot the headset.

---

# Русский

**HideQuestBloat** — LSPosed-модуль для настройки док-панели Meta Quest на Horizon OS. Он работает в системных процессах гарнитуры и позволяет скрывать отдельные элементы дока, менять отображение заряда и настраивать количество закреплённых приложений.

## Возможности

- Скрытие аватара и кнопки профиля в док-панели.
- Переназначение кнопки **«Библиотека»**: короткое нажатие открывает Lightning Launcher, долгое — штатную библиотеку Horizon OS.
- Отображение заряда батареи в процентах.
- Возможность скрыть значок батареи, оставив процент.
- Отдельное скрытие кнопки уведомлений или только счётчика непрочитанных.
- Скрытие кнопки passthrough.
- Скрытие плавающей точки-индикатора звонка без затрагивания кнопок управления окнами.
- Настройка количества закреплённых приложений от **5 до 8**. Значение по умолчанию — 8.
- Удаление четырёх предустановленных пунктов (Browser, Store, Messenger и Share) из динамического списка закреплённых приложений.

Настройки применяются в системном интерфейсе после перезапуска System UX. Для этого в приложении есть соответствующая кнопка.

## Совместимость

- Meta Quest 3 и Quest 3S.
- Horizon OS.
- Root-доступ через Singularity.
- Magisk/Zygisk и LSPosed 1.9.x либо совместимый форк.

Проверено на **Meta Quest 3S**, Horizon OS build `3697600032300610`.

Модуль не предоставляет root самостоятельно. Root и LSPosed должны быть установлены и запущены отдельно.

## Установка

1. Установи и запусти Singularity Magisk, получив root-доступ.
2. Включи Zygisk.
3. Установи LSPosed (Zygisk-версию) и убедись, что фреймворк активен.
4. Установи APK HideQuestBloat.
5. Открой LSPosed и включи модуль для двух системных пакетов:
   - `com.oculus.systemux`
   - `com.oculus.vrshell`
6. Открой HideQuestBloat и предоставь разрешение на изменение системных настроек, если система его запросит.
7. Включи необходимые функции и нажми **«Перезапустить System UX»**.

После обновления APK обычно достаточно снова открыть приложение и перезапустить System UX. Удалять предыдущую версию не требуется: сборки проекта используют один и тот же ключ подписи.

## Настройки

| Настройка | Назначение | По умолчанию |
|---|---|---|
| Скрыть кнопку профиля | Убирает аватар и его область на док-панели | Выкл. |
| Батарея в процентах | Добавляет числовое значение заряда | Выкл. |
| Скрыть иконку батареи | Оставляет процент без значка батареи | Выкл. |
| Скрыть кнопку уведомлений | Убирает кнопку уведомлений | Выкл. |
| Скрыть счётчик непрочитанных | Убирает бейдж, не скрывая кнопку уведомлений | Выкл. |
| Скрыть passthrough | Убирает кнопку passthrough | Выкл. |
| Скрыть индикатор звонка | Убирает плавающую точку звонка, не затрагивая кнопки окон | Выкл. |
| Кнопка «Библиотека» | Короткое нажатие — Lightning Launcher, удержание — штатная библиотека | Вкл. |
| Лимит закреплённых приложений | Максимум закреплённых приложений в доке, от 5 до 8 | 8 |

Язык интерфейса приложения можно переключать между русским и английским; выбор сохраняется после перезапуска.

Для переназначения кнопки «Библиотека» подходит любая версия Lightning Launcher:
- Обычная версия, установленная APK-файлом: `com.threethan.launcher`.
- Версия из Meta Quest Store: `com.threethan.launcher.metastore`.

Если установлены обе версии, модуль сначала откроет обычную (sideload) сборку.

## Сборка

Сборка выполняется GitHub Actions:

- Push в `main` или `feature/**` создаёт APK-артефакт.
- Pull request в `main` запускает проверочную сборку.
- Push тега формата `v*` запускает сборку и публикацию GitHub Release.
- Workflow также можно запустить вручную через **Actions → Build HideQuestBloat APK → Run workflow**.

APK подписывается постоянным ключом проекта, чтобы обновления устанавливались поверх предыдущей версии. Это ключ для установки на устройство вручную, не ключ публикации в Google Play.

## Известные ограничения

- После обновлений Horizon OS внутренние идентификаторы элементов док-панели могут измениться. В таком случае отдельные функции могут потребовать адаптации.
- Для переназначения кнопки «Библиотека» нужен Lightning Launcher.
- Список скрываемых предустановленных приложений задан в коде и не редактируется из интерфейса.

## Благодарности

Некоторые технические подходы к работе с док-панелью основаны на исследовании и идеях проекта [Quest-UX-Patcher](https://github.com/Lumince/Quest-UX-Patcher). Реализация HideQuestBloat развивается отдельно. Спасибо Lumince за опубликованные исследования и исходный проект.

## Предупреждение

Модуль изменяет системный интерфейс Horizon OS и использует root/LSPosed. Используй его на свой риск. Если после включения функции возникнут проблемы, отключи модуль в LSPosed и перезапусти гарнитуру.
