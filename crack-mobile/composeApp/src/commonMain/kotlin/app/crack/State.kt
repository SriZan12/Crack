package app.crack

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlin.random.Random

enum class Screen { Starting, Welcome, Code, Home, Mine, Thread, Account, Hidden }
enum class Filter(val label: String, val query: String) {
    Open("Open", "open"), Ended("Ended", "ended"), All("All", "all")
}

private const val SAMPLE_SIZE = 10

internal fun Dish.canPreview(root: Long) =
    crackId == root && parentId == null && !hidden && author != null && !body.isNullOrBlank()

class CrackState(val api: CrackApi, private val scope: CoroutineScope) {
    var screen by mutableStateOf(Screen.Starting)
    var user by mutableStateOf<Member?>(null)
    var recovery by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var retry by mutableStateOf<(() -> Unit)?>(null)
    var homeFilter by mutableStateOf(Filter.Open)
    var mineFilter by mutableStateOf(Filter.Open)
    var feed by mutableStateOf<List<Crack>>(emptyList())
    var previews by mutableStateOf<Map<Long, Dish>>(emptyMap())
    var dishesMasked by mutableStateOf(false)
        private set
    private var revealed by mutableStateOf(emptySet<Long>())

    fun toggleDishes() {
        dishesMasked = !dishesMasked
        revealed = emptySet()
    }

    fun masked(dish: Dish) = dishesMasked && dish.id !in revealed
    fun reveal(dish: Dish) { revealed = revealed + dish.id }
    var feedVersion by mutableStateOf(0)
        private set
    var activityDish by mutableStateOf<Long?>(null)
    var confirmDiscard by mutableStateOf(false)
    var hasMore by mutableStateOf(false)
    var discussion by mutableStateOf<Discussion?>(null)
    var draft by mutableStateOf<Draft?>(null)
    var options by mutableStateOf<Target?>(null)
    var confirmEnd by mutableStateOf(false)
    var offline by mutableStateOf(false)
    var hidden by mutableStateOf<List<Receipt>>(emptyList())
    var hiddenBefore by mutableStateOf<Long?>(null)
    private var before: Long? = null
    private var recent = emptyList<Long>()
    private var threadFrom = Screen.Home
    private var profileFrom = Screen.Home
    var applied by mutableStateOf(0L)
        private set
    var focusDish by mutableStateOf<Long?>(null)


    fun dismiss() { message = null; retry = null }
    private fun reset() {
        screen = Screen.Welcome
        user = null; recovery = null; discussion = null; draft = null
        feed = emptyList(); previews = emptyMap(); hidden = emptyList(); options = null
        dishesMasked = false; revealed = emptySet()
        confirmEnd = false; confirmDiscard = false; activityDish = null; recent = emptyList(); hiddenBefore = null
        before = null; hasMore = false; applied = 0L; focusDish = null
        homeFilter = Filter.Open; mineFilter = Filter.Open
        offline = false; dismiss()
    }

    private fun error(e: Exception, again: (() -> Unit)? = null) {
        if (e is CancellationException) throw e
        if (api.session.value == null && screen != Screen.Welcome) reset()
        message = (e as? ApiError)?.message ?: "Couldn’t connect. Check your connection and try again."
        retry = if (screen == Screen.Welcome) null else again
    }

    private fun work(again: (() -> Unit)? = null, block: suspend () -> Unit) {
        if (busy) return
        busy = true; dismiss()
        scope.launch {
            try { block() } catch (e: Exception) { error(e, again) }
            finally { busy = false }
        }
    }

    fun start() {
        if (api.session.value == null) { reset(); return }
        work(::start) { user = api.me(); loadFeed(Screen.Home, Filter.Open) }
    }
    fun sign(action: String, name: String, password: String, avatar: String) = work {
        recovery = api.authenticate(action, name, password, avatar)
        user = api.session.value!!.user
        if (recovery != null) screen = Screen.Code
        else loadFeed(Screen.Home, Filter.Open)
    }
    fun savedCode() { recovery = null; showFeed(Screen.Home, Filter.Open) }
    fun logout() = work {
        try { api.logout() } finally { reset() }
    }

