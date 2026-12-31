package app.crack.domain

import kotlinx.coroutines.*

data class FeedBatch(
    val cracks: List<Crack>,
    val previews: Map<Long, Dish>,
    val before: Long?,
    val hasMore: Boolean,
    val recent: List<Long>
)

private const val SAMPLE_SIZE = 10

fun Dish.canPreview(root: Long) =
    crackId == root && parentId == null && !hidden && author != null && !body.isNullOrBlank()

class LoadFeed(
    private val feed: FeedRepository,
    private val conversations: ConversationRepository,
    private val account: AccountRepository
) {
    suspend operator fun invoke(
        mine: Boolean, filter: Filter, recent: List<Long>, more: Boolean = false, before: Long? = null
    ): FeedBatch {
        val shuffle = !mine && filter == Filter.Open && !more
        val page = if (shuffle) sample(recent) else feed.history(mine, filter, if (more) before else null)
        val batch = if (shuffle) page.results.take(SAMPLE_SIZE) else page.results
        return FeedBatch(
            batch, if (mine) emptyMap() else snippets(batch, page.previews), page.before,
            if (shuffle) page.results.size > SAMPLE_SIZE else page.before != null,
            if (shuffle) (recent + batch.map { it.id }).takeLast(60) else recent
        )
    }

    private suspend fun sample(recent: List<Long>): Page<Crack> {
        // One extra result tells us whether to offer the chronological continuation.
        val limit = SAMPLE_SIZE + 1
        val first = feed.random(recent, limit)
        if (first.results.size >= limit || recent.isEmpty()) return first
        val fill = feed.random(first.results.map { it.id }, limit - first.results.size)
        return Page(first.results + fill.results, previews = first.previews?.plus(fill.previews.orEmpty()))
    }

    private suspend fun snippets(batch: List<Crack>, lines: List<Dish>?): Map<Long, Dish> {
        val roots = batch.filter { it.directCount > 0 }.map { it.id }.toSet()
        if (lines != null) {
            return lines.filter { it.crackId in roots && it.canPreview(it.crackId) }
                .associateBy { it.crackId }
        }
        // During a rolling upgrade, keep the old two-request cap for legacy servers.
        return coroutineScope {
            roots.take(2).map { id ->
                async {
                    try {
                        conversations.children(id, null, limit = 3).results.firstOrNull {
                            it.canPreview(id)
                        }?.let { id to it }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (!account.signedIn) throw e
                        null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }
}
