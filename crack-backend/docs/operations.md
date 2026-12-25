# Operations and release checklist

## Environments

Python 3.12, Django 5.2 LTS, Django REST Framework 3.17, psycopg 3, Channels 4, Daphne 4, PostgreSQL 16 and Redis 7.4 are the tested baseline. The LTS framework supports the selected Python release and offers ASGI, migrations and row locking. PostgreSQL-specific constraints and triggers are part of the schema. SQLite is unsupported. Redis is used for Channels. Use the lockfile for exact application versions and refresh security patches regularly.

| Setting | Meaning |
|---|---|
| DJANGO_DEBUG | Set 1 only in local development. It enables the sample-data command and verbose errors. |
| DJANGO_SECRET_KEY | Inject a randomly generated secret of at least 50 characters in non-debug environments. Store it in the deployment's secret manager. |
| DJANGO_ALLOWED_HOSTS | Comma-separated exact API domains. Match the Host on WebSocket upgrades. |
| DATABASE_URL | Preferred deployment connection string. Use PostgreSQL with certificate verification. |
| POSTGRES_HOST, POSTGRES_PORT, POSTGRES_PASSWORD | Local fallback with database and role named crack. |
| REDIS_URL, CHANNEL_PREFIX | Use private Redis with ACLs and TLS. Give each environment a separate instance and prefix. |
| TRUST_TLS_PROXY | Set 1 only behind a trusted proxy which strips and sets X-Forwarded-Proto. Block direct backend access. |
| HSTS_SUBDOMAINS, HSTS_PRELOAD | Enable only after confirming HTTPS coverage and domain ownership. These are domain-wide commitments. |
| API_PORT, PG_HOST_PORT, REDIS_HOST_PORT | Optional Compose host port overrides. Defaults are 8000, 55432 and 56379. For host-run tests also update POSTGRES_PORT and REDIS_URL. |

The checked-in Compose file targets local development. The packaged Daphne server omits the WebSocket scheme in its ASGI scope. In production, terminate WSS at a private, trusted reverse proxy. Set TRUST_TLS_PROXY=1 and have the proxy replace X-Forwarded-Proto with a single https value for secure requests and upgrades. Restrict backend connections to that proxy. Other ASGI servers can report a direct wss scheme. Insecure or unverified upgrades are refused when SSL redirection is enabled. Do not expose its database, Redis, debug settings or sample credentials to the internet. A build host that trusts a private CA can pass its public CA bundle to BuildKit without baking it into the image. For example, use **docker build --target deps --secret id=build_ca,src=/etc/ssl/certs/ca-certificates.crt .** on Linux, followed by the usual Compose build with the same builder. Keep TLS and package hash checks enabled.

## Deployment

1. Build an immutable application image, scan it and record its digest. Use a private registry and patch the underlying Python and infrastructure images. Run Django checks with production settings.
2. Put PostgreSQL on private storage with encrypted backups and continuous WAL archiving. Separate the migration owner from the least-privileged runtime role. Permit necessary DML and sequence use, deny schema and trigger changes. Use bounded database connection pools.
3. Run **python manage.py migrate --noinput** once as a release job. Use compatible expand-and-contract migrations for rolling deployments. Test restoring a backup to a separate database before shipping an irreversible change.
4. Run the image's ASGI command as an unprivileged user. Route HTTPS and WSS through a proxy that validates hosts, enforces TLS, supports upgrades, limits body and frame sizes, and imposes connection and request quotas. Use authenticated access to internal management surfaces. Configure TLS-aware health probes.
5. Keep the Django staff admin private behind MFA. Grant report reviewers only the required permissions. They can inspect text and mark reports reviewed. Define an escalation and lawful takedown process before a public launch. Routine message changes are blocked, including by database triggers. A legal erasure workflow will require an explicit reviewed maintenance design.
6. Run **python manage.py prune_sessions** and **python manage.py clearsessions** daily from the platform scheduler. Protect recovery codes like credentials. Redact request bodies, authorization headers, tokens and user text.
7. Drain WebSocket connections when rolling out. Clients reconnect and replay. Roll back the image only while the schema remains compatible.

### Upgrading an existing Phase 04 environment

Apply **accounts.0002_revoke_devices** with the other migrations. Its PostgreSQL trigger needs permission to delete device rows at runtime. It takes effect on subsequent changes and leaves existing credentials in place at install time. For accounts that had a security-related reset or deactivation before this upgrade, review prior events and revoke any affected sessions explicitly. Reversing the migration removes enforcement and cannot restore revoked tokens.

Use the Django admin password form or the recovery service for resets. Direct bulk writes to the password column bypass the model's recovery-code handling. A staff password reset or disabling password login clears the saved recovery code. Staff have no way to retrieve an old code. The self-service recovery endpoint issues a replacement. Automatic Django hash upgrades preserve the code and revoke existing device sessions. Deactivation revokes devices and blocks use of the recovery code while inactive. Reactivation requires fresh credentials.

The current DRF throttles use process-local memory. Each application process limits authenticated traffic to 180 requests/minute and unsafe writes to 30/minute. Anonymous credential operations share 12/minute per source IP, with a separate refresh quota of 60/minute. Django ignores untrusted forwarding headers. A reverse proxy can make several users share a source IP. Configure trusted source address handling and a shared edge quota before scaling. Include signup, password attempts, report bursts and socket upgrades. Keep the application body limit at 64 KiB and enforce this limit at ingress, including chunked requests.

## Monitoring and incidents

- **GET /health/live/** checks the request process. **GET /health/ready/** checks the migrated root table and Redis. Both are unauthenticated and reveal no credentials. During Redis loss the readiness check fails even though PostgreSQL writes can still commit. Route HTTP and live traffic separately if degraded HTTP availability is required.
- Application request logs contain a generated request ID, route template, HTTP method, status and duration. Scrape request latency, failure and throttle rates. Alert on notification_failed, abnormal socket closures, sustained row-lock waits, query timeouts, full pools, storage growth, backup failures and overdue reports. Do not use user IDs or text as metric labels.
- After Redis loss, restore the channel layer and let clients resynchronize from durable positions. Redis stores no history. On database loss pause writes, restore to a separate instance, check counts, sequences, visibility and the last known event positions, then redirect traffic. Rebase stale clients from a fresh root if a restored revision is behind a saved cursor.
- After credential compromise, revoke affected device rows, reset credentials and review staff access. Revisit long-term retention, backups, incident response, content safety and access logging with the operator before public release.
