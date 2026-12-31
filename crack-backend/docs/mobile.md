# Mobile integration | v1

The base path is **/api/v1/**. Use UTF-8 JSON, HTTPS and WSS outside local development. IDs are Kotlin Long values. Use Long for positions, revisions and page cursors too. Send numeric IDs as JSON integers and text as strings. Unknown request fields and mismatched types return 400. A nullable response property such as ended_at is always present even when its value is null. Read ISO 8601 UTC timestamps as instants. Ignore unknown fields so additive releases stay compatible. A breaking change needs a new version path.

## Identity

Accept a name and one of lime, peach, lilac, sky or heart. Strip a leading @, normalize with NFKC and case-fold on the server. Display the username returned by the server with one @ prefix. Supply a password of 10-256 characters. Common, entirely numeric and overly similar passwords are rejected. Store device credentials using Keychain or Android Keystore-backed storage. Never send an author field or place bearer tokens in URLs.

| Method and path | JSON request | Success |
|---|---|---|
| POST auth/register/ | {"username":"nina","avatar":"heart","password":"<strong-password>"} | 201 session and recovery code |
| POST auth/login/ | {"username":"nina","password":"<password>"} | 200 session |
| POST auth/refresh/ | {"refresh":"<current-refresh>"} | 200 replacement session |
| POST auth/recover/ | {"recovery_code":"<saved-code>","password":"<new-password>"} | 200 new session and replacement code |
| POST auth/logout/ | {} | 204 current session removed |
| GET me/ | No body | 200 public profile |
| PATCH me/ | {"avatar":"sky","username":"nina_2"} | 200 updated profile, either field optional |
| GET users/7/ | No body | 200 public profile |

A signup response has the following shape. Credentials below are placeholders.

~~~json
{
  "user": {"id": 7, "username":"nina", "avatar":"heart"},
  "access":"<opaque-access>",
  "refresh":"<opaque-refresh>",
  "access_until":"2026-01-01T12:15:00Z",
  "refresh_until":"2026-01-31T12:00:00Z",
  "recovery_code":"<one-time-code>"
}
~~~

Show the recovery code once and encourage separate secure storage. Anyone with this code can reset the account. Recovery revokes all devices and rotates the code. Losing both the password and code leaves no self-service recovery option. Access lasts up to 15 minutes. The refresh deadline is absolute, 30 days from sign-in. Serialize refresh requests under a mutex. A successful refresh invalidates the previous pair. Replace both stored tokens atomically and reconnect the socket. A lost refresh response requires signing in again.

Account deactivation, password resets and automatic password hash upgrades revoke existing device sessions. A staff reset also invalidates the previous recovery code. A transparent hash upgrade preserves that code. On socket closure with 4401, use the same single refresh flow as HTTP. If refresh fails with 401, clear stored device credentials and return to sign-in.

Except for register, login, recover and refresh, send **Authorization** with the value **Bearer <access>**. On logout, close sockets, clear cached profile data, drafts and private credentials. A 401 on a revoked or expired refresh requires signing in.

## Home, My cracks and creation

| Method and path | Input | Success |
|---|---|---|
| GET discover/?limit=11&exclude=8&exclude=9 | Up to 100 recent IDs | 200 open and visible results with previews |
| GET cracks/?status=open | open, ended or all | 200 root page with previews |
| GET me/cracks/?status=ended | Same filters, own posts | 200 root page |
| POST cracks/ | {"body":"My cooking brings the whole building together."} | 201 root |
| GET cracks/42/ | No body | 200 root |
| POST cracks/42/end/ | {} | 200 ended root, creator only |

For creation of a Crack or Dish generate a UUID **Idempotency-Key** header before sending. Save the key and payload with the pending draft. A retry with the same key, author, resource type and payload returns 200 with the existing resource. A different payload with the same key yields 409 key_reused. A failed transaction leaves the key free. If a response times out, reuse the key. The server trims outer whitespace and rejects empty text or text over 500 characters.

Discovery and public history return a `previews` array alongside `results`. Match by `crack_id`, independent of array order. Each root has at most one preview, its newest visible direct Dish. A root with no visible direct Dish has no entry. Hidden roots and hidden Dishes are excluded for the requesting user. The personal history endpoint and individual root responses are unchanged.

The public history response below includes one such preview.

~~~json
{
  "results": [{
    "id": 42,
    "author": {"id": 7, "username":"nina", "avatar":"heart"},
    "body":"My cooking brings the whole building together.",
    "created_at":"2026-01-01T12:05:16Z",
    "ended_at":null,
    "direct_count":3,
    "total_count":7,
    "revision":8
  }],
  "previews": [{
    "id":91, "crack_id":42, "parent_id":null,
    "author":{"id":8,"username":"james","avatar":"peach"},
    "body":"In pajamas, in the parking lot.",
    "created_at":"2026-01-01T12:06:16Z",
    "position":6, "child_count":1, "hidden":false
  }],
  "next_before":42
}
~~~

Use **before=42** on the next request with the same filters. Null next_before means no older records. Pages are newest ID first and default to 20 rows. Use limit between 1 and 50. Feed and personal history default to open. Discovery defaults to two rows with no cursor. Keep a short recent-ID window, shortening it when the pool is empty. Use newest-first history for Show more. A newly posted Crack can still receive its first Dish when total_count is zero.

## Dishing

| Method and path | Input | Success |
|---|---|---|
| GET cracks/42/dishes/ | before and limit | 200 page of direct Dishes |
| POST cracks/42/dishes/ | {"body":"In pajamas, in the parking lot."} | 201 direct Dish |
| POST cracks/42/dishes/ | {"body":"You still came down with a plate.","parent_id":91} | 201 nested response |
| GET dishes/91/ | No body | 200 Dish |
| GET dishes/91/replies/ | before and limit | 200 page of immediate children |
| GET cracks/42/events/?after=7 | after and limit | 200 ordered replay page |

~~~json
{
  "id":91, "crack_id":42, "parent_id":null, "position":2,
  "author":{"id":11,"username":"james","avatar":"peach"},
  "body":"In pajamas, in the parking lot.",
  "child_count":1, "created_at":"2026-01-01T12:06:20Z", "hidden":false
}
~~~

A direct Dish has a null parent. A reply carries the immediate parent ID. Store rows by ID and index children by parent. Expand only requested branches. Keep the logical parent link when switching from indentation to quoted context. The header shows direct_count Dishes and total_count minus direct_count replies. Each line displays its immediate child_count. Use author.id for permission hints. An open creator sees End crack and can respond to Dishes. Everyone else sees Dish. On closure, remove all composers, retain all rows and update the appropriate history tab. If a write races closure, retain the unsent draft locally and show the server's final state.

## Personal safety

| Method and path | Input | Success |
|---|---|---|
| POST hidden/ | {"crack_id":42} or {"dish_id":91} | 201 receipt |
| GET hidden/ | before and limit | 200 receipt page |
| DELETE hidden/18/ | ID of the caller's hide receipt | 204 restored |
| POST reports/ | {"dish_id":91,"reason":"Personal harassment"} | 201 receipt |

~~~json
{"id":18,"crack_id":null,"dish_id":91,"created_at":"2026-01-01T12:09:10Z"}
~~~

Send exactly one target. Repeated actions return the original receipt with 200. The report reason is 1-300 characters. For Flag and hide, submit the report and then hide after success. Treat a hidden Dish as a placeholder with null author and body. Its descendants still load. A hidden root returns 404 to that member and disappears from discovery. Evict cached content on hide. Use the receipt ID to restore it. Reports are visible to staff through the admin only.

## Live subscription

Connect a native WebSocket to **/ws/v1/cracks/42/?after=7**. Pass a valid bearer header during the handshake. Keep the default Host matching the deployment and omit Origin. Browser-origin sockets are refused. The client never sends application frames. Write through REST.

