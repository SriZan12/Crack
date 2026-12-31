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
            for (count in listOf(1, 2, 5, 8, 10, 11, 11, 20, 0)) {
                size = count
                state.showFeed(Screen.Home, Filter.Open)
                while (state.busy) yield()
                assertNull(state.message)
                assertEquals(minOf(10, count), state.feed.distinctBy { it.id }.size)
                assertEquals(count > 10, state.hasMore)
            }
        } finally { api.close() }
    }

    @Test fun homeBatchesOnlyVisibleDirectDishesAndPreservesRevealsThroughPaging() = runTest {
        val roots = (1L..12L).map { root.copy(id = it, directCount = 1, totalCount = 1) }
        fun preview(id: Long) = Dish(id + 100, id, null, user, "Reply $id", false, 2, 0)
        var requests = 0
        val api = client(MockEngine { request ->
            requests++
            val page = if (request.url.encodedPath.endsWith("/discover/")) {
                Page(roots.take(11), previews = listOf(
                    preview(1), preview(2), preview(3).copy(hidden = true),
                    preview(4).copy(parentId = 3), preview(5).copy(author = null),
                    preview(6).copy(body = " "), preview(11), preview(12)
                ))
            } else Page(roots.takeLast(3), previews = listOf(preview(12)))
            respond(Json.encodeToString(page))
        })
        try {
            val state = CrackState(api, this)
            state.showFeed(Screen.Home, Filter.Open)
            while (state.busy) yield()
            assertEquals(1, requests)
            assertEquals(10, state.feed.size)
            assertEquals(setOf(1L, 2L), state.previews.keys)
            assertTrue(state.hasMore)
            state.toggleDishes()
            state.reveal(preview(1))
            assertFalse(state.masked(preview(1)))
            assertTrue(state.masked(preview(2)))
            assertTrue(state.masked(preview(1).copy(id = 999)))
            state.showFeed(Screen.Home, Filter.Open, more = true)
            while (state.busy) yield()
            assertEquals(2, requests)
            assertEquals(roots, state.feed)
            assertFalse(state.hasMore)
            assertFalse(state.masked(preview(1)))
            assertTrue(state.masked(preview(12)))
            assertEquals(setOf(1L, 2L, 12L), state.previews.keys)
            state.showFeed(Screen.Home, Filter.Open)
            while (state.busy) yield()
            assertTrue(state.masked(preview(1)))
            state.toggleDishes()
            assertFalse(state.masked(preview(1)))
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

    @Test fun previewSkipsHiddenLinesAndSurvivesFailedShuffle() = runTest {
        val line = Dish(8, 1, null, user, "Visible comeback", false, 2, 0)
        val hidden = line.copy(id = 9, hidden = true, author = null, body = null)
        var fail = false
        var requests = 0
        val api = client(MockEngine { request ->
            requests++
            when {
                fail -> respond("{}", HttpStatusCode.ServiceUnavailable)
                request.url.encodedPath.endsWith("/discover/") -> respond(Json.encodeToString(
                    Page(listOf(root.copy(directCount = 2, totalCount = 2)))))
                else -> respond(Json.encodeToString(Page(listOf(hidden, line))))
            }
        })
        try {
            val state = CrackState(api, this)
            state.user = user
            state.showFeed(Screen.Home, Filter.Open)
            while (state.busy) yield()
            assertEquals(2, requests)
            assertEquals(line, state.previews[root.id])
            val before = state.feed
            val version = state.feedVersion
            fail = true
            state.showFeed(Screen.Home, Filter.Open)
            while (state.busy) yield()
            assertNotNull(state.message)
            assertSame(before, state.feed)
            assertEquals(version, state.feedVersion)
            assertEquals(line, state.previews[root.id])
        } finally { api.close() }
    }

    @Test fun teaserReplyRechecksTargetBeforeOpeningTheKeyboard() = runTest {
        val line = Dish(8, 1, null, Member(9, "tina", "heart"), "Nice try.", false, 2, 0)
        var latest = root.copy(directCount = 1, totalCount = 1)
        var page = listOf(line)
        val api = client(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/dishes/")) respond(Json.encodeToString(Page(page)))
            else respond(Json.encodeToString(latest))
        })
        try {
            val state = CrackState(api, this)
            state.user = user
            state.feed = listOf(latest)
            suspend fun openPreview() {
                state.screen = Screen.Home
                state.previews = mapOf(root.id to line)
                state.open(root, replyTo = line.id)
                while (state.busy) yield()
                assertEquals(Screen.Thread, state.screen)
            }
            openPreview()
            assertEquals(line.id, state.draft?.parent)
            assertEquals(line.id, state.focusDish)
            state.back()
            state.back()
            page = listOf(line.copy(hidden = true, author = null, body = null))
            openPreview()
            assertNull(state.draft)
            assertNull(state.previews[root.id])
            assertNotNull(state.message)
            state.back()
            page = listOf(line)
            latest = latest.copy(endedAt = "2026-01-01T12:00:00Z")
            openPreview()
            assertTrue(state.discussion!!.root.closed)
            assertNull(state.draft)
        } finally { api.close() }
    }

    @Test fun olderVisiblePreviewIsVerifiedAndMergedWithoutLosingTheCursor() = runTest {
        val line = Dish(8, 1, null, Member(9, "tina", "heart"), "Nice try.", false, 2, 0)
        val muted = line.copy(id = 9, hidden = true, author = null, body = null)
        var target = line
        val api = client(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/dishes/8/") -> respond(Json.encodeToString(target))
                request.url.encodedPath.endsWith("/dishes/") ->
                    respond(Json.encodeToString(Page(listOf(muted), before = muted.id)))
                else -> respond(Json.encodeToString(root.copy(directCount = 2, totalCount = 2)))
            }
        })
        try {
            val state = CrackState(api, this)
            state.user = user
            state.screen = Screen.Home
            state.feed = listOf(root)
            state.open(root, replyTo = line.id)
            while (state.busy) yield()
            assertEquals(line.id, state.draft?.parent)
            assertEquals(line, state.discussion?.lines?.get(line.id))
            assertEquals(muted.id, state.discussion?.pages?.get(null))
            state.back()
            state.back()
            target = line.copy(crackId = 42)
            state.open(root, replyTo = line.id)
            while (state.busy) yield()
            assertNull(state.draft)
            assertNull(state.discussion?.lines?.get(line.id))
            assertNotNull(state.message)
        } finally { api.close() }
    }

    @Test fun cancelProtectsTextAndKeepsRetryKeyUntilDiscard() = runTest {
        val api = client(MockEngine { error("No request expected") })
        try {
            val state = CrackState(api, this)
            state.user = user
            state.screen = Screen.Thread
            val line = Dish(8, 1, null, user, "Line", false, 2, 0)
            state.discussion = Discussion(root).page(null, Page(listOf(line)))
            state.write(root.id)
            assertNull(state.draft) // the creator cannot Dish directly
            state.write(root.id, line.id)
            val draft = state.draft!!.edit("One more thing")
            state.draft = draft
            state.write(root.id, line.id)
            state.back()
            assertTrue(state.confirmDiscard)
            state.back()
            assertFalse(state.confirmDiscard)
            assertSame(draft, state.draft)
            state.back()
            state.discard()
            assertNull(state.draft)
            assertFalse(state.confirmDiscard)
            assertEquals(Screen.Thread, state.screen)
        } finally { api.close() }
    }
}
