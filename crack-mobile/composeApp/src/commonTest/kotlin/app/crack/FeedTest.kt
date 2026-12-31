package app.crack

import app.crack.domain.*
import app.crack.presentation.*

import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class FeedTest {
    private val user = Member(7, "alex", "lime")
    private val root = Crack(1, user, "Here we go.", 1, 0, 0)
    private fun client(engine: MockEngine) = testBackend(user, engine)

    @Test fun moreOnlyAppearsWhenThereIsAnotherConversation() = runTest {
        var size = 1
        val api = client(MockEngine { request ->
            val params = request.url.parameters
            val excluded = params.getAll("exclude").orEmpty()
            val results = (1..size).filterNot { it.toString() in excluded }
                .take(params["limit"]!!.toInt()).map { root.copy(id = it.toLong()) }
            respond(wire(Page(results)))
        })
        try {
            val state = testModel(api, this)
            for (count in listOf(1, 2, 5, 8, 10, 11, 11, 20, 0)) {
                size = count
                state.dispatch(HomeAction.Load(Screen.Home, Filter.Open))
                while (state.state.value.busy) yield()
                assertNull(state.state.value.message)
                assertEquals(minOf(10, count), state.home.state.value.feed.distinctBy { it.id }.size)
                assertEquals(count > 10, state.home.state.value.hasMore)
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
            respond(wire(page))
        })
        try {
            val state = testModel(api, this)
            state.dispatch(HomeAction.Load(Screen.Home, Filter.Open))
            while (state.state.value.busy) yield()
            assertEquals(1, requests)
            assertEquals(10, state.home.state.value.feed.size)
            assertEquals(setOf(1L, 2L), state.home.state.value.previews.keys)
            assertTrue(state.home.state.value.hasMore)
            state.dispatch(HomeAction.ToggleDishes)
            state.dispatch(HomeAction.Reveal(preview(1)))
            assertFalse(state.home.state.value.masked(preview(1)))
            assertTrue(state.home.state.value.masked(preview(2)))
            assertTrue(state.home.state.value.masked(preview(1).copy(id = 999)))
            state.dispatch(HomeAction.Load(Screen.Home, Filter.Open, more = true))
            while (state.state.value.busy) yield()
            assertEquals(2, requests)
            assertEquals(roots, state.home.state.value.feed)
            assertFalse(state.home.state.value.hasMore)
            assertFalse(state.home.state.value.masked(preview(1)))
            assertTrue(state.home.state.value.masked(preview(12)))
            assertEquals(setOf(1L, 2L, 12L), state.home.state.value.previews.keys)
            state.dispatch(HomeAction.Load(Screen.Home, Filter.Open))
            while (state.state.value.busy) yield()
            assertTrue(state.home.state.value.masked(preview(1)))
            state.dispatch(HomeAction.ToggleDishes)
            assertFalse(state.home.state.value.masked(preview(1)))
        } finally { api.close() }
    }

    @Test fun revokedSessionDuringPreviewReturnsToSignIn() = runTest {
        val api = client(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/discover/"))
                respond(wire(Page(listOf(root.copy(directCount = 1, totalCount = 1)))))
            else respond("""{"code":"expired"}""", HttpStatusCode.Unauthorized)
        })
        try {
            val state = testModel(api, this, user)
            state.dispatch(HomeAction.Load(Screen.Home, Filter.Open))
            while (state.state.value.busy) yield()
            assertEquals(Screen.Welcome, state.state.value.screen)
            assertNull(state.profile.state.value.user)
            assertFalse(api.account.signedIn)
            assertTrue(state.home.state.value.feed.isEmpty())
            assertFalse(state.home.state.value.hasMore)
        } finally { api.close() }
    }

    @Test fun unavailableThreadLocksUnsentTextDuringRestFallback() = runTest {
        // The test transport has no socket plugin. The recovery request sees a hidden Crack.
        val api = client(MockEngine { respond("{}", HttpStatusCode.NotFound) })
        try {
            val state = testModel(api, this, user, Screen.Thread, listOf(root),
                discussion = Discussion(root), draft = Draft(root.id, 8, "I still need this text."))
            state.monitor(root.id) // runTest bounds real time while skipping the retry delay.
            assertEquals(Screen.Home, state.state.value.screen)
            assertNull(state.thread.state.value.discussion)
            assertTrue(state.home.state.value.feed.isEmpty())
            assertEquals("I still need this text.", state.composer.state.value.draft?.text)
            assertTrue(state.composer.state.value.draft!!.closed)
            state.dispatch(ComposerAction.Send)
            assertFalse(state.state.value.busy)
            state.dispatch(AppAction.Back)
            assertNull(state.composer.state.value.draft)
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
                request.url.encodedPath.endsWith("/discover/") -> respond(wire(
                    Page(listOf(root.copy(directCount = 2, totalCount = 2)))))
                else -> respond(wire(Page(listOf(hidden, line))))
            }
        })
        try {
            val state = testModel(api, this, user)
            state.dispatch(HomeAction.Load(Screen.Home, Filter.Open))
            while (state.state.value.busy) yield()
            assertEquals(2, requests)
            assertEquals(line, state.home.state.value.previews[root.id])
            val before = state.home.state.value.feed
            val version = state.home.state.value.feedVersion
            fail = true
            state.dispatch(HomeAction.Load(Screen.Home, Filter.Open))
            while (state.state.value.busy) yield()
            assertNotNull(state.state.value.message)
            assertSame(before, state.home.state.value.feed)
            assertEquals(version, state.home.state.value.feedVersion)
            assertEquals(line, state.home.state.value.previews[root.id])
        } finally { api.close() }
    }

    @Test fun teaserReplyRechecksTargetBeforeOpeningTheKeyboard() = runTest {
        val line = Dish(8, 1, null, Member(9, "tina", "heart"), "Nice try.", false, 2, 0)
        var latest = root.copy(directCount = 1, totalCount = 1)
        var page = listOf(line)
        val api = client(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/dishes/")) respond(wire(Page(page)))
            else respond(wire(latest))
        })
        try {
            lateinit var state: AppViewModel
            suspend fun openPreview() {
                state = testModel(api, this, user, Screen.Home, listOf(latest), mapOf(root.id to line))
                state.dispatch(ConversationAction.Open(root, replyTo = line.id))
                while (state.state.value.busy) yield()
                assertEquals(Screen.Thread, state.state.value.screen)
            }
            openPreview()
            assertEquals(line.id, state.composer.state.value.draft?.parent)
            assertEquals(line.id, state.thread.state.value.focusDish)
            state.dispatch(AppAction.Back)
            state.dispatch(AppAction.Back)
            page = listOf(line.copy(hidden = true, author = null, body = null))
            openPreview()
            assertNull(state.composer.state.value.draft)
            assertNull(state.home.state.value.previews[root.id])
            assertNotNull(state.state.value.message)
            state.dispatch(AppAction.Back)
            page = listOf(line)
            latest = latest.copy(endedAt = "2026-01-01T12:00:00Z")
            openPreview()
            assertTrue(state.thread.state.value.discussion!!.root.closed)
            assertNull(state.composer.state.value.draft)
        } finally { api.close() }
    }

    @Test fun olderVisiblePreviewIsVerifiedAndMergedWithoutLosingTheCursor() = runTest {
        val line = Dish(8, 1, null, Member(9, "tina", "heart"), "Nice try.", false, 2, 0)
        val muted = line.copy(id = 9, hidden = true, author = null, body = null)
        var target = line
        val api = client(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/dishes/8/") -> respond(wire(target))
                request.url.encodedPath.endsWith("/dishes/") ->
                    respond(wire(Page(listOf(muted), before = muted.id)))
                else -> respond(wire(root.copy(directCount = 2, totalCount = 2)))
            }
        })
        try {
            val state = testModel(api, this, user, Screen.Home, listOf(root))
            state.dispatch(ConversationAction.Open(root, replyTo = line.id))
            while (state.state.value.busy) yield()
            assertEquals(line.id, state.composer.state.value.draft?.parent)
            assertEquals(line, state.thread.state.value.discussion?.lines?.get(line.id))
            assertEquals(muted.id, state.thread.state.value.discussion?.pages?.get(null))
            state.dispatch(AppAction.Back)
            state.dispatch(AppAction.Back)
            target = line.copy(crackId = 42)
            state.dispatch(ConversationAction.Open(root, replyTo = line.id))
            while (state.state.value.busy) yield()
            assertNull(state.composer.state.value.draft)
            assertNull(state.thread.state.value.discussion?.lines?.get(line.id))
            assertNotNull(state.state.value.message)
        } finally { api.close() }
    }

    @Test fun cancelProtectsTextAndKeepsRetryKeyUntilDiscard() = runTest {
        val api = client(MockEngine { error("No request expected") })
        try {
            val line = Dish(8, 1, null, user, "Line", false, 2, 0)
            val state = testModel(api, this, user, Screen.Thread,
                discussion = Discussion(root).page(null, Page(listOf(line))))
            state.dispatch(ComposerAction.Write(root.id))
            assertNull(state.composer.state.value.draft) // the creator cannot Dish directly
            state.dispatch(ComposerAction.Write(root.id, line.id))
            state.dispatch(ComposerAction.Edit("One more thing"))
            val draft = state.composer.state.value.draft!!
            state.dispatch(ComposerAction.Write(root.id, line.id))
            state.dispatch(AppAction.Back)
            assertTrue(state.composer.state.value.confirmDiscard)
            state.dispatch(AppAction.Back)
            assertFalse(state.composer.state.value.confirmDiscard)
            assertSame(draft, state.composer.state.value.draft)
            state.dispatch(AppAction.Back)
            state.dispatch(ComposerAction.Discard)
            assertNull(state.composer.state.value.draft)
            assertFalse(state.composer.state.value.confirmDiscard)
            assertEquals(Screen.Thread, state.state.value.screen)
        } finally { api.close() }
    }
}
