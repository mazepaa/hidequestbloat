## 1.4.107

- Повторное выравнивание кнопки «Библиотека» после layout BarView и завершения изменения ширины панели.
- Первичное выравнивание выполняется отдельно от ряда приложений; повторная привязка запускается после изменения геометрии BarView. Смещение ряда −150 px сохранено.

## 1.4.106

- Убрано покадровое изменение translationX кнопки «Библиотека», конфликтовавшее со штатной анимацией SystemUX.
- Восстановление видимости и выравнивание по правому краю выполняются при layout-событиях, без OnPreDraw.
- Смещение ряда приложений −150 px и адаптивная ширина Dock сохранены.

## 1.4.105

- Возвращено только выравнивание кнопки «Библиотека» по правому краю BarView через translationX.
- Не изменяются visibility, alpha, drawable и штатная анимация SystemUX.
- Смещение ряда приложений −150 px и адаптивная ширина Dock сохранены.

## 1.4.104

- Возвращено полностью штатное управление кнопкой «Библиотека»: убраны принудительные visibility/alpha и ручное смещение translationX.
- Удалены покадровый observer и обработчик раскладки, которые перемещали Library относительно края панели.
- Сохранено смещение только ряда приложений на 150 px влево; изменение ширины внешней панели и обработка нажатий сохранены.

## 1.4.103

- Ряд приложений сдвинут ещё на 25 px влево: итоговое смещение 150 px. Кнопка «Библиотека» и её штатная анимация не менялись.

## 1.4.102

- Удалено вмешательство в штатные анимации кнопки «Библиотека»: SystemUX снова управляет её alpha и состоянием без обнуления длительности анимаций.
- Удалён экспериментальный обход, который принудительно менял alpha, tint, color filter и drawable у значка «Библиотека».
- Сохранён отдельный сдвиг только ряда приложений на 125 px влево.

## 1.4.101

- Усилено восстановление значка «Библиотека»: сбрасываются прозрачность, скрытие вложенных View и цветовые фильтры; позиция кнопки не меняется.
- Ряд приложений сдвинут на 125 px влево.

## 1.4.100

- Восстановлена непрозрачность значка «Библиотека» на вложенном ImageView/drawable; положение кнопки не меняется.
- Ряд приложений сдвинут на 100 px влево.

## 1.4.99

- Сдвинут только ряд приложений на 75 px влево; кнопка «Библиотека» и её позиционирование не менялись.

## 1.4.98

- Отменено ручное изменение положения ряда приложений: SystemUX снова самостоятельно задаёт ширину, отступы и позицию иконок.
- Сохранены текущая ширина внешней панели и независимое позиционирование штатной кнопки «Библиотека» без изменений.

## 1.4.97

- Зафиксирован постоянный левый отступ ряда приложений: 96 px после области часов и системного inset; положение больше не центрируется по изменяемой свободной ширине.
- Обновлены Rust-тесты геометрии под увеличенную на 40 px базовую ширину панели.

## 1.4.96

- Исправлен контракт геометрии Dock: Rust возвращает абсолютный левый отступ ряда приложений для фактически левоякорного контейнера, а не смещение от правого якоря.
- Устранено заниженное смещение, из-за которого после 1.4.95 ряд сдвигался вправо лишь частично.

## 1.4.95

- Исправлено положение ряда приложений: контейнер привязан к левому краю, поэтому безопасный отступ применяется вправо, а не влево.
- Смещение больше не уводит первые иконки за левую границу дока.

## 1.4.94
- Исправлен знак смещения ряда приложений: Rust-геометрия теперь применяется влево от правого якоря, библиотека больше не перекрывается иконками.
- Удалена накопительная покадровая коррекция, вызывавшая дрейф ряда; расчёт ширины и безопасной зоны остаётся в Rust.

## 1.4.93
- Перенесена покадровая коррекция положения иконок Dock в Rust; Java оставлена только для измерения координат Android View.
- Выравнивание рассчитывается по фактическим промежуткам между статусной областью, рядом приложений и контейнером библиотеки.

## 1.4.92

- Apply the complete Dock strip translation: resized panel width minus content width minus the native safe-span offset.
- Re-apply the calculated app-strip translation in the BarView pre-draw callback so Horizon animations cannot reset it between layout passes.
- Keep the stock Library edge alignment and the outer Dock resize animation unchanged.

