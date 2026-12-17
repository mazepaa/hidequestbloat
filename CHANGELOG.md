## 1.4.35

- Fix task-close request authentication by comparing the broadcast sender UID directly with the installed com.oculus.systemux package UID.
- Report received and expected UIDs when authentication fails, making vendor-specific sender behavior diagnosable.

## 1.4.34

- Replace the invalid ActivityManager.removeTask reflection and ineffective Android 14 background-kill request with a dedicated app-process root receiver.
- The SystemUX task switcher sends an explicit ordered request; HideQuestBloat verifies the sender and package, then runs `am force-stop --user current` through Magisk from its own app UID.
- The task is removed from the switcher only after the root command returns success; Magisk denial and timeout are shown as errors.
- System and Meta shell packages remain protected.

## 1.4.33

- Removed the Magisk su fallback from the SystemUX task switcher; it was rejected because root authorization belongs to the calling process.
- Closing a user app requests a background-process kill through ActivityManager and removes its Recents task. Failure is reported if Android rejects both operations.
- System packages remain protected.

## 1.4.32

- Exclude cached Android processes from the task switcher so apps left in memory from earlier use are not shown as active.
- Capture the output of the root force-stop command in diagnostics to expose Magisk or shell permission errors.
- Исключить кэшированные процессы Android из диспетчера задач, чтобы давно не запускавшиеся приложения не отображались как активные.
- Записывать вывод root-команды принудительной остановки в диагностику, чтобы видеть ошибки доступа Magisk или shell.

## 1.4.31

- Persist the selected RU/EN language in Settings.System so the SystemUX task switcher uses the app's language.
- Replace the truncated close-app toast with an inline error that shows the actual failure.
- Fall back to a Magisk root `am force-stop` request when SystemUX is denied FORCE_STOP_PACKAGES.
- Prefer the privileged system-error window layer so the task switcher can appear above ordinary app and VR windows; fall back only if Horizon rejects the higher window type. Log each rejected window type for diagnostics.
- Сохранять выбранный язык RU/EN в Settings.System, чтобы диспетчер SystemUX использовал язык приложения.
- Заменить обрезанное toast-уведомление при ошибке закрытия приложения на сообщение с реальной причиной.
- При отказе FORCE_STOP_PACKAGES использовать root-команду Magisk `am force-stop`.
- Сначала открывать диспетчер через привилегированный системный слой поверх обычных окон и VR-окон; использовать нижний тип окна только при отказе Horizon OS.


- Show only actual running user-app tasks; remove the UsageStats/process-history fallback that could list apps that were never launched in the current session.
- Exclude factory and updated system apps from the task switcher.
- Close an app by removing its task and requesting a package force-stop; report failure instead of silently removing its row.
- Keep the task switcher's Close button pinned below the scrollable list so it is always visible.
- Диспетчер показывает только реальные запущенные задачи пользовательских приложений; удалён резервный список UsageStats/процессов, который мог показывать приложения, не запущенные в текущем сеансе.
- Системные и обновлённые системные приложения исключены из списка.
- Закрытие приложения удаляет его задачу и запрашивает принудительную остановку пакета; при отказе системы строка не исчезает молча.
- Кнопка закрытия диспетчера закреплена под прокручиваемым списком и всегда остаётся видимой.

## 1.4.29

- Added an in-dock task switcher to the Library button: double-tap shows active app tasks and lets you switch to one.
- Single tap keeps the existing Lightning Launcher / Library behavior; long press still opens the stock Library.
- Добавлен диспетчер задач на кнопку «Библиотека»: двойное нажатие показывает активные приложения и позволяет переключаться между ними.
- Одиночное нажатие сохраняет прежнее поведение Lightning Launcher / «Библиотеки», долгое нажатие по-прежнему открывает стандартную «Библиотеку».

## 1.4.28.2

- Removed the **Disable pulse** switch and all of its code. It never reliably removed the white sweep in the transition, so it is gone rather than left in place doing nothing.
- The dock **Show launcher in dock** switch is unchanged and still hides Lightning after it is opened from the Library button.
- Убрана настройка **«Отключить пульс»** и весь её код. Она так и не убирала белую волну в переходе, поэтому удалена, а не оставлена «молча неработающей».
- Настройка **«Показывать лаунчер в доке»** не изменилась и по-прежнему скрывает Lightning после запуска из «Библиотеки».

## 1.4.28.1

