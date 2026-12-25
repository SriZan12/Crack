# Crack | Phase 04A design record

## Product contract

The Phase 03 screens are the reference. A Crack is one joke and its entire conversation. All readers sign in. A participant can create any number of Cracks. A different participant writes a direct Dish. Anyone, including the creator, can answer any existing line in that Crack. The creator alone can close the whole tree, once. Reading, hiding, restoring and reporting still work after closure. There are no public write operations for edits, removal, reopening, voting, invitations, payments or rankings.

| Actor | Read open and ended | Start a branch | Answer a Dish | End | Review reports |
|---|---|---|---|---|---|
| Anonymous | No | No | No | No | No |
| Member | Yes | Other people's Cracks | Yes | Own only | No |
| Staff | Same | Same | Same | Same | With admin permission |

A hidden Crack disappears from that reader's feeds and thread access. A hidden Dish keeps its place as a tombstone so other replies stay reachable. Reports are private. Reporting and hiding are independent actions. The client can combine them. Nobody can hide or report their own content.

**Implementation assumptions.** Accounts use a unique normalized username of 1-16 characters, one of five avatars and a password. No email or phone is collected. The mobile team needs to add a credential step and a one-time recovery-code screen to the design. The prototype participant switcher has no production equivalent. Content is plain text of 1-500 characters after trimming. Page size defaults to 20 and caps at 50. Dates are UTC. IDs fit signed 64-bit integers.

## High-level architecture

```mermaid
flowchart LR
    App[Kotlin mobile clients] -->|HTTPS| Edge[TLS proxy and IP quotas]
    App -->|WSS| Edge
    Edge --> HTTP[Django REST Framework]
    Edge --> WS[Django Channels]
    subgraph ASGI fleet
        HTTP --> Accounts[Accounts and sessions]
        HTTP --> Talks[Conversation commands and reads]
        HTTP --> Safety[Personal visibility and reports]
        WS --> Accounts
        WS --> Talks
    end
    Accounts --> DB[(PostgreSQL)]
    Safety --> DB
    Talks --> DB
    Talks -->|after commit| R[(Redis channel layer)]
    R -->|thread hints| WS
    Mods[Staff admin] -->|HTTPS| Edge
```

**ADR 1.** Use one deployable Django ASGI application. Accounts, conversations and safety have separate boundaries. Cracks and Dishes share a transaction, invariant and query plan, so keep them together. Separate services would add distributed commit and operational failure modes without independent scaling needs. Redis carries ephemeral notifications. No background worker or content cache is required for these bounded operations. Add durable workers if moderation or delivery workloads later require independent retries.

**ADR 2.** Use Django password hashing and revocable opaque device sessions. Store only digests of random bearer credentials. Rotate both tokens on refresh and invalidate the previous pair immediately. A single-use recovery code resets the password, invalidates every session and rotates itself. Compared with stateless JWTs this costs an indexed session lookup but permits straightforward logout and device revocation. Concurrent profile changes take a member row lock, then update only supplied fields. Username uniqueness is enforced by PostgreSQL.

The [review](review.md) extends this rule to all account, conversation and personal safety writes. Content, profile and visibility commands lock the active member before reading a root and check for a changed password. PostgreSQL revokes device rows on a password hash change or deactivation in the same transaction. Django password resets invalidate the recovery code. A transparent hash upgrade keeps the recovery code and conditionally replaces the hash only while its original value is current. A simultaneous reset takes precedence. A login checks the current account and name again before issuing credentials.

## Relational design

```mermaid
erDiagram
    USER ||--o{ SESSION : authenticates
    USER ||--o{ CRACK : owns
    USER ||--o{ DISH : writes
    CRACK ||--o{ DISH : contains
    DISH o|--o{ DISH : parents
    USER ||--o{ HIDE : requests
    USER ||--o{ REPORT : files
    CRACK o|--o{ HIDE : target
    DISH o|--o{ HIDE : target
    CRACK o|--o{ REPORT : target
    DISH o|--o{ REPORT : target
    CRACK {
      bigint id PK
      bigint author_id FK
      text body
      uuid request_id
      float slot
      int direct_count
      int total_count
      timestamptz created_at
      timestamptz ended_at
    }
    DISH {
      bigint id PK
      bigint author_id FK
      bigint crack_id FK
      bigint parent_id FK
      uuid request_id
      int position
      int child_count
      text body
      timestamptz created_at
    }
```

| Table | Keys, indexes and lifecycle |
|---|---|
| User | Django AbstractUser with bigint key, unique normalized username, short avatar code and nullable recovery digest. Keep Django staff flags and password hash private. Deactivate instead of cascading content deletion. |
| Session | Bigint key, user FK, unique access and refresh digests, two indexed expiry checks via digest lookup, creation time. Cascade on user removal. Prune expired rows. |
| Crack | Bigint key. Unique author and request UUID. Index author and ID for My cracks, partial open index on random slot and ID, status-specific ID scans. Null end time means open. Counts are nonnegative and direct cannot exceed total. Author is protected. |
| Dish | Bigint key, protected author, root and optional parent. Unique author and request UUID. Unique root and position for replay. Index root, parent and ID for paged siblings. Same-root parent check and increasing IDs guarantee acyclic lineage. |
| Hide, Report | Each has bigint key, user FK, creation time and exactly one nullable target FK populated. Unique per member and target per table. Reports add a bounded reason and review status. Hide is removable. Reports are staff-reviewed. |

**ADR 3.** Use an adjacency list with the root FK on every row. Insert, a page of siblings or an individual parent lookup need no traversal. A materialized path grows with depth and needs path maintenance. A closure table makes descendant queries cheap but writes O(depth) rows per insert. Recursive PostgreSQL CTEs can traverse adjacency for offline work but unbounded traversal on a phone can exhaust the server. The API returns one branch level at a time with child counts and a cursor. Assemble deeper branches iteratively. Use the change stream for a complete flat tree. A reply moves no other nodes. The user interface caps indentation independently of logical depth.

