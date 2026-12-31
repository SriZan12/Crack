# Crack mobile architecture

The same Kotlin code runs the Comic Strip feed, conversations and account flows on Android, iOS and desktop. Each Gradle project declares its own targets. Apple targets are enabled on macOS.

## Dependencies

Arrows point from a module to a dependency.

```text
:composeApp ────→ :presentation ────→ :domain
     │                                  ↑
     ├──────────→ :data ────────────────┤
     └──────────────────────────────────┘
```

- **Domain** owns the entities and contracts in `app.crack.domain`. Its common code uses Kotlin and coroutines. `LoadFeed`, `OpenConversation`, `PublishCrack`, `ModeratePost` and `ConversationSync` capture multi-step operations. Single repository calls can be used directly by feature ViewModels.
- **Data** implements the contracts against the existing Django API. Only this module handles tokens, JSON field names, HTTP status codes and WebSocket frames. `SessionClient` serializes refresh requests. The one-time recovery code is stripped before writing a session. The host supplies the storage callbacks.
- **Presentation** depends on domain contracts and AndroidX lifecycle. Each feature owns an immutable state type, read-only `StateFlow` and typed actions. `AppViewModel` handles navigation, foreground request serialization, retries and transitions that affect multiple features. Authentication actions carrying passwords are never saved for retry.
- **App** constructs a host-local Koin container in `AppGraph`. It binds repository contracts, injects use cases and creates the ViewModels through a `ViewModelStore`. Compose collects their state in `ClientRoot`. The screens take immutable values and a dispatch function. Text selection, gesture progress, animations and scroll positions stay in Compose.

Android keeps the graph in an activity-scoped `AndroidClient` across configuration changes. Password fields use Compose `remember` and clear when the activity is recreated. Desktop and iOS create the graph when the host enters composition and close it on disposal. Drafts and recovery codes never go into saved state. Process death discards both.

## Feature ownership

| Screen | Presentation file | Compose files |
|---|---|---|
| Registration, sign-in and recovery | `auth/AuthViewModel.kt` | `feature/auth/Welcome.kt` |
| Home and My cracks | `home/HomeViewModel.kt` | `feature/home/Discover.kt`, `ComicStrip.kt` |
| Conversation | `conversation/ConversationViewModel.kt` | `feature/conversation/Thread.kt` |
| New crack and replies | `composer/ComposerViewModel.kt` | `feature/composer/Composer.kt` |
| Account | `profile/ProfileViewModel.kt` | `feature/profile/Account.kt` |
| Hide, report and restore | `moderation/ModerationViewModel.kt` | `feature/moderation/Hidden.kt`, shared sheet in `App.kt` |

Home and My cracks share paging logic and keep separate filter selections. The composer shares draft validation and retry keys between a new Crack and a Dish.

## Following a Dish back

1. Tapping a comeback sends `ConversationAction.Open` with the selected Dish ID. `OpenConversation` checks the latest thread and fetches an older target when necessary. A hidden or stale target leaves the keyboard closed.
2. `ComposerAction.Edit` updates the draft. A change to the trimmed payload rotates its idempotency key. A failed submission keeps the original key so retrying cannot create a duplicate.
3. After a successful post, the conversation merges the acknowledged Dish immediately. It refreshes the parent, missing siblings and root without overwriting a newer revision.
4. A foreground effect subscribes only to the visible thread. `ConversationSync` recovers missed events over REST, checks for gaps and applies updates to the current discussion. An ending locks an unsent draft so the user can copy it. Leaving the thread cancels the subscription.
5. Back navigation refreshes the visible preview in the feed, or fetches a new page when the current list does not contain the Crack.

## Testing a change

From `crack-mobile`, run the fast suites independently of a running server.

```sh
./gradlew :domain:desktopTest :data:desktopTest :presentation:desktopTest
./gradlew :composeApp:desktopTest :composeApp:testDebugUnitTest
```

Place rule tests in `domain/src/commonTest`, wire or session tests in `data/src/commonTest`, and fake-repository tests in `presentation/src/commonTest`. Keep Compose interactions, Android host checks and live backend integration tests in `composeApp`. The [verification guide](../README.md#verification) covers the opt-in live run and screen captures.
