## 1.5.23

- Move recent-count normalization and expanded pinned/recent list policy into Rust.
- Build missing recent dock wrappers from the SystemUX App model so configured recent slots are not limited to already-bound views.
- Size the dock from the full adapter count, not only currently attached RecyclerView children.
- Anchor Library through native layout parameters; preserve RecyclerView item animations and remove the per-frame anchor.
- Keep CI builds source-identical; remove hidden patch injection.

## 1.5.19
- Restore the previously working dock layout and Library placement path; remove the 1.5.18 BarView re-anchoring and deferred panel-resize geometry changes that distorted the dock.
- Retain the independent avatar measurement and notification badge-container fixes from 1.5.18.

## 1.5.18
- Keep the Library button anchored in the BarView hierarchy, including when it is hosted beside DynamicAppsView rather than inside the app list.
- Wait for the outer AnytimeUI panel resize before changing the inner dock width, preventing the app strip from overlapping the Library or clipping the status area.
- Let Horizon measure SystemStatusView naturally; remove the stale first-layout width pin that could crop the profile avatar.
- Hide the unread-badge container together with its text so the empty blue dot is removed as well.

## 1.5.17
- Correct NUL-terminated native watcher status markers after removing the adaptive fallback.
- Keep the event-driven watcher diagnostics compatible with the existing NATIVE_STATUS reader.

## 1.5.16
- Remove the 60-second adaptive loader scan and its repeated wakeups.
- Keep one initial loaded-library scan, then sleep on eventfd until Runtime reports a completed native-library load; no periodic scan or timer remains.
- Preserve the native watcher as a blocking, zero-CPU event wait while no library is loading.

## 1.5.15
- VrShell now registers a Settings.System ContentObserver before checking transition options.
- Transition colour and effect switches are applied immediately when settings change; enabling them after VrShell starts installs the native decoded-buffer hook, and disabling all options turns off patch dispatch.
- No timer, polling loop, or required VrShell restart was added for transition setting changes.

## 1.5.14
- Preserve the status-pill touch target when hiding the profile avatar so clock and quick-settings actions remain clickable.
- Treat task removal as best-effort; a successful force-stop is reported as a successful close even if Horizon has already removed the task.
- Apply the Expanded recent-app planner at the live data-source update boundary as well as the ViewModel result.
- Identify the divider through the ViewModel's canonical A0F item and do not count package-less structural records as recent apps.
- Reuse A0V Dock wrappers for raw A09 app records rather than inserting incompatible raw App objects into RecyclerView's model.
- Add Rust regression coverage for removing an empty recent divider.

## 1.5.13
- Recent apps: the 3-5 limit is applied by the Rust planner after hidden packages are removed, so hidden apps do not consume visible slots. Pinned apps are never counted or trimmed; Vanilla keeps the stock list. The A09 lookup is cached and searches superclasses.
- Notifications: the button and unread badge are enforced on attach and visibility changes, including late Horizon re-creation, without polling or timers. Resource ids are resolved once per package.
- Clock: the status pill inset is re-applied on attach; the Library inset uses the configured inset instead of the pill's current translation.
- Transition: the exit scene receives both the dome patch and selected RGB. Wind, snowflakes and clouds remain independent.
- Pinning: excluded entries are removed individually; the pin list is never cleared and re-filled.
- Startup: the VrShell hook is installed once, before Application.onCreate.
- Regression coverage: dock recent limits, exit-scene tint and valid cloud-resource dispatch are tested in the Rust core.

## 1.5.12
- Restore the configurable recent-app limit (3–5) as a real persisted setting; apply it to A09's full queue before the Rust Dock planner.
- Keep pinning functional with package-exact filtering and mutable fallback snapshots; align the default pinned-app limit at 10.
- Make the Lightning Launcher visibility option affect pinned, recent, and adapter data consistently through the Rust package policy.
- Keep the unread notification badge hidden when Horizon recreates, reattaches, or changes the visibility of its views.
- Disable upper clouds in the verified 27,208-byte scene block by hiding all 18 cloud mesh transforms. This is separate from the three-dot dome; wind and snowflake groups remain independently controlled.
- Preserve the direct decoded-resource path for both entry and exit transition scenes, with independent effect switches and explicit Rust regression tests.