    fun account() {
        if (busy) return
        dismiss(); profileFrom = screen; screen = Screen.Account
    }
    fun saveProfile(name: String, avatar: String) = work {
        val changed = api.update(name, avatar)
        user = changed
        feed = feed.map { if (it.author.id == changed.id) it.copy(author = changed) else it }
        previews = previews.mapValues { (_, d) -> if (d.author?.id == changed.id) d.copy(author = changed) else d }
        screen = profileFrom
        if (screen == Screen.Thread) {
            val old = discussion ?: return@work
            discussion = old.copy(
                root = if (old.root.author.id == changed.id) old.root.copy(author = changed) else old.root,
                lines = old.lines.mapValues { (_, d) -> if (d.author?.id == changed.id) d.copy(author = changed) else d }
            )
        }
    }

    fun discard() {
        if (!busy && confirmDiscard) {
            confirmDiscard = false
            draft = null
            dismiss()
        }
    }

    fun back() {
        if (busy) return
        dismiss()
        when {
            options != null -> options = null
            confirmEnd -> confirmEnd = false
            confirmDiscard -> confirmDiscard = false
            draft != null -> {
                if (draft!!.text.isNotBlank() && !draft!!.closed) confirmDiscard = true
                else draft = null
            }
            screen == Screen.Hidden -> screen = Screen.Account
            screen == Screen.Account -> screen = profileFrom
            screen == Screen.Thread -> {
                val discussionBeforeExit = discussion
                val root = discussionBeforeExit?.root
                discussion = null; offline = false; focusDish = null
                activityDish = null
                val from = threadFrom
                val filter = if (from == Screen.Mine) mineFilter else homeFilter
                val previous = feed.firstOrNull { it.id == root?.id }
                val movedToEnded = from == Screen.Mine && root?.closed == true && previous?.closed == false
                if (root != null && previous != null && !movedToEnded) {
                    val latest = discussionBeforeExit.lines.values.asSequence().filter {
                        it.canPreview(root.id)
                    }.maxByOrNull { it.id }
                    previews = if (latest == null) previews - root.id else previews + (root.id to latest)
                    feed = feed.map { if (it.id == root.id) root else it }
                        .filter { filter == Filter.All || it.closed == (filter == Filter.Ended) }
                    screen = from
                } else showFeed(from,filter)
            }
            screen == Screen.Mine -> showFeed(Screen.Home, homeFilter)
        }
    }

    fun showFeed(to: Screen, filter: Filter, more: Boolean = false) {
        work({ showFeed(to, filter, more) }) { loadFeed(to, filter, more) }
    }

    private suspend fun sample(): Page<Crack> {
        // One extra result tells us whether to offer the chronological continuation.
        val limit = SAMPLE_SIZE + 1
        val first = api.random(recent, limit)
        if (first.results.size >= limit || recent.isEmpty()) return first
        val fill = api.random(first.results.map { it.id }, limit - first.results.size)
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
                        api.children(id, null, limit = 3).results.firstOrNull {
                            it.canPreview(id)
                        }?.let { id to it }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (api.session.value == null) throw e
                        null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }

    private suspend fun loadFeed(to: Screen, filter: Filter, more: Boolean = false) {
        val mine = to == Screen.Mine
        // Enter the feed immediately after sign-in or leaving a newly published thread.
        if (screen != Screen.Home && screen != Screen.Mine) {
            screen = to
            feed = emptyList()
            previews = emptyMap()
            hasMore = false
            before = null
        }
        // Commit a batch together. A slow or failed shuffle keeps the current jokes readable.
        val shuffle = !mine && filter == Filter.Open && !more
        val page = if (shuffle) sample() else api.history(mine, filter.query, if (more) before else null)
        val batch = if (shuffle) page.results.take(SAMPLE_SIZE) else page.results
        val visible = if (mine) emptyMap() else snippets(batch, page.previews)
        if (shuffle) recent = (recent + batch.map { it.id }).takeLast(60)
        if (mine) mineFilter = filter else homeFilter = filter
        before = page.before
        feed = if (more) (feed + batch).distinctBy { it.id } else batch
        previews = if (more) (previews - batch.map { it.id }.toSet()) + visible else visible
        hasMore = if (shuffle) page.results.size > SAMPLE_SIZE else page.before != null
        if (!more) {
            revealed = emptySet()
            feedVersion++
        }
        screen = to
    }

