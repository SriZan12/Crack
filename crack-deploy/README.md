# Phase 08B | Environment isolation

See [Phase 08C delivery and recovery](RELEASES.md) before using the release template. Its service images must now come from a verified candidate.

Crack uses two trust boundaries. DEV includes local development and a private QA profile with synthetic data. PROD is a separate host definition for a restricted pilot. The release template binds only to loopback. This change needs no cloud account and creates no public endpoint.

| Boundary | Local DEV | Private QA in DEV | PROD rehearsal or pilot |
| --- | --- | --- | --- |
| Compose project | `crack`, existing volume kept | `crack-private` | `crack-prod` on a dedicated host |
| Client origin | `http://127.0.0.1:8000` | `https://127.0.0.1:18443` | `https://` plus the approved public DNS name, default port 443 |
| Server identity | `dev` with debug | `qa` without debug | `prod` without debug |
| Postgres | `db/crack`, `crack_pgdata` | `db/crack`, `crack-private_pgdata` | `prod-db/crack_prod`, `crack-prod_prod_pgdata` |
| Redis and channel prefix | `redis`, `crack_dev` | private `redis`, `private_stage7` | TLS-only `prod-redis`, `crack_prod` |
| Settings | `crack-backend/.env`, selected fields only | `crack-staging/.state` | Dedicated private directory outside Git |
| Sign-up | Local testing | Loopback QA | Closed by default |
| App ID | `app.crack.mobile.dev` | `app.crack.mobile.staging` on Android | `app.crack.mobile` |

These are independent networks, stores and credentials. Never copy a production database, secret, release signing key or backup into DEV. The same schema and reviewed image may be used in both environments. Never overlay one environment's Compose file onto another. Anyone with Docker administrator access can read container environment variables and mount volumes. A shared Docker daemon is suitable only for a disposable synthetic rehearsal.

## Run DEV and private QA

