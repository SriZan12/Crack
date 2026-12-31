package app.crack.presentation

import app.crack.domain.*

sealed interface HomeAction : AppAction {
    data class Load(val to: Screen, val filter: Filter, val more: Boolean = false) : HomeAction {
        init { require(to == Screen.Home || to == Screen.Mine) }
    }
    data object ToggleDishes : HomeAction
    data class Reveal(val dish: Dish) : HomeAction
}

data class HomeUiState(
    val homeFilter: Filter = Filter.Open,
    val mineFilter: Filter = Filter.Open,
    val feed: List<Crack> = emptyList(),
    val previews: Map<Long, Dish> = emptyMap(),
    val hasMore: Boolean = false,
    val feedVersion: Int = 0,
    val dishesMasked: Boolean = false,
    val revealed: Set<Long> = emptySet()
) {
    fun masked(dish: Dish) = dishesMasked && dish.id !in revealed
    fun filter(screen: Screen) = if (screen == Screen.Mine) mineFilter else homeFilter
}

/** Home and My cracks share one visible list, with independent filter selections. */
class HomeViewModel(private val loadFeed: LoadFeed, initial: HomeUiState = HomeUiState()) :
    FeatureViewModel<HomeUiState>(initial) {
    private var before: Long? = null
    private var recent = emptyList<Long>()

    internal fun reset() {
        before = null
        recent = emptyList()
        replace(HomeUiState())
    }

    internal fun toggle() = update { it.copy(dishesMasked = !it.dishesMasked, revealed = emptySet()) }
    internal fun reveal(dish: Dish) = update { it.copy(revealed = it.revealed + dish.id) }
    internal fun mine(filter: Filter) = update { it.copy(mineFilter = filter) }

    internal suspend fun load(action: HomeAction.Load, entering: Boolean) {
        val (to, filter, more) = action
        val mine = to == Screen.Mine
        if (entering) {
            before = null
            update { it.copy(feed = emptyList(), previews = emptyMap(), hasMore = false) }
        }
        // Commit a batch together so a failed shuffle leaves the old strip readable.
        val batch = loadFeed(mine, filter, recent, more, before)
        before = batch.before
        recent = batch.recent
        update { old ->
            old.copy(
                homeFilter = if (mine) old.homeFilter else filter,
                mineFilter = if (mine) filter else old.mineFilter,
                feed = if (more) (old.feed + batch.cracks).distinctBy { it.id } else batch.cracks,
                previews = if (more) (old.previews - batch.cracks.map { it.id }.toSet()) + batch.previews
                    else batch.previews,
                hasMore = batch.hasMore,
                revealed = if (more) old.revealed else emptySet(),
                feedVersion = if (more) old.feedVersion else old.feedVersion + 1
            )
        }
    }

    internal fun removePreview(id: Long) = update { it.copy(previews = it.previews - id) }
    internal fun remove(id: Long) = update { old ->
        old.copy(feed = old.feed.filterNot { it.id == id }, previews = old.previews - id)
    }

    internal fun rename(user: Member) = update { old ->
        old.copy(
            feed = old.feed.map { if (it.author.id == user.id) it.copy(author = user) else it },
            previews = old.previews.mapValues { (_, d) -> if (d.author?.id == user.id) d.copy(author = user) else d }
        )
    }

    /** False means a publish or change of tab needs a fresh page. */
    internal fun reconcile(from: Screen, discussion: Discussion): Boolean {
        val root = discussion.root
        val previous = current.feed.firstOrNull { it.id == root.id } ?: return false
        if (from == Screen.Mine && root.closed && !previous.closed) return false
        val latest = discussion.lines.values.filter { it.canPreview(root.id) }.maxByOrNull { it.id }
        update { old ->
            val filter = old.filter(from)
            old.copy(
                previews = if (latest == null) old.previews - root.id else old.previews + (root.id to latest),
                feed = old.feed.map { if (it.id == root.id) root else it }
                    .filter { filter == Filter.All || it.closed == (filter == Filter.Ended) }
            )
        }
        return true
    }
}