- Release build of the 1.4.28 code: the last configuration where hiding Lightning in the dock works and entering/leaving apps is unaffected.
- Documentation updated: the restart control is now **Apply settings** (it restarts VrShell and System UX), **Show launcher in dock** is documented, and **Disable pulse** is marked as not working.
- Релизная сборка кода 1.4.28: последняя конфигурация, где скрытие Lightning в доке работает, а вход и выход из приложений не затронуты.
- Обновлена документация: кнопка перезапуска теперь **«Применить настройки»** (перезапускает VrShell и System UX), описана настройка **«Показывать лаунчер в доке»**, а **«Отключить пульс»** помечен как неработающий.

## 1.4.28

- **Show launcher in dock** switch (off by default): Lightning Launcher no longer reappears in the dock after it is opened from the Library button. Turn it on to keep the tile.
- **Allow settings write** now sits directly under **Apply settings**, next to the button whose result it protects.
- The entry/exit transition patch is unchanged from 1.4.25 and does not resize the FBCLAY container, so entering and leaving apps works as before.
- **Disable pulse** is still unreliable: the white sweep in the transition keeps appearing with the switch on. Measuring it is planned for the next build; treat the switch as not working for that effect.
- **«Показывать лаунчер в доке»** (по умолчанию выключена): Lightning больше не появляется в доке после запуска из «Библиотеки». Включи, если иконка нужна.
- Кнопка **«Разрешить запись настроек»** перенесена прямо под **«Применить настройки»** — рядом с кнопкой, результат которой она защищает.
- Патч перехода входа/выхода не отличается от 1.4.25 и не меняет размер контейнера FBCLAY, поэтому вход и выход из приложений работает как раньше.
- **«Отключить пульс»** пока работает ненадёжно: белая волна в переходе остаётся при включённом переключателе. Измерение отложено до следующей сборки; считай, что для этого эффекта переключатель не работает.

## 1.4.27

- Move **Allow settings write** directly under **Apply settings**, so the permission that makes saved switches persist sits next to the button that applies them.
- Add **Show launcher in dock** (off by default): Lightning Launcher stays out of the dock's recently-used list after it is opened from the Library button. Turn it on to keep the tile.
- The VrShell patch is the same as in 1.4.25.
- Кнопка **«Разрешить запись настроек»** перенесена прямо под **«Применить настройки»**: разрешение, от которого зависит сохранение переключателей, теперь рядом с кнопкой, которая их применяет.
- Добавлена настройка **«Показывать лаунчер в доке»** (по умолчанию выключена): Lightning не попадает в список недавних дока после запуска из «Библиотеки». Включи, если иконка нужна.
- Патч VrShell в этой сборке такой же, как в 1.4.25.

## 1.4.25

- The FBCLAY rejection message now carries the native reason, and the copied diagnostics show the last patch status, so a rejected container is diagnosable from the headset log.
- В сообщение об отказе FBCLAY добавлена причина от нативного кода, а скопированная диагностика показывает последний статус патча — отклонённый контейнер можно разобрать по логу очков.

## 1.4.24

- The FBCLAY rejection message now reports the block count and the state of every tracked block edit, so a failing block can be identified from the headset log.
- Сообщение об отказе FBCLAY теперь содержит количество блоков и состояние каждой отслеживаемой правки, поэтому проблемный блок можно определить по логу очков.

## 1.4.23

- The **Restart VrShell** button is now **Apply settings** and restarts both VrShell and System UX, so transition and dock changes apply in one step.
- The patch rejection message now includes the native reason, and the copied diagnostics list the last patch status, so a rejected FBCLAY container is diagnosable without a debugger.
- Кнопка **«Перезагрузить VrShell»** теперь называется **«Применить настройки»** и перезапускает и VrShell, и System UX — изменения перехода и дока применяются за один шаг.
- В сообщение об отказе патча добавлена причина от нативного кода, а скопированная диагностика показывает последний статус патча, поэтому отклонённый FBCLAY-контейнер можно разобрать без отладчика.

## 1.4.22

