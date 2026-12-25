# Phase 05 · Build Crack for Android and iOS

Act as the lead Compose Multiplatform engineer and product designer. Deliver a working Kotlin Multiplatform client for the reviewed Phase 04 Django API. Keep the whole product centered on one exchange. A creator posts a joke, strangers discover the open Crack and Dish on it, anyone can Dish back on any line, and the creator alone can end the entire conversation. Keep ended threads readable. Preserve independent branches and the immediate parent at every depth. Leave scoring, invitations, payments, categories, follows and other unrelated features out.

## Inputs and priorities

Use the Phase 03 mobile prototype, artwork bundle and light and dark palettes as the visual reference. Use the reviewed backend's mobile guide, OpenAPI document and live behavior for endpoints, capabilities, errors and authorization. Resolve conflicts in favor of server integrity. Replace the prototype participant switcher with actual accounts. Do not invent users, unread counts, reactions or endpoints. Avoid backend changes.

## Build the experience

1. Recreate the expressive wordmark, illustrated welcome, five selectable faces, paper background, heavy type, high-contrast outlines, dotted joke cards, nested pastel reply bubbles and clear bottom actions in native Compose. Respect system appearance, safe areas, keyboard, touch targets, screen readers and narrow phones.
2. Support registration, sign-in, one-time recovery-code display, recovery, profile changes and logout. Protect credentials with platform secure storage. Use one refresh at a time. Never put secrets in logs, source or URLs.
3. Start Home with a small random sample of open Cracks. Shuffle with recent exclusions and a small-pool fallback. Let readers browse more, revisit ended threads, publish a new joke and return to My cracks. Show empty, busy, retry and offline states.
4. Use one thread view for open and closed conversations. Fetch direct Dishes and branches by cursor. Keep indentation bounded and show whom each reply answers. Preserve composer context and drafts across recoverable failures. Validate trimmed text with the server's 500-character limit. Give every distinct submission a UUID and reuse it on retries. Prevent duplicate taps.
5. Require confirmation before End crack. Handle another device closing a thread during composition. Disable further writes, retain the unsent line for copying, and reconcile counts and history. Include the existing hide, report and restore actions without exposing hidden authors or text.
6. Subscribe to the visible thread with authenticated WebSockets. Deduplicate positions, recover gaps or a large backlog with REST, refresh expired sessions, reconnect with backoff, and stop subscriptions on exit. Let PostgreSQL-backed state decide the outcome of competing writes.

## Engineering and delivery

Share UI, models, API calls and state transitions in Kotlin. Isolate platform hosts, networking engines and credential storage. Use configurable API origins with HTTPS/WSS by default outside development. Supply a reproducible Gradle build, Android entry point, iOS host and a JVM target for local testing where useful. Keep release config separate from emulator networking.

Verify the shared logic and exercise the real API using three independent test accounts on an isolated backend. Test retries, sibling replies, deep branches, visibility, closure, reconnect and read-only history. Compile available targets, inspect rendered Compose screens where possible and document native builds that require another OS or signing environment. Deliver source, runnable artifacts where supported, concise setup steps, an evidence-based test report and known limitations. Keep the original backend and earlier deliverables intact.
