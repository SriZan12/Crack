# Phase 05 verification

**10 tests passed, 0 skipped, 0 failures.** Gradle built the Android debug APK and the Linux x64 executable JAR. The suite also passed against the packaged JAR with only the test classes and their test dependencies on the classpath.

- The Android SDK verified the APK v2 signature, 4-byte alignment, launcher activity and package **app.crack.mobile**. The APK reports version 0.5.0, minimum API 26 and target API 35. It uses a development signing key.
- The Linux archive contains the application entry point, native Skia library, Ktor transport and artwork. Rendering ran headlessly. No desktop window was opened.
- The render pass produced 13 screens. I reviewed the light and dark themes and corrected the dark wordmark and placement of the reply menus. The initial render needed a writable font and native library cache.

## What ran

The JVM test suite compiled and ran the shared production Kotlin code on Linux using JDK 17, Gradle 8.11.1 and the reviewed Phase 04 API. The live tests used a temporary PostgreSQL database and a separate Redis channel prefix. Each run created five test accounts without writing sample data to the existing development database.

| Test | Evidence |
|---|---|
| Text validation and retry identity | Emoji count as single code points. Whitespace-only lines, 501 characters and closed drafts are rejected. A changed payload gets a fresh UUID and a whitespace-only edit keeps it. |
| Tree integrity | Independent branch cursors and expansion, duplicate row replacement, a 4,000-line chain, cross-thread rejection and redacted parents with readable children are covered. |
| Authentication | Mocked concurrent access expiry produces one token refresh. The recovery code stays out of the persisted session. The test covers logout, 64-bit IDs and rejection of remote cleartext API origins. |
| Three-account API run | Three separate Kotlin clients joined a real thread. The creator and two guests exchanged two direct Dishes and three nested replies. Clients tested retries, independent siblings, hiding and restoring a line, and permission errors. All three received positions 1–7 in order. A fresh subscription from 4 replayed positions 5–7. |
| Closure | A late reply returned crack_ended. An identical retry of a previously accepted reply returned the original row. The closed Crack left open discovery and appeared in the creator’s ended history. |
| Draft race | A guest began a reply and the creator ended the conversation elsewhere. The controller retained the guest's unsent text for copying and prevented submission. The server still had zero Dishes. |
| Rendering | Desktop Compose rendered deterministic fixtures at 320 and 390 dp with a 2× density, including the two palettes, confirmation, reply and read-only states. Tall thread images expose nested content for inspection. The fixtures live in the test sources only. |

## Scope and remaining checks

- Screens are renders of the shared Compose implementation using local TrueType fonts. The Linux host required a writable Skia cache and a TrueType font configuration. Platform typography and safe-area behavior can differ. Test an actual soft keyboard, accessibility services and device rotation on Android and iOS.
- The Android debug build needs a reachable Phase 04 API. The default assumes ADB reverse on port 8000. The build environment has no hardware-accelerated Android emulator or attached phone.
- The Xcode project structure, file references and Info.plist were parsed on Linux. A Mac is needed to compile the Apple framework, test Swift interoperability, Keychain, WSS and lifecycle transitions, and sign the app. No iOS binary is included.
- Live integration used local HTTP and WS. Production HTTPS, WSS, proxy behavior, app signing and store review remain release checks. Never expose the backend's debug configuration publicly.
- Tests cover representative flows and logical tree depth. They do not establish throughput, battery usage, offline durability or high-volume socket recovery on a mobile network.