- Keep Lightning Launcher out of the dock's recently-used list (`AUI_PREFERENCES:aui_bar_apps_history`). Opening Lightning with the Library button used to put it at the head of that list, so it reappeared in the dock even though the library-model filters removed it.
- Only Lightning is dropped from that list; browser, store, messenger and share entries are left to the existing filters.
- Lightning Launcher больше не появляется в списке недавних приложений дока (`AUI_PREFERENCES:aui_bar_apps_history`). Запуск Lightning кнопкой «Библиотека» ставил его в начало этого списка, из-за чего он снова появлялся в доке, хотя фильтры модели библиотеки его убирали.
- Из этого списка удаляется только Lightning; записи browser, store, messenger и share оставлены существующим фильтрам.

## 1.4.21

- Add a **Disable pulse** switch: the pulse mesh behind the logo is removed from the entry scene by dropping its MeshPlatformComponent. The rest of the scene, including the sky, is untouched.
- The pulse edit runs before the entry-scene frame is compressed and is rejected when it cannot be applied, so the switch never silently does nothing. It also works with **Customize transition** turned off.
- Добавлен переключатель **«Отключить пульс»**: меш пульса за логотипом удаляется из сцены входа через удаление его MeshPlatformComponent. Остальная сцена, включая небо, не затрагивается.
- Правка пульса применяется до сжатия кадра сцены входа и отклоняется, если её не удаётся применить, поэтому переключатель не может молча ничего не делать. Работает и при выключенной настройке **«Изменить анимацию перехода»**.

## 1.4.20

- Identify dock entries through SystemUX's X.0h3.A03() package identifier and filter the DynamicAppsViewModel result before the adapter builds recent-app tiles.
- Элементы дока определяются по идентификатору пакета X.0h3.A03() в SystemUX; список DynamicAppsViewModel фильтруется до создания плиток недавних приложений.

- Re-check the dynamic dock source before every SystemUX update callback, not only when the source object is constructed.
- Do not cache negative Lightning matches: SystemUX may populate the app model asynchronously after creating the dock wrapper.
- Keep the Library button remap, long-press behavior, and transition patch unchanged.
- Источник динамического дока повторно фильтруется перед каждым обновлением SystemUX, а не только при создании объекта источника.
- Отрицательные совпадения Lightning больше не кэшируются: SystemUX может заполнить модель приложения асинхронно уже после создания элемента дока.
- Переназначение кнопки «Библиотека», долгое нажатие и патч перехода не изменялись.

## 1.4.19

- Detect Lightning Launcher in dock wrappers that reference BarItemData or AppPanelData, not only the library App model; log a small bounded sample of unmatched dock item fields for diagnosis.
- Keep the existing Library click handling and transition patch unchanged.
- Lightning Launcher теперь определяется и в элементах дока на основе BarItemData и AppPanelData, а не только модели App; для диагностики записывается ограниченная выборка полей неизвестных элементов.
- Обработчики «Библиотеки» и патч перехода не изменялись.

## 1.4.18

- Re-filter Lightning immediately before SystemUX reads the dynamic dock adapter item count, covering lists populated or replaced after adapter construction.
- The Library interaction hooks and transition patch are unchanged.
- Lightning повторно фильтруется непосредственно перед чтением количества элементов динамического дока SystemUX — в том числе после асинхронного заполнения или замены списка.
- Обработчики «Библиотеки» и патч перехода не изменялись.

## 1.4.17

- Filter Lightning from the dynamic-apps update source before the SystemUX adapter processes it; keep the post-construction adapter filter as a fallback.
- Both filters replace the list before RecyclerView updates run, rather than mutating it during item-count, item-access, or bind callbacks.
- Lightning удаляется из исходного списка динамических приложений до его обработки адаптером SystemUX; фильтр после создания адаптера оставлен как резервный.
- Списки заменяются до обновления RecyclerView, а не во время подсчёта, получения или привязки элементов.

## 1.4.16

- Hide both Lightning Launcher variants from the SystemUX dynamic dock list by filtering the adapter's backing items once after construction, before RecyclerView binds them.
- Keep the Library adapter item and click handling untouched; avoid mutating the list from item-count, item-access, or bind callbacks.
- Варианты Lightning Launcher удаляются из списка динамического дока SystemUX один раз после создания адаптера, до привязки элементов RecyclerView.
- Элемент «Библиотека» и его обработчики не затрагиваются; список больше не меняется во время подсчёта, получения или привязки элементов.

## 1.4.15

- Reduce the duplicate Library long-press suppression window from 1.4 seconds to 1 second.
- Сокращено окно подавления повторного удержания «Библиотеки» с 1,4 до 1 секунды.

## 1.4.13

