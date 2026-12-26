package app.crack

import android.content.ContentProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