## 1.5.11
- Expanded Dock reads Horizon's full recent snapshot (A09, visible and overflow queues), accepts raw app records, removes pinned/duplicate packages and applies a real 3–5 recent-app limit setting before the Rust planner. Vanilla keeps the exact stock A0V order.
- Pin-store filtering now uses the app's actual package name and safely handles immutable snapshots without breaking pin/unpin callers.
- The unread badge is hidden on initial layout and when Horizon reattaches or changes the badge view.
- Upper-cloud disabling targets the verified dedicated 27,208-byte scene with all 18 cloud mesh transforms; it no longer confuses that scene with the separate three-dot transition dome. Snowflakes and wind remain independent particle-group options.
- Library placement is independent of click remapping: Expanded keeps Library last and preserves the clock-matched right inset/anchor with hqb_library_remap=0; tap, double-tap and long-press hooks are installed only when remapping is enabled.
- Negative Dock length proportionally compresses both side gaps from Auto to the zero-clearance clock boundary (up to 48 px total); positive values still add up to 200 px.
- Deduplicate repeated Dock policy and adapter-filter diagnostics without changing the diagnostic logging toggle.

## 1.5.10
- Expanded Dock: the Library tile no longer gets stuck against the last app after a Dock update. Its right-edge shift is a `translationX`, and RecyclerView's `DefaultItemAnimator` resets `translationX` to 0 when a move/change animation ends (the Library moves whenever the number of icons changes), while a re-bound or crossfaded holder arrives as a new view with translation 0; no layout pass follows, so nothing restored the shift. A per-Dock anchor now re-applies the shift to every Library-id child in an `OnPreDrawListener` (after animators tick, before the frame is drawn; frames are never cancelled), it follows the view across detach/attach, and it is released when the layout mode leaves Expanded. The geometry, centring, tap/double-tap/long-press handling and Vanilla mode are unchanged.
- Rust: layout tests for the Library anchor (right edge == panel - clock inset for every realistic Dock size, stable re-measurement, adding/removing icons, pre-layout fallback).

## 1.5.9
- Expanded Dock: centre the app row and pin Library to the right edge with the same inset as the clock (measured from the status pill translation). The strip takes the whole panel width, the app row is centred with `paddingLeft` and Library is translated inside the strip bounds; the geometry uses the measured strip extent, so it re-centres automatically when the number of icons changes. Vanilla mode is untouched.
- Restore Library long press opening the stock Library: `setLongClickable` plus a `performLongClick` hook launches it directly and marks the press so the following click is suppressed; `performClick` interception keeps single/double tap reliable when SystemUX replaces the listener; the remap switch is respected in every path.
- Raise the Library hold drift tolerance to 120 dp and stop `ACTION_CANCEL` from cancelling a pending hold (real ray movement is still handled by `ACTION_MOVE`).

## 1.5.8
- Replace the split Application.attach/onCreate startup hooks with the framework Instrumentation.callApplicationOnCreate dispatch point. It runs after Application.attach has established the real Context and does not depend on app overrides calling super.onCreate().
- Resolve target processes by package identity or exact package process name, including named subprocesses; log every delivered package callback before target filtering so LSPosed scope delivery is diagnosable.
- Keep Dock and transition initialization isolated per target process. No periodic Java lifecycle polling is introduced.

## 1.5.7
- Remove all runtime references to the unavailable Xposed AndroidAppHelper; capture the real SystemUX Application context from Application.attach and use it for dock settings.
- Cache the Lightning-in-dock preference with the other process settings; refresh the snapshot through the existing SystemUX lifecycle path.
- Fixes the Rust Dock filter failure caused by the compile-only AndroidAppHelper stub returning null and not existing in the host process.

## 1.5.6

- Close the native loader eventfd after the watcher exits and when thread creation fails. Serialize the rare JNI notifier write against shutdown so the descriptor is not leaked and cannot be reused while a notifier still writes to it.

## 1.5.5

- Remove the redundant Activity.onResume fallback hook. Android 14 dispatches resumed activities through Activity.performResume → Instrumentation.callActivityOnResume, so the Instrumentation hook already covers overrides that skip super.onResume(). This removes a second global lifecycle hook without reducing coverage.

## 1.5.4

- Cache the Library touch-slop threshold once per press instead of recalculating it and crossing JNI on every controller-ray move.
- Remove the unused Dock view-tag constant; preserve existing tap, double-tap, and long-press behavior.

## 1.5.3