- Restore the previously working SystemUX hooks for Library interaction; remove the unverified DynamicAppsContentAdapter dock filter that could interfere with the Library.
- Keep the earlier navigator hidden-item filtering path while Lightning Launcher dock hiding is investigated separately.
- Восстановлено прежнее поведение хуков SystemUX для работы библиотеки; удалён непроверенный фильтр DynamicAppsContentAdapter, который мог мешать открытию библиотеки.
- Сохранён предыдущий механизм скрытия элементов навигатора; скрытие Lightning Launcher в доке продолжим исследовать отдельно.

## 1.4.12

- Remove both Lightning Launcher variants from SystemUX's actual DynamicAppsContentAdapter dock data, with a binding guard for later updates and recycled tiles. The Library and app installation remain untouched.
- Stop injecting Lightning into the navigator hidden-app preferences; dock filtering is handled at the dock adapter instead.

- Оба варианта Lightning Launcher удаляются непосредственно из списка DynamicAppsContentAdapter в доке SystemUX; дополнительная проверка блокирует повторное появление при обновлениях и переиспользовании плиток. Библиотека и установка приложения не затрагиваются.
- Больше не изменяется список скрытых приложений навигатора: фильтрация выполняется непосредственно на уровне дока.

## 1.4.11

- Hide both Lightning Launcher package variants directly in SystemUX's navigator hidden-item storage.
- Make the stock Library long-press work when the touch lands on a clickable child view; invoke the original click listener on its actual view.
- Expand diagnostics to report whether SystemUX loaded the module and whether the navigator storage hook ran.

- Оба варианта Lightning Launcher скрываются непосредственно в хранилище скрытых элементов навигатора SystemUX.
- Исправлено удержание на «Библиотеке», когда касание попадает на дочерний элемент кнопки; исходный обработчик вызывается на правильном View.
- Диагностика теперь показывает загрузку модуля в SystemUX и срабатывание перехвата списка скрытых приложений.

## 1.4.10

- Added an in-app help panel in English and Russian, accessible from the settings header.
- Updated the settings header layout and language selector labels.
- Set the default dock options, pinned-app limit (8), transparent pause placeholder and transition settings. The transition uses black; upper clouds and side wind are disabled, while snowflakes remain enabled.
- Changed the Library view reference to a weak reference to avoid retaining a detached dock hierarchy.
- Clarified the pause-placeholder setting description.

- Добавлена встроенная справка на русском и английском языках, доступная из верхней панели настроек.
- Обновлены расположение элементов верхней панели и подписи переключателя языка.
- Установлены значения настроек по умолчанию: выбранные пункты док-панели, лимит закреплённых приложений 8, прозрачная заглушка паузы и параметры перехода. Цвет перехода — чёрный; верхние облака и боковые потоки отключены, снежинки остаются включёнными.
- Для ссылки на представление «Библиотеки» используется WeakReference, чтобы не удерживать удалённую из интерфейса иерархию док-панели.
- Уточнено описание настройки прозрачной заглушки паузы.

## 1.4.9-test

- Fixed upper-cloud disabling by hiding the 18 actual cloud-effect mesh transforms in the dedicated transition scene block; no shared sky meshes or home environment assets are changed.
- Moved the standalone Restart VrShell button below all four settings groups.
- Исправлено отключение верхних облачных эффектов: скрываются 18 соответствующих мешей в отдельном блоке сцены перехода; общие меши неба и домашняя среда не затрагиваются.
- Кнопка перезагрузки VrShell вынесена вниз, за пределы всех четырёх групп.

## 1.4.8-test

- Rebuild transition controls from the clean 1.4.7 baseline: custom animation colour affects only the transition floor; snowflakes, upper clouds and side wind have independent switches.
- Keep shared sky meshes, home environment textures and the exit dome untouched. All settings groups start collapsed; all new transition/effect switches default to stock.
- Пересобраны настройки перехода на чистой базе 1.4.7: пользовательский цвет меняет только пол перехода; снежинки, верхние облачные эффекты и боковые потоки ветра отключаются независимо.
- Общие меши неба, текстуры домашней среды и купол выхода не затрагиваются. Все группы свёрнуты при запуске; новые переключатели по умолчанию сохраняют стоковое поведение.

## 1.4.7

