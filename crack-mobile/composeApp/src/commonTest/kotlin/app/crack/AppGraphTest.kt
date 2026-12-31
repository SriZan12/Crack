package app.crack

import app.crack.data.CrackBackend
import app.crack.domain.*
import app.crack.presentation.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class AppGraphTest {
    @Test fun registerPublishRetryAndSignOutThroughProductionGraph() = runTest {
        val store = MemoryStore()
        val member = Member(7, "alex", "lime")
        val root = Crack(123, member, "Joke", 1, 0, 0)
        val keys = mutableListOf<String>()
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/register/" -> respond(
                    """{"user":{"id":7,"username":"alex","avatar":"lime"},"access":"a","refresh":"r","recovery_code":"once"}"""
                )
                "/api/v1/discover/" -> respond("""{"results":[],"previews":[]}""")
                "/api/v1/cracks/" -> {
                    keys += checkNotNull(request.headers["Idempotency-Key"])
                    if (keys.size == 1) respond("{}", HttpStatusCode.ServiceUnavailable)
                    else respond(wire(root))
                }
                "/api/v1/auth/logout/" -> respond("", HttpStatusCode.NoContent)
                else -> error("Unexpected request")
            }
        }
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val graph = AppGraph(CrackBackend("https://example.invalid", store::read, store::write, HttpClient(engine)))
        try {
            val app = graph.app
            suspend fun perform(action: AppAction) {
                app.dispatch(action)
                while (app.state.value.busy) yield()
            }
            perform(AppAction.Start)
            assertEquals(Screen.Welcome, app.state.value.screen)
            perform(AuthAction.Sign(AuthMode.Register, member.username, "test password", member.avatar))
            assertEquals(Screen.Code, app.state.value.screen)
            assertEquals("once", app.auth.state.value.recovery)
            assertFalse(assertNotNull(store.read()).contains("once"))
            perform(AuthAction.SavedCode)
            assertNull(app.auth.state.value.recovery)
            assertEquals(Screen.Home, app.state.value.screen)
            perform(HomeAction.ToggleDishes)
            perform(ComposerAction.Write())
            perform(ComposerAction.Edit(root.body))
            val draft = assertNotNull(app.composer.state.value.draft)
            perform(ComposerAction.Send)
            assertNotNull(app.state.value.message)
            assertEquals(draft, app.composer.state.value.draft)
            perform(ComposerAction.Send)
            assertEquals(listOf(draft.key, draft.key), keys.toList())
            assertEquals(Screen.Thread, app.state.value.screen)
            assertEquals(root, app.thread.state.value.discussion?.root)
            assertNull(app.composer.state.value.draft)
            perform(ProfileAction.Open)
            perform(AuthAction.Logout)
            assertEquals(Screen.Welcome, app.state.value.screen)
            assertNull(app.profile.state.value.user)
            assertNull(app.thread.state.value.discussion)
            assertFalse(app.home.state.value.dishesMasked)
            assertNull(store.read())
        } finally {
            graph.close()
            Dispatchers.resetMain()
        }
    }
}
