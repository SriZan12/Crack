# Crack · Mobile

See the [Phase 07 staging guide](../crack-staging/README.md) for the isolated HTTPS backend, dedicated Android package and device tests. The [Phase 08B guide](../crack-deploy/) explains the separate app identities and how to test with a backend on a second laptop.

One joke, many Dishes, one shared ending. The Android and iOS hosts share Compose screens and Kotlin networking with a JVM desktop development client. Use the [build prompt](PHASE-05.md) for scope and the [Phase 06 QA report](QA-report.md) for current test coverage and release gaps. The [Phase 05 baseline](VERIFICATION.md) is preserved for comparison.

See the [mobile architecture guide](docs/architecture.md) for module boundaries, feature ownership and testing. See the [design review and screen comparisons](docs/conversation-design.md) for the discovery, Dish back and writing interactions.

## Start the API

Use the backend from this branch in a sibling folder named crack-backend. You need Docker Compose v2. In a fresh backend directory, copy .env.example to .env once. Leave an existing .env in place.

~~~sh
cd ../crack-backend
test -f .env || cp .env.example .env
docker compose up -d --build --wait
docker compose exec api python manage.py seed_demo
curl -fsS http://127.0.0.1:8000/health/ready/
cd ../crack-mobile
~~~

The demo command is optional and development-only. It adds sample conversations. Register your own username, select a face, choose a password and save the recovery code privately. A second account on another client can Dish on your Crack. A creator can only reply to existing Dishes in their own thread.

## Android

Use JDK 17, Android SDK 35, Build Tools 34.0.0 and an Android 8.0 or newer emulator or device. Set ANDROID_HOME or configure the Android SDK in Android Studio. Gradle downloads the pinned dependencies on first build.

~~~sh
./gradlew :composeApp:assembleDebug
adb reverse tcp:8000 tcp:8000
adb install -r composeApp/build/outputs/apk/debug/composeApp-debug.apk
~~~

The debug app connects to http://127.0.0.1:8000 through the ADB bridge. Repeat the reverse command after a device reconnects. For a different local API port, change the **second** port of the bridge command. If you prefer an emulator gateway, build with **-PcrackDebugOrigin=http://10.0.2.2:8000** and include 10.0.2.2 in the backend's DJANGO_ALLOWED_HOSTS. Debug cleartext access is limited to local development hosts.

## iOS

Use a Mac with JDK 17 and Xcode 16 or newer. Open **iosApp/iosApp.xcodeproj** and run the Crack target on an iOS 16 or newer simulator. The Xcode build phase invokes the Gradle wrapper to build the shared framework. Xcode needs access to JDK 17. Debug uses the app ID **app.crack.mobile.dev** and http://localhost:8000 on the Mac simulator. The release target uses **app.crack.mobile** and requires a signing team and a reviewed HTTPS host in **CRACK_PROD_ORIGIN**. Local debug networking is available only in the debug plist.

## Desktop

~~~sh
./gradlew :composeApp:run
~~~

Use a graphical session. The default server is http://127.0.0.1:8000. Use CRACK_ORIGIN only for a supported local DEV address or the private QA endpoint. The desktop target retains credentials in memory only and signs out locally on process exit. Explicit Sign out also revokes the session on the server.

## Verification

~~~sh
./gradlew :domain:desktopTest :data:desktopTest :presentation:desktopTest :composeApp:desktopTest
CRACK_SCREENSHOTS="$PWD/build/screens" ./gradlew :composeApp:desktopTest --tests '*RenderTest*' --rerun-tasks
~~~

Run **./scripts/verify.sh ../crack-backend** to build an isolated temporary stack, run the entire desktop suite, save PNGs under build/screens and write local request timings to build/timings.csv. The script uses Bash, tar, Docker Compose and Python 3. It removes its own disposable stack and volume on exit. The default ports are 18051, 55451 and 56351.

To use a test server you already started, run the command below with its origin. The full live suite registers twelve new accounts and leaves ended conversations in that database. These tests run only with a local test origin. Start a fresh isolated stack or allow the previous registrations to expire from the API’s one-minute rate limit before rerunning. No production credentials are required.

~~~sh
CRACK_TEST_ORIGIN=http://127.0.0.1:18051 ./gradlew :composeApp:desktopTest --tests '*BackendTest*' --tests '*StateTest*' --tests '*RecoveryTest*' --rerun
~~~

### Android host checks

~~~sh
./gradlew :domain:testDebugUnitTest :data:testDebugUnitTest :presentation:testDebugUnitTest
./gradlew :composeApp:testDebugUnitTest :composeApp:lintDebug :composeApp:assembleDebug
~~~

Android unit tests use Robolectric with Android 15. The first run needs access to Google Maven and Maven Central to download libraries and the simulated Android framework. These tests do not require ADB. Device sign-off still requires a device or emulator.

## Project map

| Module | Responsibility |
|---|---|
| `:domain` | Plain Kotlin models, business rules, use cases, conversation sync and repository contracts |
| `:data` | Ktor HTTP and WebSocket transports, DTO mapping, session refresh and repository implementations |
| `:presentation` | AndroidX ViewModels, actions, read-only UI state and screen transitions shared across platforms |
| `:composeApp` | Compose feature screens, theme, Koin wiring, credential adapters, platform hosts and integration tests |
| `iosApp/` | Native Xcode host and Keychain implementation |

## Deployment boundaries

- Release builds require an explicit HTTPS origin. Supply **-PcrackOrigin** on Android and **CRACK_PROD_ORIGIN** in Xcode. The deployment owner must verify the hostname. Use lowercase, with no path, slash, credentials or port.
- Debug installs as **Crack DEV** with its own app ID and storage. Sessions are tied to the exact API origin. Sign in again after changing the host or upgrading from an unscoped session. Save your recovery code before removing any old installation.
- Provide signing identities outside source control. The source contains no production URL, private keys, account credentials or backend data.
- Android uses a Keystore key and encrypted local preferences. iOS stores the session in the device-only Keychain. Recovery codes are shown once. Sign-in is required after an ambiguous refresh response. On a network failure during logout, local credentials are erased and the server session may persist until expiry.
- The composer keeps unsent text and the retry key in memory. Editing a trimmed payload creates a fresh UUID. Leaving with unsent text prompts for confirmation. A conversation that closes during composition offers a copy action. Terminating the app discards the draft. There is no background posting queue.
- Comic Strip Home shows up to ten open Cracks per shuffle. Public history and discovery include one visible direct Dish per Crack when available. An older API without the previews field falls back to two preview requests per batch. Rebuild the API and rerun the optional demo seed to see the full set on an existing installation.
- Tap a setup to read the whole exchange or a comeback to Dish back. Hide Dishes covers the answers on Home. Reveal uncovers one and Show Dishes restores them all. The display preference lasts until sign-out or app restart and is independent of moderation.
