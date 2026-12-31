# Crack private staging · Phase 07

This stack is for a closed rehearsal on one host. Only the TLS proxy listens on the host, at **127.0.0.1:18443**. The IP address always means the computer making the request. A phone needs an ADB reverse mapping to a computer that can reach this exact instance. There is no public signup link or off-network API.

## Phase 08A upgrade

Keep existing signing keys, CA and database volume. Back up the database and .state before an upgrade. For a Phase 07 installation run ./stage up first from the checkout that owns the original .state. It adds a separate migration credential and runs the role upgrade. Follow the [hardening guide](../crack-backend/docs/hardening.md) for the checks and rollback plan.

The private proxy network uses 172.30.84.0/28. The edge uses .2 and the API uses .3. If this overlaps an existing network, change the subnet, both addresses and TRUSTED_PROXY_CIDRS together. The private staging stack deliberately permits signups only behind its loopback listener. Never expose this Compose file externally.

## Current private installation

The staging app has its own package ID `app.crack.mobile.staging`, label **Crack Stage** and staging signing key. A staging installation leaves the original debug app, session and storage alone. The APK trusts the staging CA only within this app. Never install a CA globally or disable TLS checks. A newly initialized stack generates a different certificate and signer, so rebuild the pair of APKs for that stack.

Run commands in this folder. The current instance is initialized already.

~~~sh
./stage status
./stage verify
./restore-check
~~~

The status command checks the container states and certificate-verified readiness. The verification command writes three fresh test accounts and one ended conversation, exercises reports, hides, profile edits and credential recovery, then signs out the remaining sessions. The restore drill streams a logical dump into a new temporary database and removes that temporary copy on exit. It checks counts, sequences, triggers, positions and privilege boundaries. Run it while idle so that concurrent writes do not change the comparison. This drill does not retain an off-site backup.

## Start a fresh private instance

Keep the three source directories together. Use a Linux or macOS shell with Docker Compose v2, Python 3.12, uv, curl, OpenSSL 3 and JDK 17 including keytool. The app build also uses Android SDK 35 and Build Tools 34.0.0.

~~~sh
cd crack-backend
uv sync --frozen
cd ../crack-staging
./stage init
./stage up
./stage status
./stage verify
~~~

Initialization fails if an identity already exists. Protect the entire `.state` directory and the database volume as private data. Keep the directory outside version control, archives, application images and shared logs. Keep a secure copy of the signing identity for future updates. The public Android resource directory contains one CA certificate. The proxy receives the server certificate and server key only. The CA key is never mounted in a container. The desktop trust store contains a public CA, no private key.

Staging uses its own Docker project, PostgreSQL volume, runtime role and Redis service. The API runs as an unprivileged user on a read-only container filesystem. Its runtime database role has no schema creation privilege. The migration job runs before the API starts. The default development Compose project can remain running. The edge proxy passes only the API, health probes and the conversation WebSocket route. It replaces forwarding headers, limits request bodies to 64 KiB and refuses public admin and schema routes. Rate limits suit a small local group sharing a proxy. Do not expose the stack on a public interface. The private Docker links use internal networking, without internal TLS.

## Build and exercise the app

~~~sh
cd ../crack-mobile
./gradlew -PcrackPrivateStage=true :composeApp:assembleStaging :composeApp:assembleStagingAndroidTest
CRACK_TEST_ORIGIN=https://127.0.0.1:18443 ./gradlew -PcrackPrivateStage=true :composeApp:testStagingUnitTest --rerun
~~~

To repeat the full desktop integration run, wait one minute after other registrations. The identity quota is 12 per minute and the complete run uses 12 new accounts. Signups use random names and passwords. Use a writable cache and TrueType fonts for headless Compose on Linux.

~~~sh
mkdir -p build/screens
CRACK_TEST_ORIGIN=https://127.0.0.1:18443 CRACK_SCREENSHOTS="$PWD/build/screens" CRACK_QA_TIMINGS="$PWD/build/stage-times.csv" ./gradlew -PcrackPrivateStage=true :composeApp:desktopTest --rerun
python3 scripts/timings.py build/stage-times.csv
~~~

The private Gradle property adds a distinct staging variant. Standard debug and release builds do not depend on staging secrets or trust this CA. Staging uses its own non-debuggable APK with an internal signing identity. Do not use the staging identity for store releases.

## Physical Android device

Use a dedicated test phone with USB debugging and a host that reaches the matching TLS proxy at 127.0.0.1:18443. A phone attached to a different computer cannot reach the Cloud instance merely by installing the APK. For local testing on a different computer, initialize the full source package on that computer and build its matching APKs. Alternatively use an already-authorized private port forward to the original staging host. If several phones are present, set ANDROID_SERIAL. The check command only inspects readiness.

~~~sh
cd ../crack-staging
./device check
./device test
~~~

The test command sets the port bridge, installs the matching application and instrumentation APKs, then runs the test. Begin signed out. It registers a new account, recreates the activity, posts a Crack, adds a Dish through a separate client, replies using the UI, ends the thread, checks read-only counts and signs out. It uses synthetic accounts only. Use `./device install` to install and launch just the application. A USB reconnect may require `adb reverse tcp:18443 tcp:18443` again. Remove only this mapping with `adb reverse --remove tcp:18443` when finished.

Verify keyboard behavior, persisted sign-in, rotation, TalkBack, background recovery and real network interruption on hardware. Capture only sanitized evidence. Avoid sharing login data or the one-time recovery code.

## Operations

- `./stage stop` stops the private stack while retaining its volume and identity. Run `./stage up` to rebuild or restart. On a Cloud wake, verify readiness again. Sleeping workspaces cannot serve devices.
- Check certificate expiry with `openssl x509 -in .state/tls/server.pem -noout -enddate`. Server certificates last 180 days. Renew under the existing CA before expiry and restart the edge service. Changing the CA requires rebuilding the client.
- Keep the CA private. Use a separate, encrypted backup process if the environment starts holding valued data. No automated retention schedule or off-site storage is provisioned here.
- Before any outside beta, choose a hosting and distribution target, configure a real domain and trusted HTTPS and WSS, test on devices, review quotas and moderation, and complete release signing. iOS requires a Mac and its own device validation.
