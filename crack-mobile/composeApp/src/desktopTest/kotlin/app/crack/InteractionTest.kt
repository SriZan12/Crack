package app.crack

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.*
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

    private class Phone(val state: CrackState, dark: Boolean) {
        val scene = ImageComposeScene(width = 780, height = 1688, density = Density(2f)) {
            CrackApp(state, dark)
        }
        fun draw() = repeat(3) { scene.render().close() }
        fun tap(x: Int, y: Int) {
            draw()
            val point = Offset(x * 2f, y * 2f)
            scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Touch)
            scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Touch)
            draw()
        }
    }

    private fun phone(user: Member, dark: Boolean = false, check: Phone.() -> Unit) {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = CrackState(CrackApi("http://127.0.0.1:8000", MemoryStore()), scope)
        state.user = user
        state.screen = Screen.Thread
        state.discussion = Discussion(root).page(null, Page(listOf(direct)))
            .page(direct.id, Page(listOf(reply))).copy(expanded = setOf(direct.id))
        val phone = Phone(state, dark)
        try { phone.check() }
        finally { phone.scene.close(); scope.cancel(); state.api.close() }
    }

    @Test fun newCrackAndCancel() = phone(reader) {
        state.screen = Screen.Home
        state.discussion = null
        tap(180, 805)
        val draft = assertNotNull(state.draft)
        assertNull(draft.root)
        assertFalse(draft.valid)
        tap(195, 800) // The empty submit control is disabled.
        assertSame(draft, state.draft)
        assertFalse(state.busy)
        tap(33, 34)
        assertNull(state.draft)
        assertEquals(Screen.Home, state.screen)
    }

    @Test fun dishAndNestedReplySelectTheRightTarget() = phone(reader) {
        tap(307, 272)
        assertEquals(root.id, state.draft?.root)
        assertNull(state.draft?.parent)
        tap(33, 34)
        tap(300, 505)
        assertTrue(state.discussion!!.expanded.isEmpty())
        assertEquals(1, state.discussion!!.rows().size)
        tap(300, 505)
        assertEquals(2, state.discussion!!.rows().size)
        tap(83, 505)
        assertEquals(root.id, state.draft?.root)
        assertEquals(direct.id, state.draft?.parent)
    }

    @Test fun cancelEndThenReadClosedThread() = phone(owner, dark = true) {
        tap(294, 260)
        assertTrue(state.confirmEnd)
        tap(195, 800)
        assertFalse(state.confirmEnd)
        assertFalse(state.discussion!!.root.closed)
        state.discussion = state.discussion!!.copy(root = root.copy(endedAt = "2026-01-01T12:00:00Z"))
        tap(294, 260)
        assertFalse(state.confirmEnd)
        tap(83, 546)
        assertNull(state.draft)
        tap(300, 546)
        assertTrue(state.discussion!!.expanded.isEmpty())
    }
}
