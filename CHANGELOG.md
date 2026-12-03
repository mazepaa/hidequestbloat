# Changelog

## 1.3.16

- Restored the in-app **Restart System UX** action and added a separate **Reboot headset** action.
- Both recovery actions first persist the global HideQuestBloat switch as OFF. The switch is never automatically re-enabled after restart; the user must confirm the stock shell is working and turn it back on manually.
- If the safety switch cannot be written, the restart is cancelled. This prevents a restart from relaunching the same hooks after a failure.
- The System UX restart uses the existing panel-first / VrShell-last order, but now runs only after the hook kill-switch is verified.

- Возвращена кнопка **Перезапустить System UX** и добавлена отдельная кнопка **Перезагрузить шлем**.
- Перед обоими действиями главный переключатель HideQuestBloat надёжно сохраняется в положении «выключено». После перезапуска он автоматически не включается — сначала нужно убедиться, что штатная оболочка работает, и только потом включить модуль вручную.
- Если не удалось записать защитный выключатель, перезапуск отменяется. Так после сбоя те же хуки не запустятся повторно автоматически.
- System UX перезапускается в прежнем порядке: панели сначала, VrShell последним; команда выполняется только после проверки защитного выключателя.

## 1.3.15

- **Fail-closed hook activation:** the global module switch, System UX hooks, and VrShell hooks are all off by default and must be enabled separately. Missing or unreadable settings mean hooks stay disabled.
- The VrShell transition patch is independently opt-in and is installed only when its setting is enabled and the replacement file is available.
- Removed the in-app force-stop/restart command for System UX. Apply changes with a normal headset reboot; use LSPosed Safe Mode or disable the module if recovery is needed.
- Fixed duplicate unconditional VrShell pathway installation.

- **Безопасное включение хуков:** главный переключатель, хуки System UX и хуки VrShell по умолчанию выключены и включаются отдельно. Если настройка отсутствует или недоступна, хуки не запускаются.
- Патч анимации VrShell включается отдельно и устанавливается только при включённой настройке и наличии файла замены.
- Удалена команда принудительного перезапуска System UX из приложения. Для применения настроек используется обычная перезагрузка шлема; для восстановления предусмотрен Safe Mode LSPosed или отключение модуля.
- Убрана повторная безусловная установка перехватчика VrShell.

## 1.3.14

- **New setting — Transparent pause placeholder.** Enable it to make the pause destination card's surface transparent and hide its separate dark image overlay. Disable it to restore the original Horizon OS placeholder appearance. The destination image, title, and action buttons are preserved.
- The setting is enabled by default to keep the transparent appearance from the previous build. After changing it, press **Restart System UX** or reopen the pause card to apply the change.
- The APK is now named **HideQuestBloat-1.3.14.apk**; the temporary `-hide-gradient` suffix has been removed from the version and filename.
- **Help wanted — Horizon OS Transition colour:** the Transition animation is a separate system effect and is not modified by the pause-placeholder switch. If you know where its colour is controlled (resource, shader/material parameter, or hook), please share a reproducible technical explanation or open an issue. Useful details include the Horizon OS build, class/resource name, and a minimal example.

- **Новая настройка — «Прозрачная заглушка паузы».** При включении фон карточки назначения становится прозрачным, а отдельный тёмный слой поверх изображения скрывается. При выключении возвращается исходный вид заглушки Horizon OS. Изображение назначения, заголовок и кнопки действий сохраняются.
- По умолчанию настройка включена, чтобы сохранить прозрачный вид предыдущей сборки. После изменения нажми **«Перезапуск System UX»** или заново открой карточку паузы.
- Имя APK теперь **HideQuestBloat-1.3.14.apk** — временный суффикс `-hide-gradient` удалён из версии и имени файла.
- **Нужна помощь с цветом Horizon OS Transition:** анимация Transition — отдельный системный эффект, переключатель заглушки её не меняет. Если знаешь, где задаётся её цвет (ресурс, параметр шейдера/материала или хук), поделись воспроизводимым техническим объяснением или создай issue. Особенно полезны версия Horizon OS, имя класса/ресурса и минимальный пример.

## 1.3.13-hide-gradient

- Made the pause destination card surface transparent and removed its separate dark image overlay. The destination image, title, and action controls remain available.
- Removed unused diagnostic probe classes from the APK.
- Earlier build name used the temporary `-hide-gradient` suffix; this is no longer used.

## 1.3.5

- The call banner is now transparent instead of hidden: its text and controls stay, only the opaque background is removed.
  Плашка звонка теперь прозрачная, а не скрытая: текст и кнопки остаются, убирается только непрозрачный фон.