## 1.4.91

- Apply the Rust-computed safe-span offset directly to the Dock app strip, fixing icons remaining at the left edge and overlapping the clock.
- Re-anchor the stock Library button in the BarView pre-draw callback so Horizon's per-frame animations cannot leave it beside the app icons while the Dock panel is wide.
- Keep the existing Library animation policy and outer Dock resize animation unchanged.

## 1.4.90
- Disable animations applied directly to the stock Library button while preserving the outer Dock resize animation.
- Disable intermediate Dock child clipping so measured icon centring does not crop icons at the app-strip viewport edge.
- Keep the Library button independently anchored to the BarView edge.

## 1.4.89
- Restore full-panel DynamicAppsView sizing and centre the measured app-icon group only after the live BarView has completed its ResizeIPC resize.
- Re-run icon centring when BarView bounds change, so the first layout cannot leave the app row at a stale offset.
- Keep the stock Library control independently anchored to the live BarView edge; no Rust stripShift is applied as a blind View translation.

## 1.4.88
- Reverted the 1.4.87 app-strip translation that shifted and clipped icons.
- Restored the known 1.4.59/1.4.61 layout: measured app-content width, centred strip inside the panel, and independent stock Library positioning.
- Re-arm and restore stock Library visibility from the live BarView subtree.

## 1.4.87

- Apply the Rust-computed `stripShift` directly to the right-aligned DynamicAppsView; remove the competing screen-coordinate centring pass that ignored the native geometry result.
- Keep the stock Library independently anchored to the live BarView edge after Dock layout and panel resize.

## 1.4.86

- Restore measured-bounds Dock centring: centre the actual visible app tiles in the live free span between the status pill and the stock Library control.
- Keep the stock Library anchored to its owning AnytimeUI BarView rather than the Activity decor root.
- Remove calculated padding-based centring; Rust remains responsible for required panel width, while live view bounds determine icon placement.

## 1.4.85

- Remove fixed-pixel Library offsets and duplicate parent/root layout observers; use the resized AnytimeUI window as the single Library edge reference.
- Reconcile Library placement from measured window and view bounds after Dock layout and adapter updates without cancelling the stock animation.
- Use identical left/right minimum and base clearances so the app row is centred in a genuinely symmetric safe span.
- Update Rust geometry expectations for the symmetric clearances.

## 1.4.84

- Anchor the stock Library button to the resized AnytimeUI Activity panel edge, not BarView's transient width during app/history refreshes.
- Avoid restarting the Library animation when its edge target is already correct.
- Remove the fixed 16 px app-row bias; centre the app row exactly in the available span between the clock and Library with equal clearances.

## 1.4.83

- Lock the stock Library button to BarView's measured right edge after layout; cancel stale SystemUX translation animations instead of competing with them or caching an obsolete translation.
- Move the app icon row a further 16 px left relative to 1.4.82; keep the Dock length slider at 25 px steps and −100…+200 px.

## 1.4.82
- Use Rust's calculated Library slot shift and animate it with Dock resizing; stop fighting the stock edge/translation animation from layout callbacks.
- Move the app row a further 4 px left within its safe area.
- Restore the Dock-length slider to 25 px increments and update both language descriptions.

## 1.4.81
- Restore the stock Library ViewPropertyAnimator instead of clamping its translation, which caused the button to snap or move without the Dock animation.
- Re-align the Library when the AnytimeUI window/BarView geometry changes so it follows panel expansion, including when launching an unpinned app.
- Centre the app row in the measured safe span between the clock and Library; remove the excessive rightward bias.
- Move Dock-length range policy into Rust: −100…+200 px, normalized to 5 px increments. Calculate independent left/right clearances so negative adjustments use available space instead of reserving the larger margin twice.
- Update the in-app Russian and English descriptions to match the actual slider range and step.

## 1.4.80

- Block the stock Library's horizontal ViewPropertyAnimator targets as well as direct translation writes, preventing the open/close animation from sliding the button into the app row.
- Bias the app-icon row right by half the measured clock-to-Library width difference, capped to preserve clearance; log the measured widths and applied offset.

## 1.4.79

