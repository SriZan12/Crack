package app.crack.data

import app.crack.domain.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets

private fun appClient() = HttpClient {
    followRedirects = false
    install(WebSockets)
    install(HttpTimeout) { requestTimeoutMillis = 18_000; connectTimeoutMillis = 10_000 }
}

class CrackBackend(origin: String, read: () -> String?, write: (String?) -> Boolean, http: HttpClient, environment: String? = null) {
    constructor(origin: String, read: () -> String?, write: (String?) -> Boolean, environment: String? = null) :
        this(origin, read, write, appClient(), environment)

    private val client = SessionClient(origin, read, write, http, environment)
    val account: AccountRepository = client
    val feed: FeedRepository = RemoteFeedRepository(client)
    val conversations: ConversationRepository = RemoteConversationRepository(client)
    val moderation: ModerationRepository = RemoteModerationRepository(client)

    fun close() = client.close()
}