    fun open(root: Crack, write: Boolean = false, replyTo: Long? = null) {
        if (busy) return
        threadFrom = if (screen == Screen.Mine) Screen.Mine else Screen.Home
        work({ open(root, write, replyTo) }) { enter(root.id, write, replyTo) }
    }
    private suspend fun enter(id: Long, write: Boolean, replyTo: Long?) {
        val root = api.crack(id)
        val initial = api.children(id, null)
        // Hidden rows or new arrivals may push a visible preview off page one.
        val target = if (root.closed || replyTo == null) null else {
            val line = initial.results.firstOrNull { it.id == replyTo }
                ?: if (initial.before != null) {
                    try { api.dish(replyTo) }
                    catch (e: ApiError) { if (e.status == 404) null else throw e }
                } else null
            line?.takeIf { it.id == replyTo && it.canPreview(id) }
        }
        val thread = Discussion(root).page(null, initial)
        discussion = if (target == null) thread else thread.merge(target)
        applied = root.revision
        focusDish = null
        activityDish = null
        screen = Screen.Thread
        offline = false
        if (root.closed) return
        if (replyTo != null) {
            // A teaser can go stale. Never silently retarget a comeback to the root.
            if (target == null) {
                previews = previews - id
                message = "That Dish is no longer in view. Choose a reply in the thread."
            } else {
                draft = Draft(id, target.id)
                focusDish = target.id
            }
        } else if (write && root.author.id != user?.id) draft = Draft(root = id)
    }

    fun expand(parent: Long) {
        if (busy) return
        val d = discussion ?: return
        if (parent in d.expanded) discussion = d.copy(expanded = d.expanded - parent)
        else if (parent in d.pages) discussion = d.copy(expanded = d.expanded + parent)
        else loadPage(parent, null)
    }
    fun loadPage(parent: Long?, cursor: Long?) {
        val id = discussion?.root?.id ?: return
        work({ loadPage(parent, cursor) }) {
            val rows = api.children(id, parent, cursor)
            val d = discussion ?: return@work
            discussion = d.page(parent, rows).copy(
                expanded = if (parent == null) d.expanded else d.expanded + parent
            )
        }
    }

    fun write(root: Long? = null, parent: Long? = null) {
        if (busy || draft != null) return
        if (root != null) {
            val d = discussion ?: return
            if (d.root.closed || d.root.id != root) return
            if (parent == null && user?.id == d.root.author.id) return
            if (parent != null && d.lines[parent]?.hidden != false) return
        }
        dismiss()
        draft = Draft(root, parent)
    }
    fun send() {
        val pending = draft?.takeIf { it.valid } ?: return
        work {
            try {
                if (pending.root == null) {
                    val root = api.publish(pending)
                    // The same key can return an older Crack that already has Dishes.
                    // Keep the draft and retry key until its initial page has loaded.
                    val initial = if (root.directCount > 0) api.children(root.id, null) else Page<Dish>(emptyList())
                    threadFrom = if (screen == Screen.Mine) Screen.Mine else Screen.Home
                    if (threadFrom == Screen.Mine) mineFilter = if (root.closed) Filter.Ended else Filter.Open
                    discussion = Discussion(root).page(null, initial)
                    applied = root.revision; offline = false; screen = Screen.Thread
                } else {
                    val line = api.answer(pending)
                    val d = discussion ?: return@work
                    activityDish = null
                    focusDish = line.id
                    discussion = d.merge(line).copy(
                        expanded = if (line.parentId == null) d.expanded else d.expanded + line.parentId
                    )
                    draft = null
                    val root = api.crack(pending.root)
                    val parent = pending.parent?.let { api.dish(it) }
                    val siblings = if (parent != null && parent.id !in d.pages)
                        api.children(root.id, parent.id) else null
                    val latest = discussion ?: return@work
                    var updated = latest.copy(root = newer(latest.root, root))
                    if (parent != null) updated = updated.merge(parent)
                    if (siblings != null) updated = updated.page(parent?.id, siblings)
                    discussion = updated
                }
                draft = null
            } catch (e: ApiError) {
                if (e.code != "crack_ended") throw e
                draft = pending.copy(closed = true)
                val done = api.crack(pending.root!!)
                markClosed(done)
            }
        }
    }

    private fun newer(a: Crack, b: Crack) = if (a.revision > b.revision) a else b

    private fun markClosed(root: Crack) {
        discussion = discussion?.copy(root = root)
        confirmEnd = false
        activityDish = null
        confirmDiscard = false
        if (draft?.root == root.id) draft = draft?.copy(closed = true)
        if (threadFrom == Screen.Mine) mineFilter = Filter.Ended
    }

