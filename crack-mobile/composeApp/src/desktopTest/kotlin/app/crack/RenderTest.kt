package app.crack

import app.crack.domain.*
import app.crack.presentation.*

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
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
        var nav = NavigationState(Screen.Welcome)
        var profile = ProfileUiState()
        var home = HomeUiState()
        var thread = ConversationUiState()
        var composer = ComposerUiState()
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
                CrackApp(AppUiState(nav, profile = profile, home = home, thread = thread, composer = composer), {}, dark)
            }
            try {
                repeat(3) { scene.render().close() }
                val bytes = scene.render().use { it.encodeToData(EncodedImageFormat.PNG)!!.bytes }
                assertTrue(bytes.size > 3000)
                File(output,"$name.png").writeBytes(bytes)
            } finally { scene.close() }
        }
        render("welcome")
        profile = profile.copy(user = nina)
        val ivy = Member(5,"ivy","sky")
        val zoe = Member(6,"zoe","heart")
        fun comic(id: Long, author: Member, joke: String, guest: Member, body: String, count: Int) {
            home = home.copy(feed = home.feed + (Crack(id, author, joke, count + 1L, count, count)))
            home = home.copy(previews = home.previews + (id to Dish(id, id, null, guest, body, false, count + 1L, 0)))
        }
        comic(3, alex, "My houseplants started a support group.", james, "They meet at the sink.", 2)
        comic(4, sarah, "I run marathons. Mostly on Netflix.", ivy, "Your remote deserves a medal.", 3)
        comic(1, zoe, cooking.body, james, "In the parking lot. In pajamas.", 2)
        comic(5, ivy, "My salary loves to travel.", sarah, "First stop, your landlord.", 3)
        comic(6, james, "I have a beach body.", zoe, "Which beach lost it?", 1)
        home = home.copy(feed = home.feed + (chat.copy(directCount = 0, totalCount = 0, revision = 1)))
        comic(7, alex, "Is this joke long enough? ".repeat(19), james, "Probably. ".repeat(50), 1234)
        home = home.copy(hasMore = true)
        nav = nav.copy(screen = Screen.Home)
        render("home")
        render("home-360",360,720)
        render("home-390",390,772)
        home = home.copy(dishesMasked = true, revealed = setOf(3L))
        render("home-reveal",390,772)
        home = home.copy(dishesMasked = false, revealed = emptySet())
        render("home-small",320,720)
        render("home-dark",dark=true)
        render("home-large-text",320,720,scale=1.35f)
        render("home-landscape",844,390)
        render("home-tablet",800,1024,dark=true)
        nav = nav.copy(screen = Screen.Thread)
        thread = thread.copy(discussion = Discussion(cooking,lines.associateBy { it.id },setOf(2L,3L)))
        render("thread-phone")
        render("thread-dark",dark=true)
        render("thread",height=1170)
        render("thread-small",width=320,height=1320)
        render("thread-large-text",320,1620,dark=true,scale=1.35f)
        profile = profile.copy(user = alex)
        render("creator-dark",height=1170,dark=true)
        thread = thread.copy(confirmEnd = true)
        render("confirmation")
        thread = thread.copy(confirmEnd = false)
        val done = cooking.copy(endedAt="2026-01-01T12:00:00Z",revision=7)
        thread = thread.copy(discussion = thread.discussion!!.copy(root=done))
        render("ended")
        nav = nav.copy(screen = Screen.Mine)
        home = home.copy(mineFilter = Filter.Ended)
        home = home.copy(previews = emptyMap())
        home = home.copy(feed = listOf(done))
        home = home.copy(hasMore = false)
        render("mine")
        nav = nav.copy(screen = Screen.Home)
        composer = composer.copy(draft = Draft(text = "My cooking brings the whole building together."))
        render("new-crack")
        nav = nav.copy(screen = Screen.Thread)
        thread = thread.copy(discussion = thread.discussion!!.copy(root=cooking))
        composer = composer.copy(draft = Draft(1,2,"And you still came down with a plate."))
        render("reply")
        render("reply-short",width=320,height=290)
        render("reply-dark",dark=true)
        composer = composer.copy(confirmDiscard = true)
        render("discard")
        composer = composer.copy(confirmDiscard = false)
        profile = profile.copy(user = nina)
        thread = thread.copy(discussion = thread.discussion!!.copy(root=done))
        composer = composer.copy(draft = Draft(1,2,"Someone had to save the leftovers.",closed=true))
        render("unsent")
    }
}
