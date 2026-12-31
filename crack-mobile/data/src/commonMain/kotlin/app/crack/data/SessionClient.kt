package app.crack.data

import app.crack.domain.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

class ApiError(val status: Int, val code: String, message: String? = null, waitSeconds: Long = 0) :
    RepositoryException(when {
        code == "crack_ended" -> Failure.Closed
        code == "storage" -> Failure.Storage
        status == 401 -> Failure.Expired
        status == 404 -> Failure.Unavailable
        status == 429 -> Failure.RateLimited
        else -> Failure.Rejected
    }, message, waitSeconds)

internal val json = Json { ignoreUnknownKeys = true }
internal fun fields(vararg entries: Pair<String, String>) =
    buildJsonObject { entries.forEach { put(it.first, it.second) } }

/** Single owner of credentials, refresh serialization and authenticated transports. */
internal class SessionClient(
    origin: String, read: () -> String?, private val write: (String?) -> Boolean,
    private val http: HttpClient
) : AccountRepository {
    private val base = origin.trimEnd('/')
    private val lock = Mutex()
    private val session = MutableStateFlow(read()?.let {
        runCatching { json.decodeFromString<SessionDto>(it) }.getOrNull()
    })
    override val signedIn get() = session.value != null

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

    private fun save(value: SessionDto?) {
        val safe = value?.copy(recoveryCode = null)
        val stored = write(safe?.let { json.encodeToString(it) })
        session.value = if (stored) safe else null
        if (!stored) throw ApiError(0, "storage")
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
            val summary = help ?: p?.get("detail")?.jsonPrimitive?.contentOrNull
            throw ApiError(response.status.value, code, summary, wait)
        }
        return raw
    }

    private fun signedIn() = session.value ?: throw ApiError(401, "expired")

    override suspend fun authenticate(mode: AuthMode, name: String, password: String, face: String): SignIn =
        lock.withLock {
            val action = mode.name.lowercase()
            val payload = buildJsonObject {
                put(if (mode == AuthMode.Recover) "recovery_code" else "username", name.trim())
                put("password", password)
                if (mode == AuthMode.Register) put("avatar", face)
            }
            val result = json.decodeFromString<SessionDto>(exchange("auth/$action/", HttpMethod.Post, data = payload))
            save(result)
            SignIn(result.user.toDomain(), result.recoveryCode)
        }

    private suspend fun rotate(stale: SessionDto): SessionDto = lock.withLock {
        val current = signedIn()
        if (current.user.id != stale.user.id) throw CancellationException("Account changed")
        if (current.access != stale.access) return@withLock current
        try {
            val fresh = exchange("auth/refresh/", HttpMethod.Post, data = fields("refresh" to stale.refresh))
            save(json.decodeFromString<SessionDto>(fresh))
            signedIn()
        } catch (e: Exception) {
            // A lost refresh response can mean the old pair was consumed. Never retry it.
            if (e is ApiError && e.status == 429) throw e
            save(null)
            throw ApiError(401, "expired")
        }
    }

    suspend inline fun <reified T> fetch(
        path: String, method: HttpMethod = HttpMethod.Get, data: JsonObject? = null, key: String? = null
    ): T = json.decodeFromString(request(path, method, data, key))

    suspend fun request(
        path: String, method: HttpMethod = HttpMethod.Get, data: JsonObject? = null, key: String? = null
    ): String {
        val before = signedIn()
        return try { exchange(path, method, before.access, data, key) }
        catch (e: ApiError) {
            if (e.status != 401) throw e
            exchange(path, method, rotate(before).access, data, key)
        }
    }

    override suspend fun me() = fetch<MemberDto>("me/").toDomain()
    override suspend fun update(name: String, face: String): Member {
        val user = fetch<MemberDto>("me/", HttpMethod.Patch,
            fields("username" to name.trim(), "avatar" to face))
        lock.withLock { save(signedIn().copy(user = user)) }
        return user.toDomain()
    }

    override suspend fun logout() {
        try { request("auth/logout/", HttpMethod.Post) }
        finally { withContext(NonCancellable) { lock.withLock { save(null) } } }
    }

    suspend fun connect(id: Long, cursor: Long) = http.webSocketSession(
        urlString = "ws${base.removePrefix("http")}/ws/v1/cracks/$id/?after=$cursor"
    ) {
        bearerAuth(signedIn().access)
    }
}