- Pin the stock Library translation to its measured BarView anchor so SystemUX dock animations cannot slide it into the app row.
- Re-anchor after the Library's direct parent relayout, not only after BarView changes.
- Calculate app slots from pinned + recent app counts; exclude divider, Library and navigation rows from icon width.
- Calculate content from tile width plus actual inter-tile pitch, without adding a trailing gap.
- Include the measured Library width in the safe panel geometry and reduce the automatic outer gap while preventing overlap.

## 1.4.78

- Keep Library positioning tied to the BarView layout lifecycle; remove the second listener on the Library child to avoid competing position updates.
- Apply the requested 4 px symmetry offset directly in pixels, independent of display density.

## 1.4.77
- Capture the complete Library touch stream so long press opens stock Library and dragging cannot move the control.
- Keep the Library anchored to the BarView right edge after layout changes; reduce symmetry offset from 8 dp to 5 dp.

## 1.4.76

- Treat the stock Library control as a standalone BarView element, not an extra app slot. The app row is centred independently and its width no longer changes when Library is reparented or adapter data changes.
- Anchor Library to the BarView right edge on every layout pass, mirroring the clock inset and shifting it 8 dp right for visual symmetry.
- Track the full AnytimeUI Activity touch stream for long-press. This survives child View touch-target handoffs, cancels on real movement/release/cancel, and opens stock Library exactly once after the hold threshold.
- Keep the single/double-tap action pipeline and suppress the synthetic click following a successful hold.

## 1.4.75

- Mirror the clock's signed horizontal offset on the Library button; a left-shifted clock now moves Library slightly right by the matching amount.
- Keep the app-icon row geometrically centred as pinned/recent item counts change; the Library slot is excluded from the centred app width.
- Route Library tap and long-press interception through the concrete SystemUX View implementations instead of relying on base-View hooks.
- Align Rust long-press validation with Android's 500 ms long-press callback and launch the verified exported `LibraryActivity` without forcing an unnecessary new task.

## 1.4.74

- Fix missing Library button: the strip now spans the whole panel and centres the app row with `paddingLeft`; the Library child is translated inside the strip bounds (the previous build translated it outside the RecyclerView, which clipped it away). `clipChildren` tricks removed.

## 1.4.73

- Diagnostic: log `clipChildren`, strip translation, Library child translation/left/width/visibility right after the symmetric geometry is applied (Library button missing in 1.4.72).

## 1.4.72

- **Symmetric Dock**: the app row (pinned + divider + recent) is centred in the bar, the Library button sits at the right edge with the same inset as the clock pill on the left (both use the dock inset), so left and right margins match.
- **Library gestures as in 1.4.55**: tap opens Lightning, double tap opens the task switcher, long press opens the stock Library; the remap switch is honoured again (off = stock click). Click interception is restored at `View.performClick` / `View.performLongClick`, not only at the listener.
- **Ray drift tolerance**: holding the Library no longer cancels when the ray moves a couple of centimetres (slop raised from 28 dp to 120 dp) and an `ACTION_CANCEL` hand-off no longer drops the pending hold.
- **Симметричный док**: ряд приложений (закреплённые + разделитель + недавние) по центру, кнопка «Библиотека» у правого края с тем же отступом, что и часы слева (общий dock inset).
- **Жесты «Библиотеки» как в 1.4.55**: тап — Lightning, двойной тап — диспетчер задач, удержание — стоковая библиотека; переключатель ремапа снова работает (выкл = сток). Перехват возвращён на `View.performClick` / `View.performLongClick`, а не только на listener.
- **Допуск увода луча**: удержание «Библиотеки» больше не сбрасывается при уводе луча на пару см (slop поднят с 28 dp до 120 dp), а `ACTION_CANCEL` (передача жеста дочернему view) не отменяет ожидание.

## 1.4.71

- Restore stock Library visibility by filtering only stale Library identifiers at SystemUX's navigator-hidden storage boundary.
- Restore Library lifecycle arming on AnytimeUI resume and attach, while keeping Android view/event access in Java.
- Move Library hold timing, movement slop, long-press de-duplication, and hidden-ID decisions into the Rust core.
- Recognize both SystemUX Dock item-kind layouts (X.0h3.A00 and X.0h2.A08) so Library and divider entries are classified correctly.

## 1.4.70

- Constrain Dock length adjustment to −200…+200 px with 25 px steps and Auto at the centre.
- Keep unlimited recent apps and retain event-driven adaptive Dock updates.