- Reduce SystemUX UI-hook work: coalesce lifecycle applies and use a one-shot layout observer instead of re-running every feature on every global layout.
- Cache adaptive Dock geometry while its measured inputs are unchanged; remove the duplicate Rust JNI geometry calculation and redundant panel hierarchy scan.
- Cache dock settings for the SystemUX resume lifetime, refresh them on resume, avoid repeated failed ResizeIPC discovery on every layout, and log Dock counts only when they change.
- Reduce VrShell loader fallback wakeups with a slower adaptive backoff while preserving the bounded 60-second scan and event-driven wait.
- Limit native decode status logging to the first decode/candidate and first successful patch; retain in-memory counters and error reporting.

## 1.5.2

- Fix call-panel hiding against the actual `active_call_bar` resource in the target SystemUX build.
- Keep all module-owned Xposed/JNI bridge classes and names intact in release builds.
- Rename the call-dot setting to **Activity dot** (RU: **Точка активности**) and clarify that it hides the indicator during calls, screen recording, and other active states; keep the existing Settings.System key unchanged.

## 1.5.1

- Isolate each SystemUX feature application so a failing Library or Dock hook cannot prevent later Java hide hooks from running.
- Add a one-time Settings.System snapshot and per-feature success/failure markers for SystemUX.
- Add explicit SystemUX native-library load and Rust JNI smoke tests; report the native-load failure and stack trace instead of silently abandoning Dock hook installation.
- Add unconditional VrShell settings, native-library, JNI-call, and watcher-start markers; log JNI_OnLoad from the native library.
- Guard Library touch interception when the Rust core did not load, avoiding a secondary UnsatisfiedLinkError during touch events.

## 1.5.0

- Add a persisted Vanilla / Expanded Dock layout selector with Russian and English labels.
- Preserve Horizon's original Library position and Dock item order in Vanilla mode.
- In Expanded mode, centre pinned apps in the Dock, keep up to five recent apps and the divider to their right, and place Library at the far right; retain the clock at the left.
- Show the adjustable Dock-length slider only in Expanded mode; preserve pinned-app centring as the panel width changes.
- Restore the original Library view position and stock sizing when switching back to Vanilla.
- Add unconditional VrShell LSPosed load/attach markers and include them in copied diagnostics so missing injection is distinguishable from a native hook failure.
- Mark intentional VrShell/SystemUX restarts initiated by Apply in logcat.
- Expand transition diagnostics with watcher state, ELF table/relocation status, Zstandard decode counters, candidate resource length, and patch flags.

## 1.4.74

- Keep VrShell transition processing on the direct post-Zstandard decode path; remove the unused FBCLAY replacement, asset interception, and recompression implementation.
- Remove the bundled Zstandard build dependency; the hook calls the original VrShell decoder and edits only validated decoded buffers.
- Reduce decode-hook overhead by filtering unrelated resource sizes before entering Rust.
- Optimize Rust mesh recolouring to a single validated pass; apply entry, exit, and particle-scene edits in place after validating all target offsets, without temporary payload copies.
- Keep essential native hook status markers in logcat even when verbose diagnostics are disabled.

## 1.4.73

- Restore the proven in-memory FBCLAY asset interception path for VrShell transitions instead of patching arbitrary Zstandard decode results.
- Keep the entry scene, exit transition scene, both sky meshes, floor mesh, and particle edits tied to their verified FBCLAY block IDs and validated layouts.
- Recolour sky vertex RGB while preserving source alpha; do not require all source vertices to be opaque white.
- Keep #121214 as the default transition colour; the user's selected colour, including black, is applied consistently to the configured transition meshes.
- Keep essential native hook lifecycle/status markers in logcat when verbose diagnostics are disabled.
- Report VrShell hook status as process-local in settings diagnostics.

## 1.4.72

- Move transition mesh recolouring to the existing `libshell.so` Zstandard decode path; Rust validates the decoded MESH layout before changing vertex RGB.
- Apply entry-scene, transition-scene, and particle edits after the normal decode, without reading, rebuilding, recompressing, or replacing FBCLAY.
- Keep the existing AAsset replacement path available for legacy callers, but the current VrShell feature path uses only the direct decode hook.
- Add Rust tests for all three Quest 3S mesh layouts used by the direct hook.
- If the expected Zstandard import is absent on a firmware build, report hook installation failure and leave decoded buffers untouched.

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