~~~json
{"type":"ready","crack_id":42,"revision":8}
~~~

The ready revision is a high-water mark. Do not advance the local cursor just because ready arrived. The server delivers one frame per missing event and then sends live changes. Event types are crack.created at position 1, dish.created at each following position and crack.ended once at the end. The event log contains identifiers only. A fresh client can load the root first and subscribe from its revision while fetching visible pages. Merge by ID to tolerate overlap.

~~~json
{"type":"dish.created","crack_id":42,"position":8,"dish_id":102,"parent_id":91}
~~~

Deduplicate by (crack_id, position). Apply only contiguous events, invalidate the parent count and fetch the changed resource through the authenticated API. Refresh the root after closure. Acknowledge locally only after applying the change. If offline, resume from the last applied position. REST after defaults to 0, exclusive, and returns up to 50 events per page.

~~~json
{
  "results":[
    {"type":"dish.created","crack_id":42,"position":8,"dish_id":102,"parent_id":91},
    {"type":"crack.ended","crack_id":42,"position":9,"dish_id":null,"parent_id":null}
  ],
  "revision":9,
  "next_after":null
}
~~~

A socket backlog over 100 changes produces **{"type":"sync_required","after":7}** and closes with 4409. Page through REST from your saved cursor until next_after is null, then reconnect. A 30 second resync also rechecks account, session and visibility. A pre-accept rejection may surface as HTTP 403. For accepted connections handle 4400 for bad cursor or client data, 4401 for expired credentials, 4404 for inaccessible content and 1011 for a transient backend error. Reconnect with jittered backoff up to 30 seconds, stopping when signed out or a conversation is hidden.

## Error handling

~~~json
{"code":"crack_ended","detail":"This crack has ended."}
~~~

| Status | Client action |
|---|---|
| 400 invalid | Display fields or detail and correct the request |
| 401 | Refresh once when eligible, otherwise sign in |
| 403 creator_direct, owner_required or hidden_parent | Reconcile permissions and visible actions |
| 404 | Evict inaccessible resources |
| 409 username_taken | Ask for another name |
| 409 crack_ended | Load final history |
| 409 key_reused | Resolve conflicting pending operations |
| 413 or 415 | Check body size and JSON media type |
| 429 | Honor Retry-After |
| 5xx or network timeout | Retry reads and idempotent writes with backoff |

Record X-Request-ID for support without recording user text or secrets. Do not automatically retry signup, recovery or refresh when the outcome is ambiguous.