- Hide the white sky-paint dome in the three-dot Pathway transition while preserving the snowflakes, loading dots and logo.
- Add one transition enable switch and make colour changes save safely without running VrShell hooks in the settings process.
- Reduce startup allocation churn, remove unconditional LSPosed callback logging and correct the documented defaults and restart steps.
- Скрыт белый купол sky-paint в переходе Pathway с тремя точками; снежинки, точки загрузки и логотип сохранены.
- Добавлен единый переключатель перехода; выбор цвета сохраняется без запуска VrShell-хуков в процессе настроек.
- Уменьшены лишние выделения памяти при чтении ресурса, убрано безусловное логирование LSPosed, исправлены значения по умолчанию и инструкции по перезапуску.

## 1.4.6

- Replace VrShell pathway fisheye textures in FBCLAY blocks 23 and 78 with opaque white ASTC, preserving the original container layout. Home sky effects now run in the VrShell process instead of the unrelated NUX-D scene archive.
- Текстуры fisheye в блоках FBCLAY 23 и 78 заменяются непрозрачным белым ASTC с сохранением исходной структуры контейнера. Эффекты домашнего неба теперь обрабатываются непосредственно в VrShell, а не через посторонний архив NUX-D.

## 1.4.5

- Compact diagnostic reports: recent module logs, relevant process deaths and filtered crash frames only; capped at 90 lines.
- Диагностический отчёт сокращён: только последние записи модуля, завершения нужных процессов и отфильтрованные строки падений; максимум 90 строк.

## 1.4.4

- Initialize the NUX-D scene interceptor inside the NUX-D process and add the environment package to LSPosed scope.
- Исправлена точка запуска патча NUX-D: перехватчик теперь запускается непосредственно в процессе домашней среды, пакет добавлен в область LSPosed.

## 1.4.3

- Add an independent NUX-D home-environment option to hide the prism waves, floating motes and dome layers while preserving the skybox and floor.
- Добавлена отдельная настройка домашней среды NUX-D: скрывает призматические волны, парящие частицы и сегменты купола, сохраняя небо и пол.

## 1.4.2

- The default transition colour is graphite #121214 again; pure black cannot be encoded into the mesh slots.
- Цвет перехода по умолчанию снова графит #121214: чистый чёрный не кодируется в слоты мешей.

## 1.4.1

- New defaults: profile button, call banner, unread badge and passthrough hidden, battery percentage shown, transition patch enabled with a black colour. Copying logs now reports Logs copied. All logging stays off by default.
- Новые значения по умолчанию: кнопка профиля, плашка звонка, счётчик непрочитанных и passthrough скрыты, процент батареи показан, патч перехода включён с чёрным цветом. При копировании логов показывается «Логи скопированы». Все логи по умолчанию выключены.

## 1.4.0

- Release build. The colour picker's main button is now Apply colour, the choice is stored and patched in one step, and choosing a preset applies it immediately.
- Релиз. Основная кнопка выбора цвета теперь «Применить цвет», выбор сохраняется и применяется за один шаг, пресет срабатывает сразу.

## 1.3.55

- Fix the dialog type reported by the Material builder.
- Исправлен тип диалога, который возвращает Material-билдер.

## 1.3.54

- The colour picker is a full-screen dialog instead of a bottom sheet, so the preset list scrolls properly.
- Выбор цвета теперь полноэкранный диалог вместо нижней панели, список пресетов прокручивается нормально.

## 1.3.53

- The colour picker opens full screen and applies the chosen colour immediately; the separate Apply colour button is gone.
- Выбор цвета открывается на весь экран и сразу применяет выбранный цвет; отдельная кнопка применения убрана.

## 1.3.52

- Material dialogs everywhere and the colour chooser is now a Material bottom sheet with presets. The square-window attempt was removed because the shell blocks that service for ordinary apps.
- Все диалоги в Material-стиле, выбор цвета открывается нижней панелью Material с пресетами. Попытка квадратного окна убрана: оболочка закрывает этот сервис для обычных приложений.

## 1.3.51

- Allow the app to reach the shell's resize service so the settings panel can open square.
- Приложению разрешён доступ к сервису изменения размера оболочки, чтобы панель настроек открывалась квадратной.

## 1.3.50

- Open the settings panel as a square window by asking the shell's own resize service, the same IPC System UX uses.
- Панель настроек открывается квадратным окном через собственный сервис изменения размера оболочки — тот же IPC, что использует System UX.

## 1.3.49

- Fix the restart button initialisation order.
- Исправлен порядок инициализации кнопки перезапуска.

