# Commute for Android

This is a native Compose Multiplatform app for Android 8.0 and later. It uses the same Kotlin models, journey rules and Cloud Run service as the web board. No new GCP resources or RTT credentials are needed on the phone.

## Try the demo

Install Android Studio, JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. On a Mac with the default SDK location, run these commands from the repository root.

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew -p android :app:assembleDebug
"$ANDROID_HOME/platform-tools/adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
```

The install command needs an emulator or a connected phone with USB debugging enabled. You can also open the APK directly on a phone. Without a Firebase configuration the build creates **Commute Demo** (`uk.co.coxsim.traintimes.demo`). It uses illustrative journeys and saves changes locally. It can coexist with the live app.

## Enable the private live board

1. Run `./gradlew -p android :app:signingReport` and find the debug SHA-1 and SHA-256 fingerprints. Each development machine can have its own debug key.
2. In [Firebase project settings](https://console.firebase.google.com/project/traintimes-dev/settings/general), register an Android app with package **uk.co.coxsim.traintimes** and add the signing fingerprints. Use the existing Google provider under Authentication. The signed-in email must be on the server allowlist.
3. Download the updated `google-services.json` with the web OAuth client (client type 3) and save it as `android/app/google-services.json`. Git ignores this file. Keep service account keys, signing keys and RTT credentials out of the app.
4. Repeat the build and install commands. Open **Commute** on a device with Google Play services, sign in and check that a saved route from the web app appears. Verify a settings change in the web app after reloading it.

The build uses the existing service at `https://commute-2v3nnmcvga-nw.a.run.app`. The endpoint is in `app/src/androidMain/kotlin/AndroidData.kt`. Firebase ID tokens accompany API calls. Sign-out clears the account cache. Live preference changes need connectivity.

## Checks

Run `./gradlew :shared:jvmTest :server:test` with JDK 21 from the repository root. The web and server builds do not need the Android SDK.

On a phone, check Now, Tomorrow AM and Tomorrow PM, reverse the route, enable connections and expand a train. Save a route and a station, then switch the theme. For offline testing, load a live board, enable airplane mode and refresh. Look for a cached warning and check that past departures disappear. The device honours server expiry (at most 24 hours) and the board window. A denied request cannot use the offline fallback. Restore connectivity and refresh to see current data.
