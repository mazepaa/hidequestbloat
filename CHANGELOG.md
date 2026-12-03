# Changelog

## 1.3.13-hide-gradient

- Made the pause destination card surface transparent and removed its separate dark image overlay. The destination image, title, and action controls remain available.
- The Horizon OS Transition animation gradient/colour is **not changed** by this release and remains visible.
- Removed unused diagnostic probe classes from the APK; no background view-tree or destination-probe logging is installed.
- **Help wanted:** If you know how to change the colour used by the Horizon OS Transition animation, please explain the correct resource, shader/material parameter, or hook, or open an issue with technical details. The current investigation has not identified the colour source.

- Сделан прозрачным фон карточки назначения на экране паузы и убран отдельный тёмный слой поверх изображения. Само изображение, заголовок и кнопки действий остаются на месте.
- Градиент/цвет анимации Horizon OS Transition этим релизом **не изменяется** и остаётся видимым.
- Из APK удалены неиспользуемые диагностические классы; сборка не устанавливает фоновый сбор дампов дерева View или диагностику карточки назначения.
- **Нужна помощь:** если вы знаете, как изменить цвет анимации Horizon OS Transition, пожалуйста, объясните, где задаётся нужный цвет (ресурс, параметр шейдера/материала или хук), либо создайте issue с техническими подробностями. Пока источник этого цвета найти не удалось.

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
