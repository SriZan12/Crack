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
                model.open(root)
                withTimeout(45_000) { while(model.busy) delay(20) }
                assertEquals(Screen.Thread,model.screen)
                model.write(root.id)
                val line = "What was your remote time?"
                model.draft = model.draft!!.edit(line)
                val subscription = launch { model.monitor(root.id) }
                creator.end(root.id)
                withTimeout(45_000) {
                    while (model.draft?.closed != true) delay(50)
                }
                subscription.cancelAndJoin()
                assertTrue(model.discussion!!.root.closed)
                assertEquals(line,model.draft?.text)
                model.send()
                assertFalse(model.busy)
                assertTrue(guest.children(root.id,null).results.isEmpty())
                creator.logout()
                guest.logout()
            } finally {
                creator.close()
                guest.close()
            }
        }
    }
}
