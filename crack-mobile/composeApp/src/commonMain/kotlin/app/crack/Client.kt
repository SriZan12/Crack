package app.crack

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.random.Random

interface CredentialStore {
    fun read(): String?
    fun write(value: String?): Boolean
}

class MemoryStore : CredentialStore {
    private var current: String? = null
    override fun read() = current
    override fun write(value: String?): Boolean { current = value; return true }
}

class ApiError(val status: Int, val code: String, message: String, val waitSeconds: Long = 0) :
    Exception(message)

private val json = Json { ignoreUnknownKeys = true }
private fun fields(vararg entries: Pair<String, String>) =
    buildJsonObject { entries.forEach { put(it.first, it.second) } }

fun appClient() = HttpClient {
    followRedirects = false
    install(WebSockets)
    install(HttpTimeout) { requestTimeoutMillis = 18_000; connectTimeoutMillis = 10_000 }
}

class CrackApi(
    origin: String, private val storage: CredentialStore,
    private val http: HttpClient = appClient()
) {
    private val base = origin.trimEnd('/')
    private val lock = Mutex()
    val session = MutableStateFlow(storage.read()?.let {
        runCatching { json.decodeFromString<Session>(it) }.getOrNull()
    })
    init {
        val url = Url(base)
        require(url.protocol == URLProtocol.HTTPS ||
            (url.protocol == URLProtocol.HTTP && url.host in setOf("127.0.0.1", "localhost", "10.0.2.2"))) {
            "Use a secure API origin or a local development server."
        }
        require(url.user == null && url.password == null && url.encodedPath in listOf("", "/") &&
            url.parameters.isEmpty() && url.fragment.isEmpty())
    }
    fun close() = http.close()

    private fun save(value: Session?) {
        val safe = value?.copy(recoveryCode = null)
        val stored = storage.write(safe?.let { json.encodeToString(it) })
        session.value = if (stored) safe else null
        if (!stored) throw ApiError(0, "storage", "Couldn’t update secure storage. Please sign in again.")
    }

    private suspend fun exchange(
        path: String, method: HttpMethod, token: String? = null,
        data: JsonObject? = null, key: String? = null
    ): String {
        val response = http.request("$base/api/v1/$path") {
            this.method = method
            if (token != null) bearerAuth(token)
            if (key != null) header("Idempotency-Key", key)
            if (data != null) { contentType(ContentType.Application.Json); setBody(data.toString()) }
        }
        val raw = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val p = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            val code = p?.get("code")?.jsonPrimitive?.contentOrNull ?: "server"
            val field = (p?.get("fields") as? JsonObject)?.entries?.firstOrNull()
            val help = field?.let {
                val value = (it.value as? JsonArray)?.firstOrNull() ?: it.value
                (value as? JsonPrimitive)?.contentOrNull
            }
            val wait = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull() ?: 0
            val summary = if (response.status.value == 429) "Slow down a little. Try again in ${wait.coerceAtLeast(1)}s."
                else help ?: p?.get("detail")?.jsonPrimitive?.contentOrNull ?: "The server is unavailable. Try again."
            throw ApiError(response.status.value, code, summary, wait)
        }
        return raw
    }

    private fun signedIn() = session.value ?: throw ApiError(401, "expired", "Please sign in again.")

    suspend fun authenticate(action: String, name: String, password: String, face: String): String? =
        lock.withLock {
            require(action in setOf("register", "login", "recover"))
            val payload = buildJsonObject {
                put(if (action == "recover") "recovery_code" else "username", name.trim())
                put("password", password)
                if (action == "register") put("avatar", face)
            }
            val result = json.decodeFromString<Session>(exchange("auth/$action/", HttpMethod.Post, data = payload))
            save(result)
            result.recoveryCode
        }

    private suspend fun rotate(stale: Session): Session = lock.withLock {
        val current = signedIn()
        if (current.user.id != stale.user.id) throw CancellationException("Account changed")
        if (current.access != stale.access) return@withLock current
        try {
            val fresh = exchange("auth/refresh/", HttpMethod.Post, data = fields("refresh" to stale.refresh))
            save(json.decodeFromString<Session>(fresh))
            signedIn()
        } catch (e: Exception) {
            // A lost refresh response can mean the old pair was consumed. Never retry it.
            if (e is ApiError && e.status == 429) throw e
            save(null)
            throw ApiError(401, "expired", "Your session ended. Sign in again.")
        }
    }

    private suspend fun request(path: String, method: HttpMethod = HttpMethod.Get,
                                data: JsonObject? = null, key: String? = null): String {
        val before = signedIn()
        return try { exchange(path, method, before.access, data, key) }
        catch (e: ApiError) {
            if (e.status != 401) throw e
            exchange(path, method, rotate(before).access, data, key)
        }
    }

    suspend fun me(): Member = json.decodeFromString(request("me/"))
    suspend fun update(name: String, face: String): Member {
        val user = json.decodeFromString<Member>(request("me/", HttpMethod.Patch,
            fields("username" to name.trim(), "avatar" to face)))
        lock.withLock { save(signedIn().copy(user = user)) }
        return user
    }

    suspend fun logout() {
        try { request("auth/logout/", HttpMethod.Post) }
        finally { withContext(NonCancellable) { lock.withLock { save(null) } } }
    }

    suspend fun random(recent: List<Long>, limit: Int = 2): List<Crack> {
        val skip = recent.takeLast(100).joinToString("") { "&exclude=$it" }
        return json.decodeFromString<Page<Crack>>(request("discover/?limit=$limit$skip")).results
    }
    suspend fun history(mine: Boolean, status: String, before: Long? = null): Page<Crack> {
        val prefix = if (mine) "me/" else ""
        return json.decodeFromString(request("${prefix}cracks/?status=$status" + (before?.let { "&before=$it" } ?: "")))
    }
    suspend fun crack(id: Long): Crack = json.decodeFromString(request("cracks/$id/"))
    suspend fun dish(id: Long): Dish = json.decodeFromString(request("dishes/$id/"))
    suspend fun children(root: Long, parent: Long?, before: Long? = null, limit: Int = 20): Page<Dish> {
        val path = if (parent == null) "cracks/$root/dishes/" else "dishes/$parent/replies/"
        return json.decodeFromString(request("$path?limit=$limit" + (before?.let { "&before=$it" } ?: "")))
    }
    suspend fun publish(draft: Draft): Crack {
        require(draft.valid && draft.root == null)
        return json.decodeFromString(request("cracks/", HttpMethod.Post,
            fields("body" to draft.text.trim()), draft.key))
    }
    suspend fun answer(draft: Draft): Dish {
        require(draft.valid && draft.root != null)
        val data = buildJsonObject {
            put("body", draft.text.trim())
            draft.parent?.let { put("parent_id", it) }
        }
        return json.decodeFromString(request("cracks/${draft.root}/dishes/", HttpMethod.Post, data, draft.key))
    }
    suspend fun end(id: Long): Crack = json.decodeFromString(request("cracks/$id/end/", HttpMethod.Post))
    suspend fun flag(target: Target, reason: String? = null): Receipt {
        val data = buildJsonObject {
            target.crack?.let { put("crack_id", it) }
            target.dish?.let { put("dish_id", it) }
            reason?.let { put("reason", it.trim()) }
        }
        return json.decodeFromString(request(if (reason == null) "hidden/" else "reports/", HttpMethod.Post, data))
    }
    suspend fun hidden(before: Long? = null): Page<Receipt> =
        json.decodeFromString(request("hidden/" + (before?.let { "?before=$it" } ?: "")))
    suspend fun restore(id: Long) { request("hidden/$id/", HttpMethod.Delete) }
    suspend fun events(id: Long, after: Long): Page<Event> =
        json.decodeFromString(request("cracks/$id/events/?after=$after&limit=50"))

    /** Advance only after the collector has applied a contiguous batch. */
    fun watch(id: Long, after: Long) = flow {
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
        while (currentCoroutineContext().isActive && session.value != null) {
            if (recover) {
                me()
                do {
                    val page = events(id, cursor)
                    apply(page.results)
                    if (page.results.lastOrNull()?.type == "crack.ended") return@flow
                } while (page.after != null)
            }
            val current = signedIn()
            val socket = http.webSocketSession(urlString =
                "ws${base.removePrefix("http")}/ws/v1/cracks/$id/?after=$cursor") {
                bearerAuth(current.access)
            }
            try {
                // A reconnect can deliver a whole replay immediately after the ready frame.
                // Let the UI refresh each affected branch once for the replay.
                var replayThrough = cursor
                val pending = mutableListOf<Event>()
                for (frame in socket.incoming) {
                    if (frame !is Frame.Text) continue
                    val event = json.decodeFromString<Event>(frame.readText())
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
