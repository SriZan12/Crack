package app.crack

import app.crack.domain.*
import app.crack.presentation.*

import android.content.ContentProvider
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Host-side Android tests. No network requests or real device credentials are needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class AndroidEntryTest {
    // Android starts manifest providers before the activity. Robolectric needs this step explicitly.
    @get:Rule(order = 0) val resources: ExternalResource = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            val authority = "${app.packageName}.resources.AndroidContextProvider"
            val provider = checkNotNull(app.packageManager.resolveContentProvider(authority, 0))
            Robolectric.setupContentProvider(Class.forName(provider.name).asSubclass(ContentProvider::class.java))
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    // Hit-test the asymmetric card outlines with Android path geometry.
    @Config(qualifiers = "w360dp-h745dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun comicStripRevealsOneDishWithoutExposingTheOthers() {
        val scope = CoroutineScope(Dispatchers.Main)
        val api = testBackend()
        val host = Member(1, "alex", "lime")
        val comic = Member(2, "sarah", "lilac")
        val user = Member(3, "me", "heart")
        val feed = (1L..8L).map { Crack(it, host, "I run marathons. Mostly on Netflix. $it", 2, 1, 1) }
        val previews = feed.associate { it.id to
            Dish(it.id, it.id, null, comic, "Your remote deserves medal ${it.id}.", false, 2, 0) }
        val state = testModel(api, scope, user, Screen.Home, feed, previews)
        try {
            with(compose) {
                runOnUiThread { activity.setContent { CrackApp(state.collectUiState(), state::dispatch) } }
                onNodeWithText(state.home.state.value.feed[4].body).assertIsDisplayed()
                onNodeWithText("Your remote deserves medal 5.").assertIsDisplayed()
                val fifth = onNodeWithText(state.home.state.value.feed[4].body).fetchSemanticsNode().boundsInRoot
                val dock = onNodeWithText("New crack").fetchSemanticsNode().boundsInRoot
                check(fifth.bottom < dock.top) { "Fifth strip overlaps the dock" }
                onNodeWithText("Hide Dishes").performClick()
                onNodeWithText("Your remote deserves medal 1.").assertDoesNotExist()
                onAllNodesWithText("Reveal").onFirst().performClick()
                onNodeWithText("Your remote deserves medal 1.").assertIsDisplayed()
                onNodeWithText("Your remote deserves medal 2.").assertDoesNotExist()
                onNodeWithText("Show Dishes").performClick()
                onNodeWithText("Your remote deserves medal 2.").assertIsDisplayed()
                onNodeWithContentDescription("Your account").performClick()
                onNodeWithText("Sign out").assertExists()
            }
        } finally { scope.cancel(); api.close() }
    }

    @Test fun configurationChangeRetainsTheSameFeatureGraph() {
        with(compose) {
            onNodeWithText("Grab the mic").assertIsDisplayed()
            val model = runOnIdle { ViewModelProvider(activity)[AndroidClient::class.java].model }
            activityRule.scenario.recreate()
            onNodeWithText("Grab the mic").assertIsDisplayed()
            runOnIdle { check(model === ViewModelProvider(activity)[AndroidClient::class.java].model) }
        }
    }

    @Test fun registrationRequiresCredentialsAndResetsOnRecreation() {
        with(compose) {
            onNodeWithText("Grab the mic").assertIsDisplayed()
            onNodeWithText("Explore cracks").assertIsNotEnabled()
            onNodeWithContentDescription("Username").performTextInput("qa_local")
            onNodeWithContentDescription("Password").performTextInput("short")
            onNodeWithText("Explore cracks").assertIsNotEnabled()
            onNodeWithText("Use at least 10 characters").assertExists()
            onNodeWithContentDescription("Show Password").performScrollTo().performClick()
            onNodeWithContentDescription("Hide Password").performClick()
            onNodeWithContentDescription("Password").performTextInput(" and longer")
            onNodeWithText("Use at least 10 characters").assertDoesNotExist()
            onNodeWithText("Explore cracks").assertIsEnabled()
            activityRule.scenario.recreate()
            onNodeWithText("Grab the mic").assertIsDisplayed()
            onNodeWithText("Explore cracks").assertIsNotEnabled()
            onNodeWithText("qa_local").assertDoesNotExist()
        }
    }

    @Test @Config(qualifiers = "w720dp-h360dp-land-night")
    fun loginAndRecoveryAreReachableInShortLandscapeWindow() {
        with(compose) {
            onNodeWithText("Already joined? Sign in").performScrollTo().performClick()
            onNodeWithText("Sign in").assertIsNotEnabled()
            onNodeWithText("Forgot password?").performScrollTo().performClick()
            onNodeWithContentDescription("Recovery code").performScrollTo().assertIsDisplayed()
            onNodeWithText("Back to sign in").performScrollTo().performClick()
            onNodeWithText("Welcome back").performScrollTo().assertIsDisplayed()
            onNodeWithText("Create account").performScrollTo().performClick()
            onNodeWithText("Grab the mic").performScrollTo().assertIsDisplayed()
        }
    }
}
