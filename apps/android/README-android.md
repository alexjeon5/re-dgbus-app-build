# re-dgbus Android (`:androidApp`)

Jetpack Compose Android client for re-dgbus (`net.hanggok.dgbus.android`, minSdk 26, compileSdk/targetSdk 36).

## Local build (Docker wrapper)

Host builds run inside the prebuilt Gradle/Android SDK Docker container under a host-wide `flock`:

```bash
/root/gitproj/re-dgbus-dev/_app/android-gradle.sh :androidApp:assembleDebug :androidApp:testDebugUnitTest
```

- Can be run from any working directory.
- Uses `-Pandroid.aapt2FromMavenOverride=/usr/local/bin/x86/aapt2` (arm64 host) and caches Gradle/SDK in Docker volumes (`app-gradle-cache`, `app-android-sdk`).
- Debug APK output: `apps/android/build/outputs/apk/debug/*.apk`.
- Standalone Gradle settings live in `apps/android/standalone/` until the root `apps/settings.gradle.kts` lands.

## Naver Maps Client ID

Provide a Naver Maps client ID via either a Gradle property or an environment variable:

```bash
# Environment variable (read by android-gradle.sh and GitHub Actions)
NAVER_MAP_CLIENT_ID=your_client_id /root/gitproj/re-dgbus-dev/_app/android-gradle.sh :androidApp:assembleDebug

# Or Gradle property
/root/gitproj/re-dgbus-dev/_app/android-gradle.sh -PnaverClientId=your_client_id :androidApp:assembleDebug
```

When `NAVER_MAP_CLIENT_ID` is empty (or SDK auth fails), `NaverMapView` renders a token-colored fallback view listing current markers instead of crashing.

## Switching from the debug fake to `:shared`

Until the KMP `:shared` module is merged, debug builds compile against a local stand-in in `apps/android/src/debug/kotlin/net/hanggok/dgbus/fake/` (same package `net.hanggok.dgbus`, so UI imports remain unchanged).

To switch to the real `:shared` module:

1. In `apps/android/build.gradle.kts`, add `implementation(project(":shared"))`.
2. Delete `apps/android/src/debug/kotlin/net/hanggok/dgbus/fake/`.
3. Verify `PlatformDeps(context)` construction in `DgbusApp.kt` matches the `:shared` Android `actual class PlatformDeps`.
4. Replace the hand-copied design tokens in `ui/Tokens.kt` with `apps/design/generated/Tokens.kt` once generated.
5. Remove `apps/android/standalone/` once `apps/settings.gradle.kts` includes both `:shared` and `:androidApp`.

## What is faked in debug builds

- **Nearby & map data**: Sample Daegu / Gyeongsan / Yeongcheon stops (6+ around Daegu center `35.8714, 128.6014`) and buses (12+ across all three regions, including an express route).
- **Route detail**: Route `"649"` with 15+ stops, branch chips, and 3 vehicles whose positions drift every second while started.
- **Stop arrivals & favorites**: Sample arrival rows per stop and 2 seeded favorite stops (also read by the Glance home-screen widget).
- **Search**: Case-insensitive substring filtering over the sample stops and routes.
- **Connection & auth**: `connection` stays `ConnectionState.Live`; `auth.state` defaults to `AuthState.NotRequired`; `AuthManager.loginUrl()` returns `https://test.hanggok.net/login` and `completeLogin(callbackUrl)` succeeds immediately. Real Cloudflare Access callbacks arrive via the `dgbus://auth` deep link handled in `MainActivity`.

## Glass

Glass surfaces (`GlassPanel` and `Modifier.glass`) use a near-opaque translucent surface (alpha 0.90–0.96 across all API levels); true backdrop blur is not available over the map.