## Low-level write protocol

```mermaid
sequenceDiagram
    participant M as Member
    participant API as Django service
    participant DB as PostgreSQL
    participant Bus as Redis
    participant W as Subscribed phones
    M->>API: POST Dish, bearer and request UUID
    API->>DB: BEGIN, lock writer, check previous request
    API->>DB: Lock Crack row FOR UPDATE
    alt Previously accepted identical operation
        API-->>M: 200 original resource
    else Owner already ended Crack
        API-->>M: 409 crack_ended
    else Open and parent valid
        API->>DB: Insert next position and maintain counts
        API->>DB: COMMIT
        API->>Bus: Wake thread subscribers
        Bus-->>W: ASGI consumers read committed changes
        API-->>M: 201 representation
    end
```

**ADR 4.** The root row is the serialization point. The end command takes the same lock and verifies ownership. If a Dish commits first it remains visible after closure. If closure wins the writer sees ended_at and fails. Read committed isolation suffices. Database checks guard the tree and a trigger checks the root and maintains totals in the insert transaction. Lock the writer before the root for create retries. Never acquire a new writer lock while holding a root. No external I/O while holding row locks. Retrying identical content with the same request UUID returns the original resource, even after closure. Changing that request returns 409. A failed write consumes no logical position.

**ADR 5.** Reconstruct the immutable event history from the domain rows. Position 1 is crack.created, each Dish takes the next position, and closure is the final position. Notifications contain identifiers, never user text or credentials. The server joins a single thread group before reading the high-water mark. Replay from the last applied position. A missed hint is recoverable by REST and periodic socket catch-up. Duplicate or out-of-order hints never change durable order. A Redis outage can delay notifications while PostgreSQL remains authoritative.

The sender gives each post-commit Redis notification one second. The receiver validates the caller before joining the group, then loads events once. A backlog over 100 positions requires REST replay. Socket cleanup runs even when the ASGI task is cancelled, stops the periodic database check and attempts to leave the Redis group. A missed discard expires through the channel layer.

```mermaid
sequenceDiagram
    participant A as Phone
    participant C as Channels
    participant P as PostgreSQL
    A->>C: WSS thread with bearer and after cursor
    C->>P: Validate session and visibility
    C->>C: Join thread group
    C->>P: Read changes after cursor
    C-->>A: Ready and ordered events
    A->>A: Apply only contiguous positions
    Note over A,C: On gap, disconnect or overflow
    A->>P: REST via API, changes after last applied
    A->>C: Resume from new cursor
```

**ADR 6.** Discovery uses a stored uniform slot and a random pivot. Seek forward in the open partial index and wrap once. Exclude personal hides and a bounded list of recent IDs. It is approximate sampling with some neighbor correlation. A newest-first feed handles freshness, while shuffle favors serendipity. Avoid sorting all rows by a random expression. Immutable increasing IDs give stable keyset pagination without offsets.

## Quality targets and capacity hypotheses

Targets for a single region, to validate under load: p95 ordinary reads under 250 ms, writes under 500 ms, healthy live delivery under 2 s. Aim for 99.9% monthly API availability, a 15 minute recovery point and one hour restoration time. These are design objectives. The Compose stack is a development environment.

Assume 20% daily activity, 2% peak concurrent connections, 50 API reads and 5 content writes per active user per day, 10x average peak traffic, 1.5 KiB per write including indexes. Storage estimates exclude replication, backups, sessions and reports.

| Accounts | DAU | Peak sockets | Peak reads/s | Peak writes/s | Annual content |
|---|---:|---:|---:|---:|---:|
| 1,000 | 200 | 20 | 1.2 | 0.12 | 0.52 GiB |
| 100,000 | 20,000 | 2,000 | 116 | 12 | 52 GiB |
| 1,000,000 | 200,000 | 20,000 | 1,158 | 116 | 522 GiB |

At small scale use one application service, PostgreSQL and Redis. At growth, measure hot-root lock waits, buffer hits, database connections, socket fan-out and missed hints. At 20,000 sockets a 30 s periodic check alone costs about 667 checks/s. Budget those separately. Batch checks and event reads, bound pools and scale ASGI horizontally before isolating live delivery. Consider short-lived public read caches only with per-user filtering. Send stale-tolerant lists to replicas when primary reads saturate. Keep auth, replay and post-write reads on the primary. Partition only when measured index or maintenance costs warrant the complexity. A single viral thread remains serialized for correctness.

## Security and release gates

Use TLS, exact hosts, bearer headers, server-side author assignment, strict input serializers, ORM parameters, explicit serializers for public fields, per-member and IP quotas, bounded pages and object-level visibility checks. Account recovery never reveals whether a name exists. Revoke compromised sessions. Rate limits at the edge must also cover login, connection establishment and message sizes. Redact bodies and credentials in proxies, traces and logs. Keep staff admin private and require a second factor at the gateway. Treat report reasons as restricted personal data.

Before public rollout, settle the recovery UX, content policy, human report queue coverage, appeal process, account deletion and data retention by jurisdiction. Set log and backup expiry, audit staff access, rehearse restores and validate load targets with hot threads. No public deployment is assumed.

## Phase 04C verification plan

Exercise the three-user flow, duplicate submissions, opposite lock orders, rollback, non-owner closure, arbitrary depth, indexed page query counts, hidden content, token rotation, socket expiry and replay with real PostgreSQL and Redis. Confirm generated API contracts, clean migrations and a fresh Compose startup before handoff.
