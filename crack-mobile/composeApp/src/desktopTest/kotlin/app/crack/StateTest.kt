package app.crack

import app.crack.domain.*
import app.crack.presentation.*

import kotlinx.coroutines.*
import org.junit.Assume.assumeTrue
import kotlin.test.*

class StateTest {
    @Test fun closureDuringCompositionKeepsTheText() {
        val origin = System.getenv("CRACK_TEST_ORIGIN")
        assumeTrue("Supply a dedicated local test server",origin != null)
        require(origin.startsWith("http://127.0.0.1:") || origin == "https://127.0.0.1:18443")
        runBlocking {
            val creator = testBackend(origin)
            val guest = testBackend(origin)
            val suffix = requestId().take(8)
            try {
                creator.account.authenticate(AuthMode.Register,"a$suffix",requestId(),"lime")
                guest.account.authenticate(AuthMode.Register,"b$suffix",requestId(),"peach")
                val root = creator.conversations.publish(Draft(text = "I run a marathon every day. On TV."))
                val model = testModel(guest, this, guest.account.me(), Screen.Home)
                val first = guest.conversations.answer(Draft(root.id, text = "I prefer the sofa sprint."))
                model.dispatch(ConversationAction.Open(root))
                withTimeout(45_000) { while(model.state.value.busy) delay(20) }
                assertEquals(Screen.Thread,model.state.value.screen)
                model.dispatch(ComposerAction.Write(root.id))
                val line = "What was your remote time?"
                model.dispatch(ComposerAction.Edit(line))
                val subscription = launch { model.monitor(root.id) }
                val incoming = creator.conversations.answer(Draft(root.id, first.id, "On your marks."))
                // A collapsed, unloaded reply updates the count without opening the branch.
                withTimeout(45_000) { while (model.thread.state.value.applied < incoming.position) delay(50) }
                assertNull(model.thread.state.value.activityDish)
                assertEquals(1, model.thread.state.value.discussion!!.lines[first.id]!!.childCount)
                model.dispatch(ConversationAction.Expand(first.id))
                withTimeout(45_000) { while (model.state.value.busy) delay(20) }
                assertTrue(first.id in model.thread.state.value.discussion!!.expanded)
                val another = creator.conversations.answer(Draft(root.id, first.id, "Get set."))
                withTimeout(45_000) { while (model.thread.state.value.applied < another.position) delay(50) }
                assertEquals(another.id, model.thread.state.value.activityDish)
                assertEquals(line, model.composer.state.value.draft?.text)
                creator.conversations.end(root.id)
                withTimeout(45_000) {
                    while (model.composer.state.value.draft?.closed != true) delay(50)
                }
                subscription.cancelAndJoin()
                assertTrue(model.thread.state.value.discussion!!.root.closed)
                assertEquals(line,model.composer.state.value.draft?.text)
                model.dispatch(ComposerAction.Send)
                assertFalse(model.state.value.busy)
                assertNull(model.thread.state.value.activityDish)
                assertEquals(listOf(first.id), guest.conversations.children(root.id, null).results.map { it.id })
                assertEquals(3, guest.conversations.crack(root.id).totalCount)
                creator.account.logout()
                guest.account.logout()
            } finally {
                creator.close()
                guest.close()
            }
        }
    }
}
