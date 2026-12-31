package app.crack.data

import app.crack.domain.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*
import kotlin.random.Random
import io.ktor.http.HttpMethod

internal class RemoteConversationRepository(private val client: SessionClient) : ConversationRepository {
    override suspend fun crack(id: Long): Crack = client.fetch<CrackDto>("cracks/$id/").toDomain()

    override suspend fun dish(id: Long): Dish = client.fetch<DishDto>("dishes/$id/").toDomain()

    override suspend fun children(root: Long, parent: Long?, before: Long?, limit: Int): Page<Dish> {
        val path = if (parent == null) "cracks/$root/dishes/" else "dishes/$parent/replies/"
        val cursor = before?.let { "&before=$it" }.orEmpty()
        return client.fetch<PageDto<DishDto>>("$path?limit=$limit$cursor").toDomain(DishDto::toDomain)
    }

    override suspend fun publish(draft: Draft): Crack {
        require(draft.valid && draft.root == null)
        return client.fetch<CrackDto>("cracks/", HttpMethod.Post,
            fields("body" to draft.text.trim()), draft.key).toDomain()
    }

    override suspend fun answer(draft: Draft): Dish {
        require(draft.valid && draft.root != null)
        val data = buildJsonObject {
            put("body", draft.text.trim())
            draft.parent?.let { put("parent_id", it) }
        }
        return client.fetch<DishDto>("cracks/${draft.root}/dishes/", HttpMethod.Post, data, draft.key).toDomain()
    }

    override suspend fun end(id: Long): Crack = client.fetch<CrackDto>("cracks/$id/end/", HttpMethod.Post).toDomain()

    override suspend fun events(id: Long, after: Long): Page<Event> =
        client.fetch<PageDto<EventDto>>("cracks/$id/events/?after=$after&limit=50").toDomain(EventDto::toDomain)

    /** Advance only after the collector has applied a contiguous batch. */
    override fun watch(id: Long, after: Long) = flow {
        var cursor = after
        var backoff = 1L
        var recover = false
        suspend fun apply(batch: List<Event>) {
            val fresh = batch.filter { it.position > cursor }
            if (fresh.isEmpty()) return
            check(fresh.withIndex().all { it.value.position == cursor + it.index + 1 })
            emit(fresh)
            cursor = fresh.last().position
        }
        while (currentCoroutineContext().isActive && client.signedIn) {
            if (recover) {
                client.me()
                do {
                    val page = events(id, cursor)
                    apply(page.results)
                    if (page.results.lastOrNull()?.type == "crack.ended") return@flow
                } while (page.after != null)
            }
            val socket = client.connect(id, cursor)
            try {
                // A reconnect can deliver a whole replay immediately after the ready frame.
                // Let the UI refresh each affected branch once for the replay.
                var replayThrough = cursor
                val pending = mutableListOf<Event>()
                for (frame in socket.incoming) {
                    if (frame !is Frame.Text) continue
                    val event = json.decodeFromString<EventDto>(frame.readText()).toDomain()
                    if (event.type == "ready") {
                        replayThrough = event.revision
                        emit(emptyList()); backoff = 1
                        continue
                    }
                    if (event.type == "sync_required") break
                    if (event.position <= cursor + pending.size) continue
                    if (event.position != cursor + pending.size + 1) break
                    if (event.type !in setOf("dish.created", "crack.created", "crack.ended")) break
                    pending += event
                    if (event.position >= replayThrough || event.type == "crack.ended") {
                        apply(pending.toList())
                        pending.clear()
                        if (event.type == "crack.ended") return@flow
                    }
                }
            } finally {
                socket.cancel()
            }
            recover = true
            delay(backoff * 1000 + Random.nextLong(350))
            backoff = (backoff * 2).coerceAtMost(30)
        }
    }
}
