package app.crack

import app.crack.domain.*
import app.crack.data.CrackBackend

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Requires a signed-out staging app and the matching private backend over ADB reverse. */
@RunWith(AndroidJUnit4::class)
class PrivateDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun see(text: String) {
        ui.waitUntil(45_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun createReplyAndCloseOnDevice() {
        check(BuildConfig.APPLICATION_ID == "app.crack.mobile.staging")
        check(BuildConfig.ORIGIN == "https://127.0.0.1:18443")
        val suffix = requestId().take(8)
        val owner = "phone$suffix"
        val body = "My alarm snoozes me. $suffix"
        val dish = "It asked for five more minutes."
        val reply = "We are still negotiating."
        val other = CrackBackend(BuildConfig.ORIGIN, { null }, { true })
        try {
            see("Grab the mic")
            ui.onNodeWithContentDescription("Username").performTextInput(owner)
            ui.onNodeWithContentDescription("Password").performTextInput(requestId())
            ui.onNodeWithText("Explore cracks").performScrollTo().performClick()
            see("I’ve saved it")
            ui.onNodeWithText("I’ve saved it").performScrollTo().performClick()
            see("New crack")
            ui.waitUntil(45_000) { ui.onAllNodes(hasText("New crack") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            ui.activityRule.scenario.recreate()
            see("New crack")
            ui.waitUntil(45_000) { ui.onAllNodes(hasText("New crack") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("New crack").performClick()
            ui.onNodeWithContentDescription("New crack").performTextInput(body)
            ui.onNodeWithText("Post crack").performClick()
            see("End crack")
            val root = runBlocking {
                other.account.authenticate(AuthMode.Register, "guest$suffix", requestId(), "peach")
                val root = other.feed.history(false, Filter.Open).results.single { it.body == body }
                other.conversations.answer(Draft(root.id, text = dish))
                root
            }
            see(dish)
            ui.onNodeWithText("Dish back").performScrollTo().performClick()
            ui.onNodeWithContentDescription("Dish back").performTextInput(reply)
            ui.onNodeWithContentDescription("Send Dish back").performClick()
            ui.waitUntil(45_000) { ui.onAllNodesWithContentDescription("Dish back").fetchSemanticsNodes().isEmpty() }
            see(reply)
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            ui.onNodeWithText("End crack").performClick()
            see("End this crack?")
            ui.onAllNodesWithText("End crack").onLast().performClick()
            see("This crack has ended. You can still read every reply.")
            runBlocking {
                val done = other.conversations.crack(root.id)
                check(done.closed && done.directCount == 1 && done.totalCount == 2)
                other.account.logout()
            }
            ui.onNodeWithContentDescription("Your account").performClick()
            see("Sign out")
            ui.onNodeWithText("Sign out").performScrollTo().performClick()
            see("Grab the mic")
        } finally { other.close() }
    }
}