    fun end() {
        val root = discussion?.root ?: return
        if (root.closed || root.author.id != user?.id || !confirmEnd) return
        work { markClosed(api.end(root.id)) }
    }

    fun moderate(target: Target, reason: String?) = work {
        if (reason != null) api.flag(target, reason)
        api.flag(target)
        options = null
        if (target.crack != null) {
            feed = feed.filterNot { it.id == target.crack }
            previews = previews - target.crack
            if (screen == Screen.Thread) { discussion = null; screen = threadFrom }
        } else {
            val d = discussion ?: return@work
            val line = d.lines[target.dish] ?: return@work
            discussion = d.merge(line.copy(author = null, body = null, hidden = true))
            previews = previews - d.root.id
        }
        message = if (reason == null) "Hidden. Restore it from your account." else "Reported and hidden."
    }
    fun showHidden(more: Boolean = false) {
        work({ showHidden(more) }) {
            val page = api.hidden(if (more) hiddenBefore else null)
            hidden = if (more) hidden + page.results else page.results
            hiddenBefore = page.before; screen = Screen.Hidden
        }
    }
    fun restore(receipt: Receipt) = work {
        api.restore(receipt.id)
        hidden = hidden.filterNot { it.id == receipt.id }
        val d = discussion
        receipt.dishId?.takeIf { d != null && it in d.lines }?.let { id ->
            val line = api.dish(id)
            discussion = discussion?.merge(line)
        }
    }

    private fun unavailable(id: Long) {
        if (discussion?.root?.id != id) return
        discussion = null; screen = threadFrom; offline = false
        feed = feed.filterNot { it.id == id }; previews = previews - id
        options = null; confirmEnd = false; confirmDiscard = false; focusDish = null; activityDish = null
        if (draft?.root == id) draft = draft?.copy(closed = true)
        retry = null
        message = "This Crack is no longer available."
    }

    /** One subscription per visible, open thread. Called from a keyed LaunchedEffect. */
    suspend fun monitor(id: Long) {
        var wait = 1L
        while (currentCoroutineContext().isActive && discussion?.root?.id == id &&
            screen == Screen.Thread) {
            val root = discussion?.root ?: return
            if (root.closed && applied >= root.revision) { offline = false; return }
            try {
                api.watch(id, applied).collect { events ->
                    if (events.isNotEmpty()) accept(id,events)
                    offline = false; wait = 1
                }
                return
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (api.session.value == null) { reset(); return }
                if (e is ApiError && e.status == 404) return unavailable(id)
                offline = true
                val seconds = maxOf(wait, (e as? ApiError)?.waitSeconds ?: 0L)
                delay(seconds * 1000 + Random.nextLong(300))
                wait = (wait * 2).coerceAtMost(30)
                // REST remains usable while live delivery is unavailable.
                try {
                    val batch = api.events(id,applied)
                    if (batch.results.isNotEmpty()) accept(id,batch.results)
                } catch (cancel: CancellationException) { throw cancel }
                catch (failure: Exception) {
                    if (api.session.value == null) { reset(); return }
                    if (failure is ApiError && failure.status == 404) return unavailable(id)
                }
            }
        }
    }

    private suspend fun accept(id: Long, events: List<Event>) {
        if (discussion?.root?.id != id) return
        val fresh = events.filter { it.position > applied }
        if (fresh.isEmpty()) return
        check(fresh.withIndex().all { it.value.position == applied + it.index + 1 })
        applyEvents(id,fresh)
        applied = fresh.last().position
    }

    private suspend fun applyEvents(id: Long, events: List<Event>) {
        val snapshot = discussion ?: return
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
        val current = discussion?.takeIf { it.root.id == id } ?: return
        var updated = current.copy(root = newer(current.root, root))
        for (line in rows) {
            if (current.lines[line.id]?.hidden != true) updated = updated.merge(line)
        }
        discussion = updated
        // Only offer a jump for incoming posts that are actually in a loaded branch.
        val arrival = events.asReversed().firstNotNullOfOrNull { event ->
            event.dishId?.let { updated.lines[it] }?.takeIf {
                !it.hidden && it.author != null && it.author.id != user?.id && it.id !in current.lines
            }
        }
        if (arrival != null) activityDish = arrival.id
        if (root.closed) markClosed(root)
    }
}
