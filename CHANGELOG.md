## 1.4.61
- Keep the stock Library control visible independently of the Lightning remap preference.
- Re-arm and restore Library from the live AnytimeUI BarView hierarchy during DynamicAppsView layout, including when dock content lives outside Activity decor.
- Preserve the original Library click/hold hooks and the Dock length range −250…+250 px.

## 1.4.60
- Restored the complete Library button positioning implementation from the known 1.4.57 baseline; no new coordinate inference or custom parent/container translation.
- Kept the Library click, double-tap, long-press and stock Library launch hooks unchanged from that baseline.
- Preserved the Dock length range at −250…+250 px with 25 px increments.

## 1.4.59
- Restored the original adaptive Dock app-strip centring and Library slot; only the Library horizontal offset is adjusted.
- Matched the Library right inset to the measured clock/status-pill inset without translating the app container.
- Changed manual Dock length adjustment to −250…+250 px in 25 px steps.

## 1.4.58

- **True Dock centring**: centre the visible app-item group from its measured on-screen bounds, excluding the independent Library control. This avoids deriving the offset from a requested panel width that may differ from Horizon's applied BarView width.
- **Matched edge insets**: align Library's right edge to the measured left edge inset of the clock/status pill; remove the older competing translation pass. Recalculate both positions on subsequent Dock layouts.
- **Настоящее центрирование дока**: группа иконок центрируется по фактическим координатам, кнопка «Библиотека» исключается из расчёта.
- **Одинаковые отступы**: правая граница «Библиотеки» выравнивается по фактическому отступу часов; конфликтующий старый сдвиг удалён. Координаты пересчитываются при последующих раскладках дока.

## 1.4.57

- **Centred icons, independently aligned Library**: restore the 1.4.55 centred icon strip; position the Library button separately at the Dock's right edge using the same inset as the clock/status pill.
- **Dock length step**: change the manual slider increment from 5 px to 25 px.
- **Иконки по центру, «Библиотека» справа**: восстановлено центрирование ряда иконок как в 1.4.55; кнопка «Библиотека» отдельно выравнивается у правого края с тем же отступом, что и часы.
- **Шаг длины дока**: шаг ручной настройки изменён с 5 на 25 px.

## 1.4.56

- **Library at the right edge**: the AnytimeUI app strip keeps its native right alignment; the Library item no longer floats inward with the centred strip.
- **Safer, shorter automatic Dock**: automatic width is reduced by 100 px from the previous symmetric layout, with a minimum clearance after the status pill. Manual length adjustments remain relative to the new automatic size.
- **Pinned/recent limits**: pinned apps are capped at 10 (default 10), including trimming older saved lists; recent apps remain capped at 5.
- **No first-layout clipping**: calculate the strip width from the full adapter/model item count and measured tile pitch, not only the RecyclerView children currently visible at stock width.
- **«Библиотека» у правого края**: полоса приложений сохраняет штатное выравнивание вправо, кнопка больше не смещается внутрь вместе с центрированной полосой.
- **Более компактный авто-док**: автоматическая ширина уменьшена на 100 px относительно прежней симметричной раскладки, но сохраняется безопасный зазор после статусной панели.
- **Лимиты**: максимум 10 закреплённых приложений (по умолчанию 10), старые списки также обрезаются до 10; недавние остаются ограничены пятью.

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