## 1.4.69

- Replace the fixed 700 ms Dock retry with RecyclerView adapter lifecycle and data-change notifications.
- Recalculate adaptive Dock width when the live adapter is installed or reports inserted, removed, moved, or changed items.
- Treat a readable adapter item count as authoritative, including zero; use model counters only when the adapter count is unavailable, preventing stale slots from keeping the Dock oversized.
- Keep the existing unlimited recent-app behavior; no recent-app cap or slider.

## 1.4.68

- Re-run initial Dock layout after `DynamicAppsView` attaches, including a delayed pass after SystemUX has time to populate its first model snapshot.
- Keep the entire native Library button subtree visible during hover/focus transitions, not only the outer button View.
- Preserve unlimited recent apps; no recent-app cap or slider.

## 1.4.67

- Rebuild the Dock list from Horizon’s actual item types: pinned apps, the complete recent queue, fixed navigation entries, and Library at the far right.
- Recognize both enum layouts used by SystemUX (`X.0h3.A00` and `X.0h2.A08`); do not count navigation entries as recent apps.
- Preserve unlimited recent apps and calculate automatic Dock width from the actual fixed, divider, pinned, and recent item counts.

## 1.4.66

- Stabilize live Dock updates: stop replacing the RecyclerView adapter list from `getItemCount()`, which can invalidate an in-progress layout without an adapter notification.
- Recalculate pinned/recent fallback counts on every model snapshot, including empty sections, so stale slots cannot keep the Dock at an incorrect width.
- Keep recent apps unlimited; no recent-app cap or slider is reintroduced.

## 1.4.65

- Reinstall the Library layout observer when Horizon replaces the BarView ViewTreeObserver after detach/reattach.
- Prevent SystemUX from hiding the native Library control while Library remapping is enabled.
- Add focused diagnostics for the raw recent-history source and DynamicAppsViewModel item types/packages to identify why Horizon currently supplies only two recent entries.

## 1.4.64

- Keep the stock Library control visible from the first BarView layout and continuously align it to the right inset.
- Remove the recent-apps limit control; include every recent app returned by Horizon's live model and size the Dock automatically.

## 1.4.63

- Enforce a hard maximum of 10 pinned apps in both the pin service and returned pin list.
- Initial Library right-edge alignment attempt.

## 1.4.62

- Resolve the stock Library button from the live SystemUX AnytimeUI BarView root, not only the Activity decor tree.
- Rename Settings.System keys from `questalpha_*` to `hqb_*`; existing QuestAlpha values remain readable as a compatibility fallback.

## 1.4.55

- **Centring fix**: instead of padding the strip (RecyclerView placed the first item 20 px off), the strip now gets exactly the content width and is translated left by half of the spare space, so the icon row is truly centred in the bar. Padding is reset to 0.
- **Центрирование**: вместо отступов у полосы (RecyclerView клал первый элемент со смещением 20 px) полоса получает точно ширину содержимого и сдвигается влево на половину свободного места — иконки действительно по центру. Отступы сброшены в 0.

## 1.4.54

- **Icons centred, no blank space after the Library button**: the strip now spans the whole Dock bar and is padded equally on both sides so the icon row is centred; the panel width is `content + 2 × (status + gap)` in auto mode.
- **Dock length slider**: step reduced to 5 px; the slider adds/removes symmetric margin and can never overlap the status pill or clip the row. The 20-pinned limit fits within the range.
- **Pinned apps limit raised to 20** (was 10): slider 3–20 and the hook clamp.
- **Иконки по центру, без пустоты справа от «Библиотеки»**: полоса приложений растянута на весь док и отступает одинаково с обеих сторон; ширина в авто = содержимое + 2 × (статус + зазор).
- **Слайдер длины дока** — шаг уменьшен до 5 px; в авто иконки центрируются, слайдер добавляет/убирает симметричный отступ. Лимит в 20 закреплённых помещается.
- **Лимит закреплённых поднят до 20** (было 10): слайдер 3–20 и ограничение в хуке.

## 1.4.53

- Log the measured Dock strip width versus the requested LayoutParams width to diagnose the remaining 40 px discrepancy between lp width and measured width.

## 1.4.52

