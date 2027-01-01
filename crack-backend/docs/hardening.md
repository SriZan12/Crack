# Phase 08A | Backend production hardening

This phase prepares the existing Django, PostgreSQL, Redis and Daphne stack for a restricted pilot. It keeps local development and private QA usable. No public environment, cloud resources, mobile URLs or delivery pipelines are created here.

[Phase 08B](../../crack-deploy/) adds required environment identities and moves the shared database role script into the backend. Use those profiles when applying the controls below.

## Configuration changes

- The [local development instructions](../README.md#start-locally) still use DJANGO_DEBUG=1. This enables local registration, admin, schema and API docs. Keep it on a trusted machine.
- Outside debug the process requires DJANGO_SECRET_KEY, exact DJANGO_ALLOWED_HOSTS, DATABASE_URL, REDIS_URL and CHANNEL_PREFIX. Use a unique, high-entropy secret with at least 50 characters. Never use sample credentials. Boolean settings accept 0 or 1.
- For external hostnames use authenticated PostgreSQL with sslmode=verify-full and a trusted server CA. Use authenticated rediss:// with server certificate and hostname verification. The loopback-host exception is for private Compose, where the data links are internal and unencrypted. Do not rewrite public hosts to localhost to bypass those checks.
- Registration is closed outside debug unless REGISTRATION_CIDRS includes the verified client address. Unrestricted /0 networks are rejected for external hosts. Use a dedicated enrollment network with individual access controls, such as an authenticated operator tunnel. Do not allowlist a shared carrier address. Use the original registration API through that path. Remove the enrollment range and restart to close registration. Other clients receive HTTP 403 with code registration_closed. Login, recovery and refresh remain available. This policy controls network access, not individual invitation codes.
- The private staging stack explicitly allows signup through the existing loopback listener for phone QA. It is unsafe to republish that listener. Debug and private staging accounts are separate.
- The non-debug API does not route admin, Swagger or schema requests. Before external moderation, provide a private staff service with MFA and separately scoped database access. Keep browser CORS closed. The native socket requires a bearer header and rejects Origin headers.
- Leave HSTS_SUBDOMAINS and HSTS_PRELOAD disabled until all subdomains and domain ownership have been reviewed. Django deployment warnings security.W005 and security.W021 should stay visible during this period. The API already sends a one-year HSTS policy over HTTPS.

## Trust one TLS proxy

1. Keep Daphne on a private interface. Block external access to port 8000, PostgreSQL and Redis. Terminate TLS at the edge, validate the API Host and permit only the required routes.
2. Use TRUST_TLS_PROXY=1 with TRUSTED_PROXY_CIDRS restricted to the immediate edge address. The [staging example](../../crack-staging/compose.yaml) also trusts an in-container loopback health probe. Keep Daphne proxy parsing disabled. A new ingress hop requires a new trust review.
3. Replace forwarding headers with a single X-Forwarded-Proto value of https and one X-Forwarded-For IP address from the verified network peer. Preserve Host, Authorization, Connection and Upgrade. Reject direct or ambiguous requests. Django normalizes the validated address into REMOTE_ADDR. DRF therefore keeps NUM_PROXIES at zero. A second parsing step could reintroduce spoofing.
4. Apply a 64 KiB body limit before Daphne, including streamed bodies. The runtime image bounds incoming WebSocket frames and messages to 64 KiB and sends keepalives. Apply request, handshake and connection limits at the edge. The staging values are initial QA settings. DRF counters are per process. Add shared counters before increasing worker count.
5. Verify traffic from two isolated test clients. A throttled source must not block the other. Include a forged client forwarding header and a rejected direct connection. Never use the public registration endpoint for load or smoke tests.

Request logs contain a generated ID, method, route template, status and duration. The non-debug Django and Daphne error formatters exclude raw exception messages and request data. Keep access logs disabled and check upstream telemetry for secrets. Use separate retention and incident policies for each environment.

## Database and upgrade

Use a dedicated database. A bootstrap owner provisions logins. The non-superuser crack_migrator owns the schema objects. The API receives only crack_app credentials. Use a separate, private database role for administrative work.

The [role bootstrap](../scripts/db-init.sh) handles new and Phase 07 staging databases. It transfers existing Django tables and trigger functions within the dedicated database. The [grant policy](../config/runtime-grants.sql) is applied by the migration owner in one transaction after migrations. The policy revokes broad table and sequence permissions in the public schema. Never run it on a shared database. Review grants when adding fields, tables or sequences. Device deletion is required for password-change revocation. Conversation triggers need update rights on counters.

For an existing private staging installation, use the checkout containing the original .state and the correct Compose project. Schedule a quiet period. Preserve an encrypted backup of the database and identity first. Check for a subnet conflict with 172.30.84.0/28. Phase 08A adds a migration credential on first upgrade. Keep this stack on loopback.

~~~sh
cd crack-staging
./stage up
./stage verify
./restore-check
~~~

The first command runs role provisioning, migration, grants and readiness checks. The second creates synthetic users and an ended thread, exercises live replay and validates account and safety operations. The third restores a temporary copy, checks counts, positions, sequences, four triggers and privilege boundaries, then removes that copy. It does not create an off-site backup.

For a future dedicated release job, run these in sequence with the migration login after provisioning roles. Never give the application login the migration password.

~~~sh
python manage.py check --deploy
python manage.py migrate --noinput
python manage.py grant_runtime
~~~

If a check fails, stop promotion. Inspect the failing job while preserving the database and .state. The old API saves entire user records and may fail under the narrower column grants. For a full rollback, pause writes and restore the previous database and role policy to an isolated target with the matching application revision. Check the restore before switching. Do not restore broad permissions to a running API or discard a populated volume.

## Verification and remaining release gates

Use the [backend test procedure](../README.md#test-and-develop) on a disposable database and Redis instance. Compare the generated OpenAPI file to the checked-in contract. The production dependency audit can be repeated with the following command.

~~~sh
uvx pip-audit --require-hashes --disable-pip -r requirements.txt
~~~

Review the locked packages, image digests and vendor notices regularly. Updating the pinned container digest requires rebuilding and testing each CPU architecture. The Python advisory scan does not cover operating-system packages or prove the absence of vulnerabilities.

Before external access, complete environment separation, controlled CI releases, image scanning, private management access, domain and certificate automation, retained encrypted backups, a timed recovery exercise, monitoring, session cleanup scheduling and a moderation plan. Verify the actual mobile network path and Arm deployment separately. See [operations](operations.md).

## Phase 08A verification record

Checks were performed on Linux x86-64 with Python 3.12.14 and disposable PostgreSQL 16 and Redis 7.4 services. The test projects used separate loopback ports, certificates and volumes alongside the existing private stack.

| Check | Observation |
|---|---|
| Regression suite | 48 tests on main before changes. All 78 passed after hardening, including settings validation, enrollment, HTTP and WebSocket proxy trust, throttling and log redaction. |
| Runtime dependencies | The original DRF 3.17.2 pin triggered three pip-audit advisories. The updated 3.18.3 pin, lockfile and hashed requirements passed the runtime audit. |
| API and schema | Django checks, migration drift detection, OpenAPI validation, Ruff and formatting passed. Generated OpenAPI was byte-identical to the committed contract. |
| Local Compose | Three users and three live sockets received seven ordered events each. History stayed readable after closure. |
| Upgrade and clean installation | The previous broad grant model and nine seeded Cracks were rehearsed on an isolated copy. All application tables and sequences moved to the migration owner. A separate empty database passed fresh migrations and role setup. |
| Proxy and live sessions | One early WebSocket handshake ended before an HTTP reply. The cause was not established. Two subsequent runs against the upgraded database and two against the fresh install passed, including reconnect, closure, reporting, profile edits and revocation. Repeat on the target hardware before beta. |
| Rate limiting | Through Nginx, twelve invalid form submissions from a synthetic client reached validation. Its thirteenth returned 429 despite changing the inbound forwarding header. A second source still reached validation. |
| Recovery | Both temporary database restores passed. While Redis was stopped, liveness returned 200 and readiness returned 503. Readiness returned 200 after Redis restarted. |

No cloud account, live user data or physical device was used. The temporary logical restore does not measure point-in-time recovery, unattended backup retention or a production recovery objective.
