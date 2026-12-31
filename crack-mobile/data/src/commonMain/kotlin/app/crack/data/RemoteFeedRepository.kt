package app.crack.data

import app.crack.domain.*

internal class RemoteFeedRepository(private val client: SessionClient) : FeedRepository {
    override suspend fun random(recent: List<Long>, limit: Int): Page<Crack> {
        val skip = recent.takeLast(100).joinToString("") { "&exclude=$it" }
        return client.fetch<PageDto<CrackDto>>("discover/?limit=$limit$skip").toDomain(CrackDto::toDomain)
    }

    override suspend fun history(mine: Boolean, filter: Filter, before: Long?): Page<Crack> {
        val prefix = if (mine) "me/" else ""
        val cursor = before?.let { "&before=$it" }.orEmpty()
        return client.fetch<PageDto<CrackDto>>("${prefix}cracks/?status=${filter.name.lowercase()}$cursor")
            .toDomain(CrackDto::toDomain)
    }
}
