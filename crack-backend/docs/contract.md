# API decisions before implementation

All paths use /api/v1/ and trailing slashes. JSON only. Send Authorization with the Bearer scheme on authenticated operations. Writes take authenticated identity from the server. Created resources use 201, reads and replayed creates use 200, successful deletes use 204. Arrays are wrapped as results with next_before for descending ID pages and next_after for event pages. Use before and limit on list endpoints. Errors have code, detail and optional fields. Request objects reject unknown keys. Each text field requires a string and each ID in a JSON body requires an integer unless explicitly nullable. The OpenAPI document declares IDs, cursors, revisions and event positions as int64.

| Method | Relative path | Semantics |
|---|---|---|
| POST | auth/register/ | username, avatar, password to session plus one-time recovery code. Restricted enrollment returns HTTP 403 with code **registration_closed**. |
| POST | auth/login/ | username, password to session |
| POST | auth/refresh/ | refresh token to rotated pair |
| POST | auth/logout/ | revoke current device |
| POST | auth/recover/ | recovery_code and password to replacement identity credentials |
| GET, PATCH | me/ | public profile and partial updates |
| GET | users/{id}/ | public profile |
| GET | me/cracks/ | own open or ended history |
| GET, POST | cracks/ | status-filtered history or publish body |
| GET | discover/ | open sample with optional recent exclusions |
| GET | cracks/{id}/ | readable root, counts and revision |
| POST | cracks/{id}/end/ | irreversible, creator only, repeat safe |
| GET, POST | cracks/{id}/dishes/ | top-level page or write body with optional parent_id |
| GET | dishes/{id}/ | one line |
| GET | dishes/{id}/replies/ | immediate children of any parent |
| GET | cracks/{id}/events/ | replay ascending positions strictly after cursor |
| GET, POST | hidden/ | personal list and hide by target |
| DELETE | hidden/{id}/ | undo own hide |
| POST | reports/ | report target with reason |

Crack and Dish creates each require a fresh Idempotency-Key UUID, persisted across network retries. Clients send one of crack_id or dish_id for safety operations. A stream uses /ws/v1/cracks/{id}/?after=0 and the same bearer header. Only identifiers and positions travel over the socket. Fetch resources under the current caller's visibility. Use REST to recover any gap. See the generated schema and client guide for concrete payloads.