## 1.3.48

- Material buttons with press feedback, a Material slider for the dock pin limit, and the log-copy and permission buttons moved into the Diagnostics card.
- Кнопки Material с откликом на нажатие, слайдер Material для лимита закреплённых приложений, кнопки копирования логов и разрешений перенесены в карточку диагностики.

## 1.3.47

- Settings now match ShadeAlpha: collapsible filled cards, MaterialSwitch rows and MaterialButton actions. Release builds enable R8 and resource shrinking, which brings the APK back down.
- Настройки теперь как в ShadeAlpha: сворачиваемые карточки, переключатели MaterialSwitch и кнопки MaterialButton. В релизе включены R8 и сжатие ресурсов, что уменьшает APK.

## 1.3.46

- Fix the Material switch type: MaterialSwitch extends CompoundButton, not Switch.
- Исправлен тип переключателя: MaterialSwitch наследует CompoundButton, а не Switch.

## 1.3.45

- Settings screen rebuilt with Material Components: MaterialCardView groups, MaterialSwitch rows and a Material 3 dark theme. The Xposed hooks still use framework classes only.
- Экран настроек переведён на Material Components: группы MaterialCardView, переключатели MaterialSwitch и тёмная тема Material 3. Хуки по-прежнему используют только классы платформы.

## 1.3.44

- Compact card layout for the settings screen: grouped sections, rounded surfaces and tighter rows.
- Компактный вид настроек: сгруппированные секции, скруглённые карточки и более плотные строки.

## 1.3.43

- Remove white from the colour presets because it does not render reliably, and tidy the transition section: dividers between sections, one restart button next to the colour controls, and the current colour shown as its own line.
- Белый убран из пресетов, так как он отрисовывается ненадёжно. Раздел перехода приведён в порядок: разделители между секциями, одна кнопка перезапуска рядом с выбором цвета, текущий цвет отдельной строкой.

## 1.3.42

- Fix the sky mesh dispatch: block 226 was sent to the sky_paint patcher, which rejected the build.
- Исправлена диспетчеризация меша неба: блок 226 попадал в патчер sky_paint, из-за чего сборка отклонялась.

## 1.3.41

- The sky mesh now uses the same Zstd parameter sweep as the floor, so it accepts every colour too.
- Меш неба теперь использует тот же перебор параметров Zstd, что и пол, поэтому принимает любой цвет.

## 1.3.40

- Add the Zstd presets that fit the sky mesh for every colour, so the whole transition now takes the chosen colour.
- Добавлены пресеты Zstd, которые укладывают меш неба для любого цвета; теперь весь переход принимает выбранный цвет.

## 1.3.39

- Search Zstd window, chain and strategy settings when a recoloured mesh overflows its slot; this compresses the recolooured floor far below the original size, so custom colours now apply to every mesh.
- При нехватке места перебираются настройки Zstd (окно, цепочка, стратегия); перекрашенный пол сжимается заметно меньше исходного, поэтому произвольный цвет теперь применяется ко всем мешам.

## 1.3.38

- The sky mesh also falls back to stock colours when the chosen colour does not fit, so a colour is never rejected outright.
- Меш неба тоже откатывается к стоковым цветам, если выбранный цвет не влезает, поэтому цвет больше никогда не отклоняется целиком.

## 1.3.37

- Any colour now works: a mesh whose recoloured payload cannot be re-encoded keeps its stock colours instead of rejecting the whole patch, so the remaining meshes are still recoloured.
- Любой цвет теперь работает: если перекрашенный меш не удаётся закодировать в исходный размер, он остаётся стоковым, а остальные меши всё равно перекрашиваются.

## 1.3.36

- Add a colour picker for the transition: hex input plus presets, stored in the module settings and applied by the native patch.
- Replace the headset reboot button with a VrShell restart that keeps the session and module settings.
- Добавлен выбор цвета перехода: ввод hex и готовые пресеты, значение сохраняется в настройках модуля и применяется нативным патчем.
- Кнопка перезагрузки шлема заменена перезапуском VrShell: сессия и настройки модуля сохраняются.

## 1.3.35

- Try several Zstd levels for the recoloured entry scene so it still lands on a frame length that can be padded; a 1 to 7 byte shortfall used to reject the whole build.
- Для перекрашенной входной сцены перебираются несколько уровней Zstd, чтобы длина кадра снова позволяла дополнение; раньше недобор в 1–7 байт отклонял всю сборку.