- Help wanted: how to change the colour of the Immersive Transition background. The violet background of the transition is not stored in the ClayPackage (`Pathway_1p` / `Pathway_3p` tint parameters were changed with no visible effect), is not set through the engine uniform setter (`augmentsParams.u_tintColor` is never called during a transition), and does not appear among the 24 uniforms the shell sets while transitioning. If you know where Horizon OS picks that colour, please open an issue.
  Нужна помощь: как изменить цвет фона Immersive Transition. Фиолетовый фон перехода не хранится в ClayPackage (правка tint-параметров `Pathway_1p` / `Pathway_3p` не дала видимого эффекта), не задаётся через общий сеттер uniform'ов (`augmentsParams.u_tintColor` при переходе не вызывается) и не входит в 24 uniform'а, которые оболочка выставляет во время перехода. Если вы знаете, где Horizon OS берёт этот цвет — откройте issue.

## 1.3.4

- Added an opt-in diagnostic logging switch; logging is disabled by default and stops when switched off.
  Добавлен переключатель диагностических логов: по умолчанию они выключены и прекращают записываться после отключения.
- Removed the `-debug` suffix from APK filenames; CI artifact names continue to identify the build type.
  Убран суффикс `-debug` из имени APK; название CI-артефакта по-прежнему указывает тип сборки.

## 1.3.3

- Improved battery percentage discovery and receiver lifecycle for more reliable updates.
  Улучшен поиск элемента процента заряда и жизненный цикл приёмника батареи для более стабильного обновления.
- Made the battery percentage area resize dynamically to the current charge, without reserving space for `100%` at lower values.
  Ширина области процента теперь динамически зависит от текущего заряда: при низком проценте не резервируется место под `100%`.


## 1.3.2

- Added a persistent Russian/English language selector in the app settings.
  Добавлен постоянный переключатель русского и английского языков в настройках приложения.
- Clarified call indicator hiding: it hides the floating call dot that normally remains in the user's field of view.
  Уточнено описание скрытия индикатора звонка: скрывается плавающая точка, которая обычно постоянно находится перед глазами.
- Added support for both sideloaded and Meta Store Lightning Launcher packages; the sideloaded build is preferred when both are installed.
  Добавлена поддержка обычной APK-версии Lightning Launcher и версии из Meta Quest Store; если установлены обе, приоритет отдаётся APK-версии.

## 1.3.1

- Limited the pinned-app count to 5–8. Values above 8 may cause icons to overlap the clock.
  Ограничен диапазон количества закреплённых приложений: 5–8. Значения выше 8 могут привести к перекрытию иконок с часами.
- Added separate control over the unread notification badge.
  Добавлено отдельное управление бейджем непрочитанных уведомлений.
- Updated the app icon to a black-and-gray checkerboard.
  Обновлена иконка приложения: чёрно-серая шахматная сетка.
- Restored the option to hide the floating call indicator without affecting window control buttons.
  Возвращена настройка скрытия плавающего индикатора звонка без затрагивания кнопок управления окнами.
- Removed the View hierarchy diagnostic dump.
  Удалён диагностический дамп дерева View.

## 1.2.2

- Fixed the system panel restart order: individual panels are stopped first, and VrShell is restarted last.
  Исправлен порядок перезапуска системных панелей: сначала завершаются отдельные панели, VrShell перезапускается последним.

## 1.2.1

- Fixed the Restart System UX button so the interface no longer remains stuck in a waiting state.
  Исправлена кнопка перезапуска System UX: интерфейс больше не зависает в состоянии ожидания.
- Removed the unnecessary right-side spacing next to the battery percentage.
  Убран лишний отступ справа от процента батареи.

## 1.2.0

- Fixed battery percentage display.
  Исправлено отображение процента батареи.
- Simplified and compacted the settings screen.
  Упрощён и уплотнён экран настроек.

## 1.1.2

- Added a Restart System UX button to settings.
  Добавлена кнопка перезапуска System UX в настройках.

## 1.1.1

- Fixed LSPosed module loading caused by an invalid BOM in `xposed_init`.
  Исправлена загрузка модуля LSPosed из-за некорректного BOM в `xposed_init`.

## 1.1.0

- Added battery percentage display.
  Добавлено отображение заряда батареи в процентах.
- Added an option to hide the battery icon.
  Добавлена возможность скрыть значок батареи.
- Added separate toggles for the Notifications and passthrough buttons.
  Добавлены отдельные переключатели для кнопок уведомлений и passthrough.

## 1.0.0

- Added the ability to hide the avatar and profile button in the dock.
  Добавлено скрытие аватара и кнопки профиля в док-панели.
- Added configurable spacing for the clock area.
  Добавлен настраиваемый отступ области часов.
- Added Library button remapping.
  Добавлено переназначение кнопки «Библиотека».
- Increased the pinned-app limit to 8.
  Увеличен лимит закреплённых приложений до 8.
- Added filtering for four built-in apps from the pinned-app list.
  Добавлена фильтрация четырёх предустановленных приложений из списка закреплённых.
- Added APK builds through GitHub Actions.
  Добавлена сборка APK через GitHub Actions.
