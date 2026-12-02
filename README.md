# Flow Morphe Patches (`vishwas09hmh`)

Morphe patch bundle for [Flow (`Flow-Tube/Flow`)](https://github.com/Flow-Tube/Flow) providing [MicroG-RE](https://github.com/MorpheApp/MicroG-RE) / GmsCore integration, side-by-side package cloning, and experimental MicroG-RE YouTube OAuth header injection.

## About

### Flow's GMS-Free Baseline

Upstream **Flow** (`v3.0.5`, `io.github.aedev.flow`) is **100% GMS-free by design**:
- It contains **no** Google Play Services, Firebase, Google Cast SDK (replaced by DLNA), or Google Sign-In dependencies.
- Streams and metadata use `NewPipeExtractor` and Flow's custom Ktor `InnerTube` client with local WebView PO tokens (`PoTokenGenerator`), while subscriptions, history, and playlists live locally in Room.
- As a result, a standard Morphe `GmsCoreSupport` rewrite of `com.google.android.gms` calls is unnecessary for running Flow.

### Included Patches

1. **`GmsCore support`** *(default: enabled)*
   - Adds `<queries>` visibility for MicroG-RE (`app.revanced.android.gms`, `org.microg.gms`, `com.mgoogle.android.gms`) and `REQUEST_DELETE_PACKAGES`.
   - Adds MicroG-RE spoofing `<meta-data>` (`app.revanced.android.gms.SPOOFED_PACKAGE_NAME`, `app.revanced.android.gms.SPOOFED_PACKAGE_SIGNATURE`, `app.revanced.MICROG_PACKAGE_NAME`).
   - Hooks `FlowApplication.onCreate()` and `MainActivity.onCreate(Bundle)` to verify official MicroG-RE installation (`app.revanced.android.gms`, SHA-256 `0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7`), conflicting MicroG packages, battery optimization exemption, and `content://app.revanced.android.gsf.gservices/prefix` background availability using safe `AlertDialog` prompts.
   - Option `packageName` (default `com.vishwas09hmh.flow`): installs side-by-side alongside upstream Flow by rewriting the manifest `package`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, and `.files`, `.auto.artwork`, `.androidx-startup` authorities (including inlined `content://io.github.aedev.flow.auto.artwork/art?u=` strings in DEX). Can be set to `io.github.aedev.flow` for an in-place install (with the patched signature).

2. **`MicroG-RE YouTube OAuth`** *(default: disabled, experimental, depends on `GmsCore support`)*
   - Prompts to link an Android `AccountManager` account (`app.revanced` or `com.google`) via `AccountManager.newChooseAccountIntent` / `getAuthToken` (`oauth2:https://www.googleapis.com/auth/youtube`), with an option to skip and stay anonymous.
   - Hooks `InnerTube.ytClient(...)` so login-capable InnerTube calls (`setLogin && client.loginSupported`) receive `Authorization: Bearer <token>`.
   - **Limitation:** Flow's local Room database has **no** YouTube cloud-sync engine or signed-in library UI; subscriptions, watch history, and playlists remain local on-device.

### How to use these patches

Click the button below, or manually add this repository URL to Morphe Manager: `https://github.com/vishwas09hmh/flow-morphe-patches`

<a href="https://morphe.software/add-source?github=vishwas09hmh/flow-morphe-patches">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

## Patches list

<!-- PATCHES_START -->
> **[v1.0.0-dev.1](https://github.com/vishwas09hmh/flow-morphe-patches/releases/tag/v1.0.0-dev.1)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`dev`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**2 patches** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**Flow**](PATCHES.md#flow-iogithubaedevflow) | 2 | `3.0.5` | [`io.github.aedev.flow`](https://play.google.com/store/apps/details?id=io.github.aedev.flow) |
<!-- PATCHES_END -->

### Building & Usage

- Build the `.mpp` bundle locally (requires JDK 21, Android SDK `platforms;android-36`, and GitHub Packages credentials `gpr.user`/`gpr.key` or `GITHUB_ACTOR`/`GITHUB_TOKEN` with `read:packages`):
  ```bash
  ./gradlew :patches:check :patches:buildAndroid --no-daemon
  ```
- Output bundle: `patches/build/libs/patches-<version>.mpp`
- Patch Flow with [Morphe Desktop](https://github.com/MorpheApp/morphe-desktop):
  ```bash
  java -jar morphe-desktop-2.5.0-all.jar patch \
    -p patches/build/libs/patches-1.0.0.mpp \
    --validate \
    -o flow-patched.apk \
    flow.apk
  ```
- To enable the experimental OAuth patch (or override `packageName`, keeping `-O` immediately after `-e "GmsCore support"`):
  ```bash
  java -jar morphe-desktop-2.5.0-all.jar patch \
    -p patches/build/libs/patches-1.0.0.mpp \
    -e "GmsCore support" \
    -OpackageName=com.vishwas09hmh.flow \
    -e "MicroG-RE YouTube OAuth" \
    --validate \
    -o flow-patched-oauth.apk \
    flow.apk
  ```
- Note: Do not pass `--verify-with-sdk` when patching upstream Flow `v3.0.5`—Morphe's `verifyClassHierarchy` aborts APK output on pre-existing desktop-JDK references inside Flow's bundled Rhino (`jdk.dynalink.*`) and Ktor (`com.sun.nio.file.SensitivityWatchEventModifier`) libraries.

## License

Flow Morphe Patches (`vishwas09hmh`) are licensed under the [GNU General Public License v3.0](LICENSE). See [NOTICE](NOTICE) for Morphe attribution and trademark terms.