## 1.3.34

- Fix the sky-paint mesh patch: a recoloured stream no longer has to hit the original Zstd frame length exactly. Any shortfall is padded with a skippable frame, which keeps every FBCLAY offset intact.
- Исправлен патч меша sky_paint: перекрашенный поток больше не обязан точно совпадать по длине с исходным Zstd-кадром. Недобор дополняется skippable-кадром, все смещения FBCLAY сохраняются.

## 1.3.33

- Keep only the wind removal; the entry and exit sky patches made the transition worse.
- Осталось только удаление ветра; патчи неба входа и выхода ухудшали переход.

## 1.3.32

- Fix the block dispatch after removing the entry-sky patch.
- Исправлена диспетчеризация блоков после удаления патча неба входа.

## 1.3.31

- Collapse sky_paint_dark in the exit scene instead of the entry sky.
- Схлопывается sky_paint_dark на выходе вместо неба на входе.

## 1.3.30

- Collapse the Pathway_1p sky mesh instead of recolouring it, so the entry transition no longer shows the violet background. The rewrite lands exactly on the block's original compressed size.
- Сетка неба Pathway_1p теперь схлопывается вместо перекрашивания, поэтому переход на входе больше не показывает фиолетовый фон. Размер блока побайтово совпадает с исходным.

## 1.3.29

- Report the exact rejection reason of the scene patcher through the module log.
- Причина отказа патчера сцены теперь пишется в лог модуля в явном виде.

## 1.3.28

- Fix the scene tint patcher: it now searches strictly inside the tint value object, so the Pathway_1p build is accepted again.
- Исправлен патчер оттенка сцены: поиск ограничен объектом значения, поэтому сборка Pathway_1p снова принимается.

## 1.3.27

- Test build: neutralises the violet sky tint from the Pathway_1p scene so the entry transition no longer uses that colour.
- Тестовая сборка: нейтрализуется фиолетовый оттенок неба из сцены Pathway_1p, чтобы переход на входе больше не использовал этот цвет.

## 1.3.26

- Fixed the crash loop that made the headset show only passthrough: every rewritten block is now padded back to its original compressed length, so the container keeps its exact size and the loader accepts it instead of aborting with `ErrorBadVersion`.
- The patched container is verified before it is used: all 274 block offsets must line up and the total size must equal the stock asset, otherwise the stock asset is served unchanged.
- Исправлен циклический краш, из-за которого шлем показывал только картинку с камер: каждый переписанный блок теперь дополняется до исходной сжатой длины, поэтому контейнер сохраняет точный размер и загрузчик принимает его вместо аварийного завершения с `ErrorBadVersion`.
- Изменённый контейнер проверяется перед использованием: смещения всех 274 блоков должны совпадать, а общий размер — равняться исходному. Иначе отдаётся оригинальный ресурс.

## 1.3.25

- The transition patch is now built entirely inside the VrShell process: the patched container is handed to the native interceptor as memory, so no file is written, no `su` is spawned and the shell can no longer stall or be killed by the watchdog while applying it.
- Turning the transition colour on or off no longer runs anything privileged: the switch is stored, and the change takes effect after a normal headset reboot.
- Патч перехода теперь собирается целиком внутри процесса VrShell: изменённый контейнер передаётся нативному перехватчику в памяти. Ничего не пишется на диск, `su` не запускается, и оболочка больше не может зависнуть или быть убита watchdog'ом во время применения.
- Включение и выключение цвета перехода больше не выполняет привилегированных операций: сохраняется настройка, изменение применяется после обычной перезагрузки шлема.

## 1.3.24

- Add an isolated VrShell FBCLAY transition patch: dark graphite background (#121214) and hidden side wind streams while preserving snowflakes, logo and dots.
- Keep the existing System UX and VrShell hooks independent from the optional native transition interceptor.
- Replace the force-stop shell restart action with a normal headset reboot that does not change module switches.
- Добавлен отдельный патч FBCLAY для анимации перехода VrShell: графитовый фон (#121214), боковые потоки скрыты; снежинки, логотип и точки сохранены.
- Основные хуки System UX и VrShell больше не зависят от дополнительного native-перехватчика перехода.
- Опасный force-stop оболочки заменён обычной перезагрузкой шлема без изменения переключателей модуля.

# Changelog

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
