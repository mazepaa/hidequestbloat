# Pathway colour build validation

This branch is a build-only validation of the current `main` implementation of the VrShell pathway hook using the repository GitHub Actions workflow.

- The Android app's existing LSPosed native hook in `app/src/main/cpp/vrshell_pathway.cpp` is compiled by the normal Gradle/CMake build.
- The workflow is expected to produce a signed APK artifact using the repository's configured release-signing secrets.
- This branch is not a release and must not be tagged or published.
- No system APK is modified by this build; the APK is the HideQuestBloat controller/module app.
- This does not claim that a standalone Zygisk module has been implemented. The separate `asset_shadow` source core is only a host-side prototype and is not an installable module.