1. Follow [local setup](../crack-backend/README.md#start-locally). Existing debug env files still work. Local Compose fixes the profile, database service, Redis URL and channel prefix. For host-run Python, set `CRACK_ENV=dev` and `DJANGO_DEBUG=1` with the local ports. Run pytest only against DEV.
2. Build [Crack DEV](../crack-mobile/README.md#android). For the Android USB bridge run `adb reverse tcp:8000 tcp:8000` on the computer holding the USB cable. This maps to that computer's loopback port. The iOS simulator uses `http://localhost:8000`.
3. When the backend is on another laptop, first make it reachable on the development computer's loopback port. For example, if SSH is already authorized on the backend laptop, run the command below on the development computer. Supply its actual SSH destination. Check readiness locally before using ADB. No public listener is needed.
4. For private TLS QA follow [the staging guide](../crack-staging/README.md). Keep its existing identity, test CA and signing key private. Use `./stage verify` with synthetic accounts only. Do not forward the QA listener publicly.

~~~sh
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:8000:127.0.0.1:8000 "$BACKEND_SSH_DESTINATION"
# In a second terminal on the computer running Android Studio
curl -fsS http://127.0.0.1:8000/health/ready/
adb reverse tcp:8000 tcp:8000
~~~

An Android or iOS session belongs to its exact origin. Changing origins or upgrading a session saved without an origin requires sign-in again. Older Android debug builds used the release ID. Save recovery codes before uninstalling an older app, particularly if its signature conflicts with a later signed release.

## Prepare release inputs privately

Use Linux, Python 3.12, OpenSSL 3 and Docker Compose v2. Only the operator on a dedicated release host should hold these inputs. The commands below validate configuration without starting any services. Preparing an approved release pulls images. The commands do not provision a server, certificates, registry, domain or deployment account.

1. Set `PROD_RUNTIME` to a new absolute directory outside the checkout. Its parent must exist. Under the operator login run `python3 init_runtime.py "$PROD_RUNTIME"` once from this directory. Existing directories are refused. Preserve the generated files in restricted storage. For an existing deployment restore its versioned secrets from the production vault. Generating fresh files against an existing database can lock it out.
2. Keep the runtime directory and its three subdirectories at mode 700. The five generated env files and each server key must be operator-owned with mode 600. The database owner secret is confined to `db.env` and `roles.env`. The bootstrap process sets the two login passwords. `migrate.env` owns the schema and runs [the grants](../crack-backend/config/runtime-grants.sql). `api.env` uses the restricted login. `redis.env` supplies the authenticated channel-layer service.
3. Install the data CA certificate as `ca.pem` with mode 644 for the unprivileged API process. Put `server.pem` and `server.key` in each of `db/`, `redis/` and `edge/`. The first two identities must cover `prod-db` and `prod-redis` respectively and chain to the data CA. Use a publicly trusted full chain covering the approved DNS name at the edge. Keep CA signing keys off the host. Monitor expiry and rehearse rotation.
4. Set `PROD_API_HOST` to one lowercase DNS name, without scheme, port or path. Set `PROD_IMAGE` to the approved registry reference with `@sha256:` and the 64-character digest. Run `release.py prepare` as described in the [release guide](RELEASES.md) to materialize `images.env`. Then run `python3 check.py`. It checks permissions, key pairs, certificate trust and names, digest syntax and quiet Compose validation. It cannot confirm ownership, image provenance, running health or external reachability. Avoid printing rendered Compose configuration because it contains credentials.
5. Use the same reviewed origin on the mobile release. Android accepts `-PcrackOrigin="https://$PROD_API_HOST"` and Xcode accepts `CRACK_PROD_ORIGIN="https://$PROD_API_HOST"`. Builds reject missing, local and placeholder origins. Check DNS control during release approval. A syntactically valid hostname alone does not prove ownership.

## How the release stack behaves

- The [standalone template](compose.prod.yaml) uses preloaded API and service images. Keep image approval and verification outside the workload. Run the one-shot role bootstrap and migration before switching traffic. If either fails, stop promotion. Preserve the volume and diagnose permissions and schema state. Use the [operations checklist](../crack-backend/docs/operations.md) for compatible rollback and recovery.
- PostgreSQL requires TLS on TCP and SCRAM authentication. Redis disables its cleartext port and persistence. Its ACL permits the commands the channel layer needs on the production prefix. The edge and data services are on different networks. Only Daphne can receive traffic from the trusted edge. No database, Redis or direct API host port is published.
- Nginx exposes HTTPS on `127.0.0.1:19443` for private verification. Its listener accepts the native API, WSS and liveness. Readiness stays inside the stack. Django enforces the exact host. The proxy overwrites forwarding headers. Keep `PROD_REGISTRATION_CIDRS` empty until a separately approved enrollment path preserves verified client addresses. Never allowlist a shared gateway or Docker bridge.
- Request logs include `environment` and a request ID. Filter by Compose project and environment. Track readiness, errors, latency, WebSocket disconnects, disk, memory and TLS expiry separately. Keep production log access and retention independent. The new client sends `X-Crack-Environment` for both transports. A mismatch is denied before application actions. The header is optional for older clients and provides no authentication. Bearer sessions and server permissions remain mandatory.
- Before public access, approve hosting and cost, isolated IAM, release provenance, encrypted backups and a restore drill, monitoring, certificate renewal, ingress on 443 and verified client addressing. Qualify the target CPU architecture and require platform QA. Keep CI, approval and deployment credentials out of DEV. These are later release gates.

## Repeatable checks

Run `python3 -m unittest discover -s crack-deploy` from the root. Run [backend tests](../crack-backend/README.md) and the [mobile checks](../crack-mobile/README.md#verification) against DEV. Give integration sign-up tests a separate rate-limit window. No real account or release key is needed for these checks.

For a disposable rehearsal, use separate project names, temporary certificates, a locally resolved test hostname, loopback ports and synthetic users. Verify denied cross-environment sessions both ways, blocked registration, private readiness, a successful WSS replay and a live closure event. Test a restart against the same disposable volume. Never use a live production origin for a write test.

## Verification record for Phase 08B

| Check | Local result |
| --- | --- |
| Django | 98 tests passed. No migration or OpenAPI changes. Deployment checks retain W005 and W021 pending domain-wide HSTS approval. |
| Offline release checks | Four tests passed for credential separation, file permissions, input validation, iOS origin checks and plist parity. |
| DEV and private QA | The three-user DEV smoke test and the private TLS, reconnect and account tests passed. The disposable QA stack used a separate port, project and subnet. |
| Production rehearsal | The loopback stack started with a temporary CA and synthetic users. Verified TLS to both data services, restricted Redis keys, closed registration, private readiness, cross-environment token rejection in both directions and live WSS delivery after restart. |
| Mobile | 35 desktop tests and 27 Android unit tests passed. A live staging Android test was skipped because its fixed port belongs to the existing private stack. The live desktop suite passed in a separate sign-up window after an initial throttle. Debug, staging and unsigned release APKs built with distinct application IDs. |

The rehearsal used a locally built image on Linux x86-64. It exercised neither a signed registry promotion nor a public endpoint. A Mac build, device QA, target-host qualification and the remaining release gates above are still required.
