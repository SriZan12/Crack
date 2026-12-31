package app.crack.domain

import kotlinx.coroutines.*
import kotlin.random.Random

data class ConversationUpdate(val root: Crack, val rows: List<Dish>, val events: List<Event>) {
    // Rebase on the latest page. A local hide or reply can finish during the fetch.
    fun merge(current: Discussion): Discussion {
        var updated = current.withRoot(root)
        for (line in rows) {
            if (current.lines[line.id]?.hidden != true) updated = updated.merge(line)
        }
        return updated
    }

    fun arrival(current: Discussion, updated: Discussion, member: Long?) =
        events.asReversed().firstNotNullOfOrNull { event ->
            event.dishId?.let { updated.lines[it] }?.takeIf {
                !it.hidden && it.author != null && it.author.id != member && it.id !in current.lines
            }?.id
        }
}

/** The caller owns cancellation. A cursor is acknowledged only after the consumer applies the batch. */
class ConversationSync(private val api: ConversationRepository, private val account: AccountRepository) {
    suspend fun monitor(
        id: Long, after: Long, snapshot: () -> Discussion?,
        offline: (Boolean) -> Unit, commit: (ConversationUpdate) -> Unit
    ) {
        var cursor = after
        var wait = 1L
        suspend fun accept(events: List<Event>) {
            val fresh = events.filter { it.position > cursor }
            if (fresh.isEmpty()) return
            check(fresh.withIndex().all { it.value.position == cursor + it.index + 1 })
            val current = snapshot()?.takeIf { it.root.id == id } ?: return
            val update = fetch(current, fresh)
            currentCoroutineContext().ensureActive()
            commit(update)
            cursor = fresh.last().position
        }
        fun checkFailure(e: Exception) {
            if (e is CancellationException || !account.signedIn ||
                (e as? RepositoryException)?.failure == Failure.Unavailable) throw e
        }
        while (currentCoroutineContext().isActive) {
            val root = snapshot()?.root?.takeIf { it.id == id } ?: return
            if (root.closed && cursor >= root.revision) {
                offline(false)
                return
            }
            try {
                api.watch(id, cursor).collect {
                    accept(it)
                    offline(false)
                    wait = 1
                }
                return
            } catch (e: Exception) {
                checkFailure(e)
                offline(true)
                val seconds = maxOf(wait, (e as? RepositoryException)?.waitSeconds ?: 0L)
                delay(seconds * 1000 + Random.nextLong(300))
                wait = (wait * 2).coerceAtMost(30)
                try {
                    accept(api.events(id, cursor).results)
                } catch (failure: Exception) {
                    checkFailure(failure)
                }
            }
        }
    }

    private suspend fun fetch(snapshot: Discussion, events: List<Event>): ConversationUpdate {
        val id = snapshot.root.id
        val root = api.crack(id)
        val changed = events.filter { it.dishId != null }.groupBy { it.parentId }
        val rows = mutableListOf<Dish>()
        for ((parent, group) in changed) {
            if (parent != null && parent in snapshot.lines) rows.add(api.dish(parent))
            if (parent in snapshot.pages) {
                val missing = group.mapNotNull { it.dishId }.filterNot { it in snapshot.lines }
                if (missing.size <= 4) {
                    for (dishId in missing) rows.add(api.dish(dishId))
                } else {
                    // Catch up to the oldest missed sibling without a request for every Dish.
                    // Leave the reader's existing "more" cursor intact.
                    val oldest = missing.min()
                    var before: Long? = null
                    do {
                        val page = api.children(id, parent, before, limit = 50)
                        rows.addAll(page.results)
                        before = page.before
                    } while (before != null && before > oldest)
                }
            }
        }
        return ConversationUpdate(root, rows, events)
    }
}
