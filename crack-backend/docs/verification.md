# Phase 04 verification after review

The automated suite uses a dedicated PostgreSQL test database, independent connections for contention and a real Redis channel layer with an isolated test prefix. The Compose smoke test uses an actual Daphne process and HTTP and WebSocket clients. Commands are in the [README](../README.md).

| Check | Observed result |
|---|---|
| Framework, migrations, OpenAPI validation and Ruff | Passed with the checked-in settings and schema |
| Automated suite | 47 passed across API, database, schema and socket cases, up from the 26-test baseline |
| Credentials | Admin reset, password disablement, deactivation, reactivation, rollback, recovery-code rotation and a stale password hash upgrade verified |
| Concurrent refresh | Exactly one of two concurrent attempts could rotate a refresh token |
| In-flight writes | A changed password or deactivated account prevents a stale writer from proceeding |
| Delivery failures | A stalled Redis notification logged a warning and the committed reply remained available to REST clients |
| Socket lifecycle | Tested secure transport and proxy checks at the ASGI layer, cancellation cleanup and password reset on a live subscription |
| API contract | Validated int64 positions, required response keys, strict JSON types and a clean comparison of the generated OpenAPI file |
| End wins the lock | Competing reply waits, then returns crack_ended |
| Reply wins the lock | End waits, then closes with the accepted line still present |
| Rollback | No live hint, counter drift or skipped committed position |
| Simultaneous submissions | Two identical requests create one line, distinct siblings keep separate positions |
| Visibility | Hidden author and text are redacted, hidden root is unreachable, other members are unaffected |
| Paging cost | 50 direct Dishes out of 2,000 in three queries including authentication and root lookup |
| Depth | A 110-level chain leaves the top-level query count unchanged |
| WebSockets | Authenticated subscription, replay, duplicate hints, missing hint recovery, forced REST resync, hidden roots and revoked sessions verified |
| Clean install | Built an extracted copy of the reviewed ZIP with fresh PostgreSQL and Redis services. Applied the migrations, seeded demo conversations and ran the HTTP and socket script |
| Upgrade | The local stack reported ready with accounts.0002 applied. Row counts matched before and after for users, sessions, Cracks, Dishes, hides and reports |
| Production settings on loopback | Daphne redirected an insecure HTTP request, refused a plain socket upgrade and accepted an upgrade with the configured trusted proxy header |
| Full conversation | Three users and three real sockets observed seven ordered events each, including the closure |

The end-to-end script registers Alex, James and Sarah with unique test suffixes. Alex publishes a Crack. James discovers it and dishes. Sarah starts another branch. Alex responds to James, James answers Alex, and Sarah joins James’s branch. James cannot close it. Alex can. The test rejects a late response, checks the same history for all three readers, confirms removal from discovery and finds it under the creator’s ended list.

The suite uses a fast password hasher only in pytest. The running server smoke test uses the normal Django password configuration. The race tests verify an actual wait using PostgreSQL blocking PIDs. Their observation loop refreshes the statistics snapshot so a connection opened after the transaction starts becomes visible.

## Limits of the evidence

The local environment briefly timed out a readiness probe during concurrent container startup and recovered. These are functional checks and bounded query measurements. They do not establish throughput, high availability, backup recovery times, accessibility or performance at the forecast user counts. Transport checks used simulated ASGI scopes and a loopback Daphne process with test headers. A production TLS proxy still needs separate verification. The local Compose smoke flow uses HTTP and WS on loopback. There is no production deployment or public TLS endpoint. Authentication UI, native clients and public moderation operations remain separate work.

A production-style Django deployment check leaves two domain-specific recommendations, security.W005 and security.W021. Subdomain-wide HSTS and preload stay off until the deployment owner verifies HTTPS coverage. The production settings already redirect insecure requests and enable secure cookies and HSTS for the configured host.
