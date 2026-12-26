package app.crack

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.*
import org.junit.Assume.assumeTrue
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.*

/** Render the production composables with deterministic examples. No test data enters the app. */
@OptIn(ExperimentalComposeUiApi::class)
class RenderTest {
    @Test fun phoneScreens() {
        val destination = System.getenv("CRACK_SCREENSHOTS")
        assumeTrue("Set CRACK_SCREENSHOTS to save Compose renders",destination != null)
        val output = File(destination).apply { mkdirs() }
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = CrackState(CrackApi("http://127.0.0.1:8000",MemoryStore()),scope)
        val alex = Member(1,"alex","lime")
        val james = Member(2,"james","peach")
        val sarah = Member(3,"sarah","lilac")
        val nina = Member(4,"nina","heart")
        val cooking = Crack(1,alex,"My cooking brings the whole building together.",6,2,5)
        val chat = Crack(2,james,"I count carrying this group chat as strength training.",3,2,2)
        val lines = listOf(
            Dish(2,1,null,james,"Yeah, in the parking lot. In pajamas.",false,3,1),
            Dish(1,1,null,sarah,"Your regulars arrive in a fire truck.",false,2,1),
            Dish(3,1,2,alex,"And you still came down with a plate.",false,4,1),
            Dish(4,1,3,james,"Someone had to collect evidence.",false,5,0),
            Dish(5,1,1,alex,"Table for six. Same time every Friday.",false,6,0)
        )
        fun render(name: String, width: Int = 390, height: Int = 844, dark: Boolean = false, scale: Float = 1f) {
            val scene = ImageComposeScene(width=width*2,height=height*2,density=Density(2f,scale)) {
                CrackApp(state,dark)
            }
            try {
                repeat(3) { scene.render().close() }
                val bytes = scene.render().use { it.encodeToData(EncodedImageFormat.PNG)!!.bytes }
                assertTrue(bytes.size > 3000)
                File(output,"$name.png").writeBytes(bytes)
            } finally { scene.close() }
        }
        try {
            state.screen = Screen.Welcome
            render("welcome")
            state.user = nina
            state.feed = listOf(cooking,chat)
            state.previews = mapOf(1L to lines.first(),
                2L to Dish(8,2,null,sarah,"Then why do you skip leg day?",false,3,0))
            state.hasMore = true
            state.screen = Screen.Home
            render("home")
            render("home-small",320,720)
            render("home-dark",dark=true)
            render("home-large-text",320,720,scale=1.35f)
            render("home-landscape",844,390)
            render("home-tablet",800,1024,dark=true)
            state.screen = Screen.Thread
            state.discussion = Discussion(cooking,lines.associateBy { it.id },setOf(2L,3L))
            render("thread-phone")
            render("thread-dark",dark=true)
            render("thread",height=1170)
            render("thread-small",width=320,height=1320)
            render("thread-large-text",320,1620,dark=true,scale=1.35f)
            state.user = alex
            render("creator-dark",height=1170,dark=true)
            state.confirmEnd=true
            render("confirmation")
            state.confirmEnd=false
            val done = cooking.copy(endedAt="2026-01-01T12:00:00Z",revision=7)
            state.discussion = state.discussion!!.copy(root=done)
            render("ended")
            state.screen = Screen.Mine
            state.mineFilter = Filter.Ended
            state.feed = listOf(done)
            state.hasMore = false
            render("mine")
            state.screen = Screen.Home
            state.draft = Draft(text = "My cooking brings the whole building together.")
            render("new-crack")
            state.screen = Screen.Thread
            state.discussion = state.discussion!!.copy(root=cooking)
            state.draft = Draft(1,2,"And you still came down with a plate.")
            render("reply")
            render("reply-short",width=320,height=290)
            render("reply-dark",dark=true)
            state.confirmDiscard=true
            render("discard")
            state.confirmDiscard=false
            state.user = nina
            state.discussion = state.discussion!!.copy(root=done)
            state.draft = Draft(1,2,"Someone had to save the leftovers.",closed=true)
            render("unsent")
        } finally { scope.cancel(); state.api.close() }
    }
}
