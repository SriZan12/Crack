package app.crack

import app.crack.domain.*
import app.crack.domain.Target
import app.crack.presentation.*

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import io.ktor.client.engine.mock.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** Exercise the shared composables with real press/release events in a fixed phone viewport. */
@OptIn(ExperimentalComposeUiApi::class)
class InteractionTest {
    private val owner = Member(1, "alex", "lime")
    private val guest = Member(2, "james", "peach")
    private val reader = Member(3, "nina", "heart")
    private val root = Crack(1, owner, "My cooking\nbrings us\ntogether.", 3, 1, 2)
    private val direct = Dish(2, 1, null, guest, "In pajamas.\nOutside.", false, 2, 1)
    private val reply = Dish(3, 1, 2, owner, "You still came.", false, 3, 0)

    private class Phone(val state: AppViewModel, dark: Boolean) {
        val scene = ImageComposeScene(width = 780, height = 1688, density = Density(2f)) {
            CrackApp(state.collectUiState(false), state::dispatch, dark)
        }
        fun draw() = repeat(3) { scene.render().close() }
        fun swipeRight(y: Int, distance: Int) {
            draw()
            fun pointer(type: PointerEventType, x: Int) {
                scene.sendPointerEvent(type, Offset(x * 2f, y * 2f), type = PointerType.Touch)
                draw()
            }
            pointer(PointerEventType.Press, 65)
            for (step in 1..6) pointer(PointerEventType.Move, 65 + distance * step / 6)
            pointer(PointerEventType.Release, 65 + distance)
        }
        fun tap(x: Int, y: Int) {
            draw()
            val point = Offset(x * 2f, y * 2f)
            scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Touch)
            scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Touch)
            draw()
        }
    }

    private fun phone(user: Member, dark: Boolean = false, home: Boolean = false, closed: Boolean = false, check: Phone.() -> Unit) {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val api = testBackend()
        val joke = if (closed) root.copy(endedAt = "2026-01-01T12:00:00Z") else root
        val discussion = Discussion(joke).page(null, Page(listOf(direct)))
            .page(direct.id, Page(listOf(reply))).copy(expanded = setOf(direct.id))
        val state = testModel(api, scope, user, if (home) Screen.Home else Screen.Thread,
            discussion = if (home) null else discussion)
        val phone = Phone(state, dark)
        try { phone.check() }
        finally { phone.scene.close(); scope.cancel(); api.close() }
    }

    @Test fun stripSeparatesReadingRevealingAndReplying() = runTest {
        var requests = 0
        val api = testBackend(reader, MockEngine { request ->
            requests++
            if (request.url.encodedPath.endsWith("/dishes/"))
                respond(wire(Page(listOf(direct))))
            else respond(wire(root))
        })
        val state = testModel(api, this, reader, Screen.Home, listOf(root), mapOf(root.id to direct))
        val phone = Phone(state, false)
        try {
            phone.tap(315, 77)
            assertTrue(state.home.state.value.masked(direct))
            phone.tap(300, 159)
            assertFalse(state.home.state.value.masked(direct))
            assertEquals(0, requests)
            phone.tap(75, 159)
            while (state.state.value.busy) yield()
            assertEquals(Screen.Thread, state.state.value.screen)
            assertNull(state.composer.state.value.draft)
            state.dispatch(AppAction.Back)
            assertFalse(state.home.state.value.masked(direct))
            phone.tap(300, 159)
            while (state.state.value.busy) yield()
            assertEquals(direct.id, state.composer.state.value.draft?.parent)
            assertEquals(root.id, state.composer.state.value.draft?.root)
        } finally { phone.scene.close(); api.close() }
    }

    @Test fun newCrackAndCancel() = phone(reader, home = true) {
        tap(180, 805)
        val draft = assertNotNull(state.composer.state.value.draft)
        assertNull(draft.root)
        assertFalse(draft.valid)
        tap(195, 800) // The empty submit control is disabled.
        assertSame(draft, state.composer.state.value.draft)
        assertFalse(state.state.value.busy)
        tap(33, 34)
        assertNull(state.composer.state.value.draft)
        assertEquals(Screen.Home, state.state.value.screen)
    }

    @Test fun dishAndNestedReplySelectTheRightTarget() = phone(reader) {
        tap(167, 801)
        assertEquals(root.id, state.composer.state.value.draft?.root)
        assertNull(state.composer.state.value.draft?.parent)
        tap(33, 34)
        tap(340, 476)
        assertTrue(state.thread.state.value.discussion!!.expanded.isEmpty())
        assertEquals(1, state.thread.state.value.discussion!!.rows().size)
        tap(340, 476)
        assertEquals(2, state.thread.state.value.discussion!!.rows().size)
        tap(83, 476)
        assertEquals(root.id, state.composer.state.value.draft?.root)
        assertEquals(direct.id, state.composer.state.value.draft?.parent)
    }

    @Test fun swipeOnlyOpensAnEligibleReplyAfterThreshold() = phone(reader) {
        swipeRight(415, 38)
        assertNull(state.composer.state.value.draft)
        swipeRight(415, 145)
        assertEquals(direct.id, state.composer.state.value.draft?.parent)
        assertTrue(state.composer.state.value.draft!!.text.isEmpty())
        state.dispatch(AppAction.Back)
    }

    @Test fun closedThreadIgnoresSwipes() = phone(reader, closed = true) {
        swipeRight(415, 145)
        assertNull(state.composer.state.value.draft)
    }

    @Test fun cancelEnd() = phone(owner, dark = true) {
        tap(304, 804)
        assertTrue(state.thread.state.value.confirmEnd)
        tap(195, 800)
        assertFalse(state.thread.state.value.confirmEnd)
        assertFalse(state.thread.state.value.discussion!!.root.closed)
    }

    @Test fun closedThreadStillExpands() = phone(owner, dark = true, closed = true) {
        tap(304, 804)
        assertFalse(state.thread.state.value.confirmEnd)
        tap(83, 476)
        assertNull(state.composer.state.value.draft)
        tap(340, 476)
        assertTrue(state.thread.state.value.discussion!!.expanded.isEmpty())
    }
}
