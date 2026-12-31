package app.crack

import app.crack.domain.*
import app.crack.data.CrackBackend
import app.crack.presentation.*

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.*
import kotlin.time.measureTime

class RecoveryTest {
    private fun withMembers(count: Int, block: suspend CoroutineScope.(List<CrackBackend>) -> Unit) {
        val origin = System.getenv("CRACK_TEST_ORIGIN")
        assumeTrue("Supply a dedicated local test server", origin != null)
        require(origin.startsWith("http://127.0.0.1:") || origin == "https://127.0.0.1:18443")
        runBlocking {
            withTimeout(180_000) {
                val clients = List(count) { testBackend(origin) }
                try {
                    clients.forEachIndexed { i, api ->
                        api.account.authenticate(AuthMode.Register, "qa" + requestId().take(8), requestId(), avatars[i % avatars.size])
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
        val root = owner.conversations.publish(pending) // The original response never reached the UI.
        val reply = guest.conversations.answer(Draft(root.id, text = "That makes two of us."))
        owner.conversations.end(root.id)
        val state = testModel(owner, this, owner.account.me(), Screen.Mine, draft = pending)
        state.dispatch(ComposerAction.Send)
        while (state.state.value.busy) delay(10)
        val restored = assertNotNull(state.thread.state.value.discussion)
        assertEquals(root.id, restored.root.id)
        assertTrue(restored.root.closed)
        assertEquals(1, restored.root.directCount)
        assertEquals(reply.id, restored.lines.values.singleOrNull()?.id)
        assertEquals(Filter.Ended, state.home.state.value.mineFilter)
        assertEquals(3L, state.thread.state.value.applied)
        assertNull(state.composer.state.value.draft)
    }

    @Test fun concurrentDishesAndLongOfflineReplay() = withMembers(5) { clients ->
        val author = clients.first()
        val guests = clients.drop(1)
        val root = author.conversations.publish(Draft(text = "I asked for a quiet night in."))
        val state = testModel(author, this, author.account.me(), Screen.Home)
        state.dispatch(ConversationAction.Open(root))
        while (state.state.value.busy) delay(10)
        assertEquals(1L, state.thread.state.value.applied)

        // A double submission must consume a single position, even with overlapping requests.
        val draft = Draft(root.id, text = "The neighbors heard that.")
        val duplicate = List(2) { async { guests.first().conversations.answer(draft) } }.awaitAll()
        assertEquals(duplicate.first().id, duplicate.last().id)
        val writes = mutableListOf<Long>()
        val posted = mutableListOf(duplicate.first())
        repeat(25) { round ->
            val wave = guests.mapIndexed { i, api ->
                async {
                    val joke = Draft(root.id, text = "Table $i, round $round.")
                    lateinit var reply: Dish
                    val elapsed = measureTime { reply = api.conversations.answer(joke) }
                    reply to elapsed.inWholeMicroseconds
                }
            }.awaitAll()
            wave.forEach { (reply, micros) -> posted += reply; writes += micros }
        }
        assertEquals((2L..102L).toList(), posted.map { it.position }.sorted())
        val comeback = author.conversations.answer(Draft(root.id, duplicate.first().id, "I said quiet."))
        val reads = List(30) {
            measureTime { assertEquals(102, author.conversations.crack(root.id).totalCount) }.inWholeMicroseconds
        }
        val done = author.conversations.end(root.id)
        assertEquals(104L, done.revision)
        // Backlog exceeds the live replay limit of 100. It must finish via paged REST.
        val seen = mutableListOf<Event>()
        val watcher = launch {
            guests.last().conversations.watch(root.id, 1).collect { seen.addAll(it) }
        }
        withTimeout(45_000) { while (seen.lastOrNull()?.type != "crack.ended") delay(20) }
        assertEquals((2L..104L).toList(), seen.map { it.position })
        assertTrue(withTimeoutOrNull(5_000) { watcher.join(); true } == true,
            "The socket reopened after REST had already delivered crack.ended")
        withTimeout(75_000) { state.monitor(root.id) }
        assertEquals(done.revision, state.thread.state.value.applied)
        assertTrue(state.thread.state.value.discussion!!.root.closed)
        assertFalse(state.thread.state.value.offline)
        while (true) {
            val before = state.thread.state.value.discussion!!.pages[null] ?: break
            state.dispatch(ConversationAction.LoadPage(null, before))
            while (state.state.value.busy) delay(10)
            assertNull(state.state.value.message)
        }
        assertEquals(posted.map { it.id }.toSet(), state.thread.state.value.discussion!!.lines.keys)
        state.dispatch(ConversationAction.Expand(duplicate.first().id))
        while (state.state.value.busy) delay(10)
        assertEquals(comeback.id, state.thread.state.value.discussion!!.lines[comeback.id]?.id)
        assertEquals(102, state.thread.state.value.discussion!!.rows().size)
        System.getenv("CRACK_QA_TIMINGS")?.let { path ->
            File(path).writeText("operation,microseconds\n" +
                writes.joinToString("") { "dish_post,$it\n" } +
                reads.joinToString("") { "crack_get,$it\n" })
        }
    }
}
