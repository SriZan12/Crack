package app.crack.domain

import kotlin.test.*

class DiscussionTest {
    private val alex = Member(1, "alex", "lime")
    private val root = Crack(22,alex,"Opening",1,0,0)
    private fun line(id: Long, parent: Long? = null) =
        Dish(id,22,parent,alex,"line",false,id+1,0)

    @Test fun unicodeAndWhitespace() {
        assertTrue(Draft(text = " 😁".trim().repeat(500)).valid)
        assertFalse(Draft(text = "😁".repeat(501)).valid)
        assertFalse(Draft(text = "\n  ").valid)
        assertFalse(Draft(text = "Late",closed = true).valid)
    }

    @Test fun stableRetryKey() {
        val draft = Draft(root=22,parent=4,text="Again")
        assertEquals(draft.key,draft.edit(" Again ").key)
        assertNotEquals(draft.key,draft.edit("Change").key)
        assertEquals(36,draft.key.length)
    }

    @Test fun branchesAndCursorsAreIndependent() {
        val d = Discussion(root).page(null,Page(listOf(line(1),line(2)),1))
            .page(1,Page(listOf(line(3,1),line(4,1)),3))
            .page(2,Page(listOf(line(5,2))))
            .copy(expanded=setOf(1L,2L))
        val rows = d.rows()
        assertEquals(listOf(2L,5L,1L,4L,3L),rows.filterIsInstance<ThreadRow.Line>().map { it.dish.id })
        assertEquals(listOf(3L,1L),rows.filterIsInstance<ThreadRow.More>().map { it.before })
        val subset = d.copy(expanded=setOf(2L)).rows()
        assertEquals(listOf(2L,5L,1L),subset.filterIsInstance<ThreadRow.Line>().map { it.dish.id })
        assertFailsWith<IllegalArgumentException> { d.merge(line(33).copy(crackId=42)) }
    }

    @Test fun noRecursionOrDuplicateRows() {
        val chain = (1L..4000L).associateWith { line(it, (it-1).takeIf { p -> p>0 }) }
        val d = Discussion(root,chain,chain.keys).merge(line(4000L,3999L))
        assertEquals(4000,d.rows().size)
        assertEquals(3999,(d.rows().last() as ThreadRow.Line).depth)
    }

    @Test fun redactedParentKeepsChildren() {
        val redacted = line(1).copy(author=null,body=null,hidden=true,childCount=1)
        val d = Discussion(root).merge(redacted).merge(line(2,1)).copy(expanded=setOf(1L))
        assertEquals(2,d.rows().size)
        assertNull((d.rows()[0] as ThreadRow.Line).dish.author)
    }
}
