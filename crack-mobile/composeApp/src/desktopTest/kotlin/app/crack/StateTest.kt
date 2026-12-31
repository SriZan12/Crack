package app.crack

import kotlinx.coroutines.*
import org.junit.Assume.assumeTrue
import kotlin.test.*

class StateTest {
    @Test fun closureDuringCompositionKeepsTheText() {
        val origin = System.getenv("CRACK_TEST_ORIGIN")
        assumeTrue("Supply a dedicated local test server",origin != null)
        require(origin.startsWith("http://127.0.0.1:") || origin == "https://127.0.0.1:18443")
        runBlocking {
            val creator = CrackApi(origin,MemoryStore())
            val guest = CrackApi(origin,MemoryStore())
            val model = CrackState(guest,this)
            val suffix = requestId().take(8)
            try {
                creator.authenticate("register","a$suffix",requestId(),"lime")
                guest.authenticate("register","b$suffix",requestId(),"peach")
                val root = creator.publish(Draft(text = "I run a marathon every day. On TV."))
                model.user = guest.me()
                model.screen = Screen.Home
                val first = guest.answer(Draft(root.id, text = "I prefer the sofa sprint."))
                model.open(root)
                withTimeout(45_000) { while(model.busy) delay(20) }
                assertEquals(Screen.Thread,model.screen)
                model.write(root.id)
                val line = "What was your remote time?"
                model.draft = model.draft!!.edit(line)
                val subscription = launch { model.monitor(root.id) }
                val incoming = creator.answer(Draft(root.id, first.id, "On your marks."))
                // A collapsed, unloaded reply updates the count without opening the branch.
                withTimeout(45_000) { while (model.applied < incoming.position) delay(50) }
                assertNull(model.activityDish)
                assertEquals(1, model.discussion!!.lines[first.id]!!.childCount)
                model.expand(first.id)
                withTimeout(45_000) { while (model.busy) delay(20) }
                assertTrue(first.id in model.discussion!!.expanded)
                val another = creator.answer(Draft(root.id, first.id, "Get set."))
                withTimeout(45_000) { while (model.applied < another.position) delay(50) }
                assertEquals(another.id, model.activityDish)
                assertEquals(line, model.draft?.text)
                creator.end(root.id)
                withTimeout(45_000) {
                    while (model.draft?.closed != true) delay(50)
                }
                subscription.cancelAndJoin()
                assertTrue(model.discussion!!.root.closed)
                assertEquals(line,model.draft?.text)
                model.send()
                assertFalse(model.busy)
                assertNull(model.activityDish)
                assertEquals(listOf(first.id), guest.children(root.id, null).results.map { it.id })
                assertEquals(3, guest.crack(root.id).totalCount)
                creator.logout()
                guest.logout()
            } finally {
                creator.close()
                guest.close()
            }
        }
    }
}
