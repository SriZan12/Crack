# Crack · Phase 04 backend review

**Decision** — Proceed with Phase 05 mobile integration against the reviewed API. Keep public access gated on the operational work below.

The review followed one Crack from creation through discovery, direct Dishes, nested replies, creator-only closure and replay. It also covered identity, personal visibility, the Django admin reset path, migrations, Channels and the Kotlin API contract. The product scope and routes are unchanged.

## Findings and fixes

Priority reflects impact on an account, the integrity of a thread or the ability to reconnect. All seven findings below are addressed in this build.

| Priority | Finding | Change and evidence |
|---|---|---|
| High | A staff password reset left existing phones signed in and the prior recovery code usable. Disabling then reactivating a member revived old sessions. | A [PostgreSQL trigger](../accounts/migrations/0002_revoke_devices.py) removes device sessions in the same transaction as a password hash change or deactivation. [Django password setters](../accounts/models.py) clear the recovery code on a reset. Tests cover admin forms, partial saves, reactivation, rollback and live session revocation. |
| High | A login using an older password hash could finish its automatic upgrade after a reset and overwrite the new password. | [Password verification](../accounts/models.py) uses Django's configured hashers. The upgrade checks the previous hash in the database update. The regression test interleaves a reset with a stale login and verifies the replacement password and device survive. |
| High | A member deactivated after request authentication could still end a Crack or change their profile. A new Crack could return a server error. | [Write services](../accounts/services.py) recheck active status and password under a member row lock. Content, profile and safety operations use the same lock order. Tests simulate an account change between authentication and a write. |
| High | HTTP security middleware did not enforce secure transport on WebSocket upgrades. | [The consumer](../conversations/consumer.py) checks a secure ASGI scheme or the explicitly trusted proxy header in production. Handshake tests cover plain traffic, direct WSS, and trusted and untrusted forwarding. The proxy must enforce TLS before receiving any bearer header. |
| Medium | An ASGI cancellation could leave a polling task and Redis membership behind. Initial replay also fetched changes twice. | Cleanup runs when the consumer exits. A cancellation test verifies task termination and group removal. The initial authorization check skips event reads. Over 100 outstanding positions trigger REST catch-up. |
| Medium | A slow Redis send after a database commit could delay the HTTP response and lead to unnecessary retries. | [Notification delivery](../conversations/services.py) has a one-second deadline. A test stalls delivery, confirms the warning and reads the committed Dish through REST. |
| Medium | JSON numbers could become joke text, JSON resource IDs could use unintended types and generated schemas had inconsistent cursor widths and field presence. | [Validation](../common/api.py) checks JSON types. The [schema](openapi.yaml) uses signed 64-bit identifiers and positions, specifies required response keys and rejects unknown request fields. Tests check the serializer and generated schema together. |

## Architecture decision

Keep one Django ASGI service with PostgreSQL as the source of truth. Closure and a competing Dish must agree on the same root row. Separate services would complicate that guarantee. PostgreSQL also protects parent membership, counts and immutable history. The contention tests check both commit orders. If closure wins, the reply gets **409 crack_ended**. If the reply wins, the closed thread includes it.

Redis carries change notifications. Clients recover missed updates from the last applied event position. Both a root with 2,000 direct Dishes and a thread containing 110 levels of replies took three queries to fetch the first 50 direct Dishes, including authentication and the root lookup. This measures query count. A popular single thread still serializes writes, and idle socket checks still consume database capacity.

## Upgrade and handoff

1. Apply **accounts.0002_revoke_devices** before serving the new code. Compose applies it on startup. The migration leaves existing sessions in place. Review earlier account incidents individually because the trigger only handles future updates.
2. Regenerate Kotlin models from [OpenAPI](openapi.yaml). Use Long for IDs and positions. Treat a present null value as meaningful, especially on hidden Dishes and open Cracks.
3. Start mobile integration with three signed-in participants. Include token refresh, reconnect during a reply and a draft that races closure. Use the [client guide](mobile.md) and [smoke scenario](../scripts/smoke.py).
4. Account for recovery in the mobile design. A staff reset clears the old code and provides no replacement code. Self-service recovery returns a new one. Existing sockets recheck credentials on the next change or periodic check, normally within 30 seconds.

## Before public access

- Confirm the deployed HTTPS and WSS proxy, trusted header handling, private staff access, shared rate and connection limits and log redaction. Application throttles are process-local.
- Load-test a popular thread, concurrent refreshes and socket reconnects. Verify database pool limits and restore an encrypted backup in a separate environment.
- Decide how staff will reissue recovery credentials, handle reports, remove content when required and honor retention and account deletion commitments. The current database protects conversation history against ordinary deletion.
- Review HSTS subdomain coverage and preload against the deployment domain. Both options remain off pending verification.

See the [verification record](verification.md), [design decisions](architecture.md) and [operations guide](operations.md) for reproduction steps and deployment assumptions.
