package app.crack.data

import app.crack.domain.*
import app.crack.domain.Target
import kotlinx.serialization.json.*
import io.ktor.http.HttpMethod

internal class RemoteModerationRepository(private val client: SessionClient) : ModerationRepository {
    override suspend fun flag(target: Target, reason: String?): Receipt {
        val data = buildJsonObject {
            target.crack?.let { put("crack_id", it) }
            target.dish?.let { put("dish_id", it) }
            reason?.let { put("reason", it.trim()) }
        }
        val path = if (reason == null) "hidden/" else "reports/"
        return client.fetch<ReceiptDto>(path, HttpMethod.Post, data).toDomain()
    }

    override suspend fun hidden(before: Long?): Page<Receipt> =
        client.fetch<PageDto<ReceiptDto>>("hidden/" + before?.let { "?before=$it" }.orEmpty())
            .toDomain(ReceiptDto::toDomain)

    override suspend fun restore(id: Long) { client.request("hidden/$id/", HttpMethod.Delete) }
}
