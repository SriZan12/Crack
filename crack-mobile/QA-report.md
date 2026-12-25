# Crack · Phase 06 QA report

**Ready for internal device testing. Hold the public beta.** The core joke, Dish, Dish back and creator-only ending work on the isolated server. The Android debug build targets a local backend. The iOS build, native device checks, release signing and a public HTTPS and WSS environment remain open.

## What passed

| Check | Result | Evidence |
|---|---|---|
| Django, PostgreSQL and Redis | **47 passed** | Database locks, idempotency, account recovery, authentication, permission checks, moderation, pagination, schema and socket replay. |
| Shared Kotlin and desktop | **18 passed** | Ten common tests, four live integration tests, three touch interaction tests and one Compose rendering test. |
| Android host | **12 passed** | Ten shared tests and two Robolectric activity tests on a simulated Android 15 framework. Registration validation, activity recreation and recovery navigation in a short landscape window were exercised. |
| Independent server smoke run | **Passed** | Three clients each saw seven ordered socket events. Two direct Dishes and three replies remained readable after the creator ended the Crack. |
| Android debug APK | **Verified** | Version 0.5.0, package `app.crack.mobile`, minimum API 26, target API 35, launcher, APK v2 signature and four-byte alignment. |
| Linux x64 executable JAR | **Verified** | The same 18 tests passed with the packaged application. The entry point, native Skia library, artwork and transport are present. |
| Apple project | **Static checks only** | Parsed the Xcode object references, files, build settings and property list. Checked the 1024 × 1024 icon. No Swift or Kotlin/Native build ran. |

The Android and desktop runs share ten Kotlin cases. Test counts by target overlap. The smoke scenario also overlaps the integration suite. The 17 screenshots are visual evidence from one rendering test.

## Defects and fixes

| Area | What a member would see | Fix and verification |
|---|---|---|
| Lost response after publication | A post that had already succeeded could appear empty on retry, even when someone had replied and the creator had closed it. | Load the existing first page before advancing the cursor. The retry test returns the original Crack, its Dish and the correct Ended tab. |
| Reconnection after closure | A long offline period could leave the client connected after it had already received the final event through REST. | Stop at the end event in both replay paths. A five-account test verifies that the collector exits, all 103 missed events arrive in order and the thread is readable. |
| Recovery request volume | Catching up on a busy branch could make a separate HTTP request for each missed Dish. | Group replay events and page through affected siblings in batches of up to 50. Verify the full set of 101 direct Dishes and reveal the nested comeback. |
| Unavailable thread | A writer could keep an active send button after a thread became inaccessible. | On a missing thread during recovery, lock the unsent text for copying and remove the unavailable item from the feed. A simulated network fallback exercises this path. |
| Discovery | “Show more cracks” could appear with no further results. A revoked session could be overlooked while loading avatars. | Check for a third candidate and return to sign-in if the session is lost. Mocked tests cover zero to five available items, repeat discovery and revocation. |
| Narrow screen with large text | The navigation split “My cracks” in the middle of a word. The filter arrow could disappear. | Give the primary action its own row when space runs out, reserve room for the arrow and separate reply actions. Reviewed at 320 dp and 135% text size. |

The two live recovery tests failed against the original client and passed after the fixes. The original 47 backend and 10 client tests passed before these changes. The backend source is unchanged.

## Android packaging and host simulation

Android lint initially found three missing subdomain settings in the debug network configuration. Cleartext exceptions now apply only to the named local hosts. The release manifest keeps cleartext disabled. Android 12 and newer devices exclude preferences from cloud backup and device transfer, so the encrypted session cannot move separately from its device key. The launcher bitmap uses an explicit density-independent resource directory.

The final APK includes network rules and a manifest-declared Compose resource provider. Legacy Android backups are explicitly disabled. The Android activity harness starts the manifest-declared Compose resource provider before launching the activity. Robolectric printed an invalid resource ID diagnostic during its successful run. The assertions passed. Actual Android startup, hardware-backed key storage and keyboard behavior still require a device or emulator.

## Conversation and concurrency

