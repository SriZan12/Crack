package app.crack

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
                val clients = List(3) { CrackApi(origin, MemoryStore()) }
                val (a,b,c) = clients
                val suffix = requestId().take(7)
                val key = requestId()
                try {
                    clients.forEachIndexed { i, client ->
                        assertNotNull(client.authenticate("register",listOf("alex","james","sarah")[i]+suffix,
                            key,avatars[i]))
                    }
                    val start = Draft(text="My cooking brings the whole building together.")
                    val root = a.publish(start)
                    assertEquals(root,a.publish(start))
                    assertTrue(b.random(emptyList()).results.any { it.id==root.id } ||
                        b.history(false,"open").results.any { it.id==root.id })
                    val ready = List(3) { CompletableDeferred<Unit>() }
                    val watches = clients.mapIndexed { index, api ->
                        async {
                            api.watch(root.id,0).onEach { if (it.isEmpty()) ready[index].complete(Unit) }
                                .filter { it.isNotEmpty() }.toList().flatten()
                        }
                    }
                    ready.awaitAll()
                    val first = Draft(root.id,text="In the parking lot.")
                    val james = b.answer(first)
                    assertEquals(james.id,b.answer(first).id)
                    val sarah = c.answer(Draft(root.id,text="The fire truck has a reservation."))
                    val answer = a.answer(Draft(root.id,james.id,"You brought a plate."))
                    b.answer(Draft(root.id,answer.id,"Someone had to collect evidence."))
                    val sibling = c.answer(Draft(root.id,james.id,"I came to meet the neighbors."))
                    assertEquals(listOf(sibling.id,answer.id),b.children(root.id,james.id).results.map { it.id })
                    assertEquals(2,c.children(root.id,null).results.size)
                    assertEquals("creator_direct",assertFailsWith<ApiError> {
                        a.answer(Draft(root.id,text="Direct"))
                    }.code)
                    assertEquals(403,assertFailsWith<ApiError> { b.end(root.id) }.status)
                    val hidden = b.flag(Target(dish=sarah.id))
                    assertNull(b.dish(sarah.id).body)
                    assertNotNull(c.dish(sarah.id).body)
                    suspend fun previewId(client: CrackApi) = client.history(false, "open")
                        .previews?.singleOrNull { it.crackId == root.id }?.id
                    assertEquals(james.id, previewId(b))
                    assertEquals(sarah.id, previewId(c))
                    b.restore(hidden.id)
                    assertEquals(sarah.id, previewId(b))
                    assertNotNull(b.dish(sarah.id).author)
                    val done = a.end(root.id)
                    assertEquals(5,done.totalCount)
                    assertEquals(2,done.directCount)
                    for (events in watches.awaitAll()) {
                        assertEquals((1L..7L).toList(),events.map { it.position })
                        assertEquals("crack.ended",events.last().type)
                    }
                    val resume = c.watch(root.id,4).toList().flatten()
                    assertEquals(listOf(5L,6L,7L),resume.map { it.position })
                    assertEquals("crack_ended",assertFailsWith<ApiError> {
                        b.answer(Draft(root.id,answer.id,"Too late"))
                    }.code)
                    assertEquals(james.id,b.answer(first).id)
                    assertTrue(a.history(true,"ended").results.any { it.id==root.id })
                    assertTrue(b.random(emptyList()).results.none { it.id==root.id })
                    assertEquals(7,c.events(root.id,0).results.size)
                    clients.forEach { it.logout() }
                } finally { clients.forEach { it.close() } }
            }
        }
    }
}
