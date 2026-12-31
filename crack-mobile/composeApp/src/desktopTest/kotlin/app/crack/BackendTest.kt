package app.crack

import app.crack.domain.*
import app.crack.domain.Target
import app.crack.data.CrackBackend
import app.crack.data.ApiError

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assume.assumeTrue
import kotlin.test.*

class BackendTest {
    @Test fun threeMembersAndReplay() {
        val origin = System.getenv("CRACK_TEST_ORIGIN")
        assumeTrue("Supply a dedicated local test server",origin != null)
        require(origin.startsWith("http://127.0.0.1:") || origin == "https://127.0.0.1:18443")
        runBlocking {
            withTimeout(150_000) {
                val clients = List(3) { testBackend(origin) }
                val (a,b,c) = clients
                val suffix = requestId().take(7)
                val key = requestId()
                try {
                    clients.forEachIndexed { i, client ->
                        assertNotNull(client.account.authenticate(AuthMode.Register,listOf("alex","james","sarah")[i]+suffix,
                            key,avatars[i]).recoveryCode)
                    }
                    val start = Draft(text="My cooking brings the whole building together.")
                    val root = a.conversations.publish(start)
                    assertEquals(root,a.conversations.publish(start))
                    assertTrue(b.feed.random(emptyList()).results.any { it.id==root.id } ||
                        b.feed.history(false,Filter.Open).results.any { it.id==root.id })
                    val ready = List(3) { CompletableDeferred<Unit>() }
                    val watches = clients.mapIndexed { index, api ->
                        async {
                            api.conversations.watch(root.id,0).onEach { if (it.isEmpty()) ready[index].complete(Unit) }
                                .filter { it.isNotEmpty() }.toList().flatten()
                        }
                    }
                    ready.awaitAll()
                    val first = Draft(root.id,text="In the parking lot.")
                    val james = b.conversations.answer(first)
                    assertEquals(james.id,b.conversations.answer(first).id)
                    val sarah = c.conversations.answer(Draft(root.id,text="The fire truck has a reservation."))
                    val answer = a.conversations.answer(Draft(root.id,james.id,"You brought a plate."))
                    b.conversations.answer(Draft(root.id,answer.id,"Someone had to collect evidence."))
                    val sibling = c.conversations.answer(Draft(root.id,james.id,"I came to meet the neighbors."))
                    assertEquals(listOf(sibling.id,answer.id),b.conversations.children(root.id,james.id).results.map { it.id })
                    assertEquals(2,c.conversations.children(root.id,null).results.size)
                    assertEquals("creator_direct",assertFailsWith<ApiError> {
                        a.conversations.answer(Draft(root.id,text="Direct"))
                    }.code)
                    assertEquals(403,assertFailsWith<ApiError> { b.conversations.end(root.id) }.status)
                    val hidden = b.moderation.flag(Target(dish=sarah.id))
                    assertNull(b.conversations.dish(sarah.id).body)
                    assertNotNull(c.conversations.dish(sarah.id).body)
                    suspend fun previewId(client: CrackBackend) = client.feed.history(false, Filter.Open)
                        .previews?.singleOrNull { it.crackId == root.id }?.id
                    assertEquals(james.id, previewId(b))
                    assertEquals(sarah.id, previewId(c))
                    b.moderation.restore(hidden.id)
                    assertEquals(sarah.id, previewId(b))
                    assertNotNull(b.conversations.dish(sarah.id).author)
                    val done = a.conversations.end(root.id)
                    assertEquals(5,done.totalCount)
                    assertEquals(2,done.directCount)
                    for (events in watches.awaitAll()) {
                        assertEquals((1L..7L).toList(),events.map { it.position })
                        assertEquals("crack.ended",events.last().type)
                    }
                    val resume = c.conversations.watch(root.id,4).toList().flatten()
                    assertEquals(listOf(5L,6L,7L),resume.map { it.position })
                    assertEquals("crack_ended",assertFailsWith<ApiError> {
                        b.conversations.answer(Draft(root.id,answer.id,"Too late"))
                    }.code)
                    assertEquals(james.id,b.conversations.answer(first).id)
                    assertTrue(a.feed.history(true,Filter.Ended).results.any { it.id==root.id })
                    assertTrue(b.feed.random(emptyList()).results.none { it.id==root.id })
                    assertEquals(7,c.conversations.events(root.id,0).results.size)
                    clients.forEach { it.account.logout() }
                } finally { clients.forEach { it.close() } }
            }
        }
    }
}
