package app.crack

import app.crack.data.CrackBackend
import app.crack.domain.*
import app.crack.presentation.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.*

internal fun testBackend(origin: String = "http://127.0.0.1:8000"): CrackBackend {
    val store = MemoryStore()
    return CrackBackend(origin, store::read, store::write)
}

internal fun testBackend(user: Member, engine: MockEngine): CrackBackend {
    val store = MemoryStore()
    store.write(buildJsonObject {
        put("user", user.json())
        put("access", "access")
        put("refresh", "refresh")
        put("origin", "http://127.0.0.1:8000")
    }.toString())
    return CrackBackend("http://127.0.0.1:8000", store::read, store::write, HttpClient(engine))
}

internal fun testModel(
    backend: CrackBackend, scope: CoroutineScope, user: Member? = null, screen: Screen = Screen.Starting,
    feed: List<Crack> = emptyList(), previews: Map<Long, Dish> = emptyMap(),
    discussion: Discussion? = null, draft: Draft? = null
) = with(backend) {
    AppViewModel(
        AuthViewModel(account),
        ProfileViewModel(account, ProfileUiState(user)),
        HomeViewModel(LoadFeed(this.feed, conversations, account), HomeUiState(feed = feed, previews = previews)),
        ConversationViewModel(conversations, OpenConversation(conversations), ConversationSync(conversations, account),
            ConversationUiState(discussion)),
        ComposerViewModel(PublishCrack(conversations), conversations, ComposerUiState(draft)),
        ModerationViewModel(moderation, ModeratePost(moderation)),
        NavigationState(screen), scope
    )
}

// Independent wire fixtures exercise the real serializer without annotating domain models.
private fun Member.json() = buildJsonObject {
    put("id", id)
    put("username", username)
    put("avatar", avatar)
}

private fun Any?.json(): JsonObject = when (this) {
    is Crack -> buildJsonObject {
        put("id", id)
        put("author", author.json())
        put("body", body)
        put("revision", revision)
        put("direct_count", directCount)
        put("total_count", totalCount)
        put("ended_at", endedAt)
    }
    is Dish -> buildJsonObject {
        put("id", id)
        put("crack_id", crackId)
        put("parent_id", parentId)
        put("author", author?.json() ?: JsonNull)
        put("body", body)
        put("hidden", hidden)
        put("position", position)
        put("child_count", childCount)
    }
    is Page<*> -> buildJsonObject {
        put("results", JsonArray(results.map { it.json() }))
        put("next_before", before)
        previews?.let { lines -> put("previews", JsonArray(lines.map { it.json() })) }
    }
    else -> error("Unsupported response fixture")
}

internal fun wire(value: Any) = value.json().toString()
