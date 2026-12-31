package app.crack.domain

import kotlin.test.*

class ConversationRulesTest {
    private val owner = Member(1, "alex", "lime")
    private val guest = Member(2, "sarah", "heart")
    private val root = Crack(3, owner, "Opening", 2, 1, 1)
    private val line = Dish(4, root.id, null, guest, "Reply", false, 2, 0)
    private val hidden = line.copy(hidden = true, author = null, body = null)
    private val thread = Discussion(root).merge(line)

    @Test fun onlyOwnerCanEndAndCanOnlyReplyToVisibleDishes() {
        assertTrue(root.canEnd(owner.id))
        assertFalse(root.canEnd(guest.id))
        assertFalse(thread.canWrite(owner.id, null))
        assertTrue(thread.canWrite(guest.id, null))
        assertTrue(thread.canWrite(owner.id, line.id))
        assertFalse(thread.merge(hidden).canWrite(owner.id, line.id))
        assertFalse(thread.canWrite(guest.id, 500))
        val closed = thread.withRoot(root.copy(endedAt = "today", revision = 3))
        assertFalse(closed.canWrite(guest.id, line.id))
        assertFalse(closed.root.canEnd(owner.id))
    }

    @Test fun replayCannotResurrectHiddenContentOrReopenAClosedCrack() {
        val stale = ConversationUpdate(root, listOf(line), listOf(Event("dish.created", 2, line.id)))
        val latest = thread.merge(hidden).withRoot(root.copy(endedAt = "today", revision = 3))
        val merged = stale.merge(latest)
        assertEquals(latest, merged)
        assertNull(stale.arrival(latest, merged, owner.id))
        assertFailsWith<IllegalArgumentException> { latest.withRoot(root.copy(id = 99)) }
    }
}
