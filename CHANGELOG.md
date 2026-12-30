## 1.4.46

- Restore the proven 1.4.40 dock geometry: centre the app group and align the stock Library button independently at the right edge.
- Make the stock dock switch restore the exact original app-group and Library translations; expanded positioning no longer modifies recycled app item views.

## 1.4.45

- Stabilize expanded dock positioning when RecyclerView reuses app slots by restoring each detached slot's original translation.
- Centre app slots in the actual free area and compress inter-slot gaps when needed, preserving icon sizes and keeping the Library reservation separate.
- Log the measured slot width and usable width when the dock cannot physically fit all attached slots.

## 1.4.44

- Implement expanded dock positioning by centring individual app slots in the free area and moving the Library slot independently to the right edge.
- Keep the Library slot above neighboring app slots and restore original translations, z-order, and clipping settings in stock mode.

## 1.4.42

- Fix dock centring to use the available space between the clock/status control and Library.
- Restore original app and Library translations when stock dock appearance is enabled.
- Sync the stock dock appearance switch with its saved setting.

## 1.4.41

- Add a Dock setting to restore Horizon OS stock positioning; disable custom icon centring and right-edge Library alignment.
- Centre the dock app group and align Library to the right edge by default.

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