- Retry the Dock panel resize when the previous request was not reflected (e.g. the headset was asleep and AnytimeUI stopped); the next layout re-sends the request instead of being skipped by the cached last size.
- Повтор запроса изменения размера дока, если предыдущий не применился (очки спали, AnytimeUI остановлен): следующая раскладка снова отправляет запрос, а не пропускает его из-за кэша последнего размера.

## 1.4.51

- **Dock length slider fixed**: the manual length now applies only to the outer AnytimeUI panel, not to the app strip. Previously −300 px clipped the right icons and +600 px pushed the strip over the clock and left blank space after the last icon.
- **Auto Dock length** is computed statelessly: the strip keeps the stock left offset (768 px on this 200 dpi build) and the panel width = offset + the strip's content width, clamped so the strip never overlaps the status view.
- **Слайдер длины дока исправлен**: ручная длина теперь применяется только к внешней панели AnytimeUI, а не к полосе приложений. Раньше −300 px обрезал правые иконки, а +600 px задвигал полосу на часы и оставлял пустоту после последней иконки.
- **Автодлина дока** считается без состояния: полоса сохраняет штатный левый отступ (768 px при 200 dpi), а ширина панели = отступ + ширина содержимого, с ограничением, чтобы полоса не перекрывала статус.

## 1.4.50

- **Dock strip restored**: the recent-apps cap now applies only to the recent section returned by `DynamicAppsViewModel.A0V()`, so pinned apps, the recent apps and the stock Library item all stay in the Dock. Previously the whole list (pinned + divider + recent + Library) was cut to the recent limit, which hid the recent apps and the Library button.
- **Auto Dock length** now uses the real adapter item count (pinned + divider + recent + Library); added a manual **Dock length** slider in settings (auto, or −300…+600 px extra).
- **Док снова целиком**: ограничение недавних применяется только к секции недавних из `DynamicAppsViewModel.A0V()`, поэтому закреплённые, недавние и кнопка «Библиотека» остаются в доке. Раньше весь список (закреплённые + разделитель + недавние + «Библиотека») обрезался до лимита недавних, из-за чего пропадали недавние и кнопка «Библиотека».
- **Автодлина дока** теперь считается по реальному числу элементов адаптера (закреплённые + разделитель + недавние + «Библиотека»); в настройках добавлен слайдер **«Длина дока»** (авто или −300…+600 px).

## 1.4.49

- **Pinned apps** slider now spans 3–10 (was 5–10).
- **Recent apps** are independently capped by a new 3–5 slider.
- **Adaptive Dock**: the ResizeIPC call now sends transaction 101 (`AHo`) and a presence-flagged `VolumetricWindowToken`, matching VrShell's binder; the outer AnytimeUI panel grows with the shown pinned + recent icons so they fit without covering the clock.
- **Stock Library** opens reliably on every long press: the explicit `LibraryActivity` launch is attempted first (retried once), with the existing-task fallback only if that fails, because SystemUX lacks `REORDER_TASKS`.
- **Закреплённые приложения** — слайдер теперь от 3 до 10 (было 5–10).
- **Недавние приложения** — отдельный слайдер от 3 до 5.
- **Адаптивный док**: вызов ResizeIPC теперь использует транзакцию 101 (`AHo`) и `VolumetricWindowToken` с флагом наличия, как требует binder VrShell; внешняя панель AnytimeUI растёт по числу показанных закреплённых и недавних иконок и не перекрывает часы.
- **Стоковая библиотека** открывается при каждом удержании: сначала явный запуск `LibraryActivity` (с повтором), а фолбэк на существующую задачу — только если он не сработал, поскольку у SystemUX нет `REORDER_TASKS`.

## 1.4.48

- Reopen an existing stock Library singleTask by bringing its verified SystemUX task to the foreground; use an explicit CLEAR_TOP/SINGLE_TOP launch when no reusable task exists.
- Pass verified live task IDs to the authenticated root receiver so closing an app force-stops it and removes its Recents tasks, not just its process.

## 1.4.47

- Fix first-resize baseline calculation: preserve the original app-strip width when requesting outer AnytimeUI panel growth, so the Dock does not expand over the clock or clip the stock Library control.

## 1.4.46

- Fix adaptive Dock alignment: keep Horizon's native BarView sizing policy instead of assigning it a wider explicit width that shifts the bar, clips Library and pushes app icons to the right edge.
- Preserve the original BarView/app-strip measurements and resize only the outer volumetric panel through ResizeIPC.

