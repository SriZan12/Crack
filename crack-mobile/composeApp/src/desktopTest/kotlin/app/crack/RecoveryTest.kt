package app.crack

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.*
import kotlin.time.measureTime

class RecoveryTest {
    private fun withMembers(count: Int, block: suspend CoroutineScope.(List<CrackApi>) -> Unit) {
        val origin = System.getenv("CRACK_TEST_ORIGIN")
        assumeTrue("Supply a dedicated local test server", origin != null)
        require(origin.startsWith("http://127.0.0.1:") || origin == "https://127.0.0.1:18443")
        runBlocking {
            withTimeout(180_000) {
                val clients = List(count) { CrackApi(origin, MemoryStore()) }
                try {
                    clients.forEachIndexed { i, api ->
                        api.authenticate("register", "qa" + requestId().take(8), requestId(), avatars[i % avatars.size])
                    }
                    block(clients)
                } finally {
                    clients.forEach { it.close() }
                }
            }
        }
    }

    @Test fun committedPublishRetryRestoresExistingConversation() = withMembers(2) { (owner, guest) ->
        val pending = Draft(text = "I promise I only posted this once.")
        val root = owner.publish(pending) // The original response never reached the UI.
        val reply = guest.answer(Draft(root.id, text = "That makes two of us."))
        owner.end(root.id)
        val state = CrackState(owner, this)
        state.user = owner.me()
        state.screen = Screen.Mine
        state.draft = pending
        state.send()
        while (state.busy) delay(10)
        val restored = assertNotNull(state.discussion)
        assertEquals(root.id, restored.root.id)
        assertTrue(restored.root.closed)
        assertEquals(1, restored.root.directCount)
        assertEquals(reply.id, restored.lines.values.singleOrNull()?.id)
        assertEquals(Filter.Ended, state.mineFilter)
        assertEquals(3L, state.applied)
        assertNull(state.draft)
    }

    @Test fun concurrentDishesAndLongOfflineReplay() = withMembers(5) { clients ->
        val author = clients.first()
        val guests = clients.drop(1)
        val root = author.publish(Draft(text = "I asked for a quiet night in."))
        val state = CrackState(author, this)
        state.user = author.me()
        state.screen = Screen.Home
        state.open(root)
        while (state.busy) delay(10)
        assertEquals(1L, state.applied)

        // A double submission must consume a single position, even with overlapping requests.
        val draft = Draft(root.id, text = "The neighbors heard that.")
        val duplicate = List(2) { async { guests.first().answer(draft) } }.awaitAll()
        assertEquals(duplicate.first().id, duplicate.last().id)
        val writes = mutableListOf<Long>()
        val posted = mutableListOf(duplicate.first())
        repeat(25) { round ->
            val wave = guests.mapIndexed { i, api ->
                async {
                    val joke = Draft(root.id, text = "Table $i, round $round.")
                    lateinit var reply: Dish
                    val elapsed = measureTime { reply = api.answer(joke) }
                    reply to elapsed.inWholeMicroseconds
                }
            }.awaitAll()
            wave.forEach { (reply, micros) -> posted += reply; writes += micros }
        }
        assertEquals((2L..102L).toList(), posted.map { it.position }.sorted())
        val comeback = author.answer(Draft(root.id, duplicate.first().id, "I said quiet."))
        val reads = List(30) {
            measureTime { assertEquals(102, author.crack(root.id).totalCount) }.inWholeMicroseconds
        }
        val done = author.end(root.id)
        assertEquals(104L, done.revision)
        // Backlog exceeds the live replay limit of 100. It must finish via paged REST.
        val seen = mutableListOf<Event>()
        val watcher = launch {
            guests.last().watch(root.id, 1).collect { seen.addAll(it) }
        }
        withTimeout(45_000) { while (seen.lastOrNull()?.type != "crack.ended") delay(20) }
        assertEquals((2L..104L).toList(), seen.map { it.position })
        assertTrue(withTimeoutOrNull(5_000) { watcher.join(); true } == true,
            "The socket reopened after REST had already delivered crack.ended")
        withTimeout(75_000) { state.monitor(root.id) }
        assertEquals(done.revision, state.applied)
        assertTrue(state.discussion!!.root.closed)
        assertFalse(state.offline)
        while (true) {
            val before = state.discussion!!.pages[null] ?: break
            state.loadPage(null, before)
            while (state.busy) delay(10)
            assertNull(state.message)
        }
        assertEquals(posted.map { it.id }.toSet(), state.discussion!!.lines.keys)
        state.expand(duplicate.first().id)
        while (state.busy) delay(10)
        assertEquals(comeback.id, state.discussion!!.lines[comeback.id]?.id)
        assertEquals(102, state.discussion!!.rows().size)
        System.getenv("CRACK_QA_TIMINGS")?.let { path ->
            File(path).writeText("operation,microseconds\n" +
                writes.joinToString("") { "dish_post,$it\n" } +
                reads.joinToString("") { "crack_get,$it\n" })
        }
    }
}
