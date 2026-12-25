package app.crack

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.*

class FeedTest {
    private val user = Member(7, "alex", "lime")
    private val root = Crack(1, user, "Here we go.", 1, 0, 0)
    private fun client(engine: MockEngine) =
        CrackApi("https://example.invalid", MemoryStore(), HttpClient(engine)).also {
            it.session.value = Session(user, "access", "refresh")
        }

    @Test fun moreOnlyAppearsWhenThereIsAnotherConversation() = runTest {
        var size = 1
        val api = client(MockEngine { request ->
            val params = request.url.parameters
            val excluded = params.getAll("exclude").orEmpty()
            val results = (1..size).filterNot { it.toString() in excluded }
                .take(params["limit"]!!.toInt()).map { root.copy(id = it.toLong()) }
            respond(Json.encodeToString(Page(results)))
        })
        try {
            val state = CrackState(api, this)
            for (count in listOf(1, 2, 2, 3, 5, 0)) {
                size = count
                state.showFeed(Screen.Home, Filter.Open)
                while (state.busy) yield()
                assertNull(state.message)
                assertEquals(minOf(2, count), state.feed.distinctBy { it.id }.size)
                assertEquals(count > 2, state.hasMore)
            }
        } finally { api.close() }
    }

    @Test fun revokedSessionDuringPreviewReturnsToSignIn() = runTest {
        val api = client(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/discover/"))
                respond(Json.encodeToString(Page(listOf(root.copy(directCount = 1, totalCount = 1)))))
            else respond("""{"code":"expired"}""", HttpStatusCode.Unauthorized)
        })
        try {
            val state = CrackState(api, this)
            state.user = user
            state.showFeed(Screen.Home, Filter.Open)
            while (state.busy) yield()
            assertEquals(Screen.Welcome, state.screen)
            assertNull(state.user)
            assertNull(api.session.value)
            assertTrue(state.feed.isEmpty())
            assertFalse(state.hasMore)
        } finally { api.close() }
    }

    @Test fun unavailableThreadLocksUnsentTextDuringRestFallback() = runTest {
        // The test transport has no socket plugin. The recovery request sees a hidden Crack.
        val api = client(MockEngine { respond("{}", HttpStatusCode.NotFound) })
        try {
            val state = CrackState(api, this)
            state.user = user
            state.feed = listOf(root)
            state.screen = Screen.Thread
            state.discussion = Discussion(root)
            state.draft = Draft(root.id, 8, "I still need this text.")
            state.monitor(root.id) // runTest bounds real time while skipping the retry delay.
            assertEquals(Screen.Home, state.screen)
            assertNull(state.discussion)
            assertTrue(state.feed.isEmpty())
            assertEquals("I still need this text.", state.draft?.text)
            assertTrue(state.draft!!.closed)
            state.send()
            assertFalse(state.busy)
            state.back()
            assertNull(state.draft)
        } finally { api.close() }
    }
}