## 1.4.45

- Launch the verified stock LibraryActivity directly on every long press and reorder an existing Library task to the foreground, avoiding the nested stock listener's one-time navigation behavior.
- Correct the recent-app model hook to the actual DynamicAppsViewModel (X.0nw.A0V) and enforce the five-recent limit there.
- Read the real visible pinned-item count from the pin-store list hook and combine it with recent items when sizing the Dock, rather than sizing from the DynamicAppsView adapter count alone.
- Log adapter, pinned, recent, and final width-slot counts so Dock sizing failures can be diagnosed precisely.

## 1.4.44

- Secure the exported root task receiver: accept close requests only from authenticated `com.oculus.systemux` broadcasts using Android 14 sender identity; fail closed when sender identity cannot be verified.
- Send authenticated sender identity from the SystemUX task switcher and show a 10-second timeout instead of leaving the close action stuck.
- Verify that a selected VR task actually becomes foreground after `moveTaskToFront`; fall back to its launch intent if the task does not return.
- Tolerate small XR controller-ray drift during Library long-press and preserve the hold across nested-view touch cancellation.
- Set the AnytimeUI Dock to ten pinned apps and five recent apps; recent items are capped independently of pinned apps.
- Resize the outer AnytimeUI volumetric panel through VrShell ResizeIPC using the activity's real VolumetricWindowToken, not just the inner BarView and app strip.

## 1.4.43

- Fix adaptive AnytimeUI Dock sizing when BarView uses WRAP_CONTENT/MATCH_PARENT; account for actual spacing between app tiles so the strip does not spill into notification controls.
- Keep Horizon's native Library click untouched when remapping is disabled; when long-press remapping is active, invoke the live nested stock listener before using explicit activity fallbacks.

## 1.4.42

- Raise the configurable Dock pin limit to 10 and resize the AnytimeUI app strip from its measured item count, so the Dock can grow and shrink with its actual icons.
- Keep the adaptive sizing hook scoped to the AnytimeUI Dock; Navigator UI is not modified.

## 1.4.41

- Detect Library holds from the actual dock touch stream, with movement cancellation and duplicate-event protection; long press always replays the stock Horizon Library action.
- Keep short tap and double tap separate; a completed hold cannot accidentally trigger the task switcher.
- Build the task switcher from Android's live task list first, so cached-process filtering cannot hide background tasks; use foreground/service processes only as a fallback when task enumeration is unavailable.

## 1.4.40

- Replay the current stock Library button click instead of relying on a stale listener reference; add a direct stock Library activity fallback.
- If Lightning Launcher is not installed or cannot start, automatically open the stock Horizon Library instead of leaving the dock button unresponsive.
- Keep single tap, double-tap task switcher, and long-press behavior distinct.
- Fall back to Android's currently-running task list when Horizon restricts process enumeration, without showing cached Recents entries.

## 1.4.39

- Declare QUERY_ALL_PACKAGES so the app-side root receiver can resolve packages selected by the privileged SystemUX task switcher.
- Keep the explicit protected-package denylist and root force-stop flow unchanged.

## 1.4.38

- Allow closing installed user-facing Meta/Quest apps even when Android marks them as system or updated-system packages.
- Keep explicit protection for Android SystemUI, VrShell, SystemUX, and HideQuestBloat itself.

## 1.4.37

- Keep HideQuestBloat as a regular APK; remove the privileged-app installation requirement.
- Execute `su -c am force-stop` from the HideQuestBloat app process, not from injected SystemUX.
- Run the root request asynchronously and return Magisk errors to the task switcher.

## 1.4.36

- Install HideQuestBloat as a systemless privileged app through a Magisk module and allowlist Android's FORCE_STOP_PACKAGES permission.
- Replace the sender-UID check and Magisk su command with ActivityManager force-stop executed by HideQuestBloat's own privileged UID.
- Require callers of the close-task receiver to hold FORCE_STOP_PACKAGES; system packages remain protected.

## 1.4.35

- Fix task-close request authentication by comparing the broadcast sender UID directly with the installed com.oculus.systemux package UID.
- Report received and expected UIDs when authentication fails, making vendor-specific sender behavior diagnosable.