- A creator published a Crack, two other accounts posted Dishes and members replied to different branches. A guest received a permission error when trying to end the conversation. A creator could Dish back but could not post a direct Dish on their own Crack.
- Each of three live clients received positions 1 through 7. Reconnecting from position 4 delivered only positions 5 through 7. A fresh write after closure returned `crack_ended`. A retry of a previously accepted Dish returned the original row.
- A guest composing a reply during closure retained the text for copying. Submission was disabled and the server stored no extra Dish.
- In the larger scenario two overlapping requests using one key returned the same Dish. Four guests then sent 25 waves of four Dishes. The creator added a nested reply and ended the Crack. The returning reader resumed after revision 1 and reached revision 104 without a gap or duplicate.
- PostgreSQL tests forced each ordering of the reply and close race. They checked rollback, idempotency and a 110-level tree. Separate Kotlin tests exercised a 4,000-line chain, independent branch cursors, hidden parents, 64-bit identifiers, emoji limits and serialized session refresh.

## Local response times

| Client operation | Samples | Median | 95th percentile | Slowest |
|---|---|---|---|---|
| Post a Dish | 100 | 184.3 ms | 369.5 ms | 468.6 ms |
| Read the Crack | 30 | 61.9 ms | 102.8 ms | 247.5 ms |

The Kotlin client timed completed requests on loopback using a monotonic clock. Percentiles use nearest rank. Writes were four at a time on a single Crack. Reads were sequential requests for that Crack after the posts. Registration, retries, nested replies and the closing request were excluded. This is a local Gradle test sample with a shared four-CPU budget. During a second run using the packaged JAR while Android was compiling, the 95th percentile rose to 1,101.6 ms for posts and 239.1 ms for reads. The two runs demonstrate variability under shared load. Neither run can predict mobile latency, capacity, battery use or an uptime guarantee.

## UI coverage

The shared Compose renderer produced 17 PNGs with deterministic test data. The set includes light and dark modes, 320 and 390 dp phone widths, 844 × 390 dp landscape, an 800 × 1024 dp tablet and enlarged text. Some conversation captures use extra height to show the branches. The 17 Gradle images and the 17 packaged JAR images matched byte for byte. Press and release tests selected a direct Dish and a specific parent for Dish back, collapsed and reopened a branch, cancelled the end dialog, read a closed thread and checked that an empty Crack could not be submitted.

## Release checks still open

1. **Android hardware or emulator.** Install the debug APK with the local port bridge. Check the actual keyboard, focus, rotation, backgrounding, process death, sign-in persistence through the Keystore, TalkBack and a Wi-Fi interruption during a live conversation.
2. **iOS on macOS.** Compile the shared framework and Swift host. Exercise the simulator and a signed device, including safe areas, VoiceOver, Keychain storage and foreground recovery.
3. **Staging and distribution.** Configure a reachable HTTPS origin and WSS proxy. The Android and iOS release targets still use a deliberately invalid placeholder. Verify TLS, rate limits, reconnects, backups and monitoring with staging data. Supply signing identities outside the source tree before distributing a beta.
4. **Real network and scale.** Repeat the concurrent scenario on representative hardware, measure socket latency and exercise extended reconnects and higher traffic before setting a service target.

## Reproducing the checks

Use JDK 17, Gradle 8.11.1, Android SDK 35 and Build Tools 34.0.0. The Django run used Python 3.12, PostgreSQL 16 and Redis 7.4. The live tests ran on loopback in a temporary database with a separate Redis channel prefix. The test server was shut down and its disposable database removed. The regular development server remained ready. No public deployment or production data was used.

- In `crack-backend`, follow its README to start the database and Redis and load the development environment. Run `uv run --frozen pytest -q`. The Django system check, migration drift check, OpenAPI validation and comparison, Ruff checks and formatting also passed.
- In `crack-mobile`, run `./scripts/verify.sh ../crack-backend` for an isolated stack, the desktop suite, PNGs and a CSV with a timing summary. The live tests use 12 fresh accounts per run. For this QA pass, the same tests targeted a temporary database on a local PostgreSQL service through a dedicated Daphne process. A headless Linux host needs TrueType fonts and a writable cache for Skia.
- Run `./gradlew :composeApp:testDebugUnitTest :composeApp:lintDebug :composeApp:assembleDebug` for Android and `./gradlew :composeApp:packageUberJarForCurrentOS` for a local desktop package. Android lint reported 0 errors and three dependency or tool version notices. The pinned versions were retained.
- The packaged run used JUnit with the executable JAR, test classes and test libraries. The evidence archive includes sanitized JUnit XML, build checks, the smoke result and raw timing samples from both passing runs. The file timings.csv contains the Gradle run and distribution-timings.csv contains the packaged run.
