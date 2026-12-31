package app.crack.presentation

import app.crack.domain.*
import app.crack.domain.Target
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class FeatureViewModelTest {
    private val member = Member(7, "alex", "lime")

    private class Account(private val member: Member) : AccountRepository {
        override var signedIn = false
        override suspend fun authenticate(mode: AuthMode, name: String, password: String, face: String): SignIn {
            signedIn = true
            return SignIn(member, "one-time")
        }
        override suspend fun me() = member
        override suspend fun update(name: String, face: String) = member.copy(username = name, avatar = face)
        override suspend fun logout() { signedIn = false }
    }

    @Test fun recoveryCodeIsTransientAndRedacted() = runTest {
        val account = Account(member)
        val auth = AuthViewModel(account)
        val sign = AuthAction.Sign(AuthMode.Register, member.username, "sensitive password", member.avatar)
        assertFalse(sign.toString().contains("sensitive password"))
        assertEquals(member, auth.sign(sign))
        assertEquals("one-time", auth.state.value.recovery)
        assertFalse(auth.state.value.toString().contains("one-time"))
        auth.clear()
        assertNull(auth.state.value.recovery)
        assertTrue(auth.signedIn)
    }

    @Test fun profileSaveEmitsTheServerMemberAndSignOutClearsIt() = runTest {
        val profile = ProfileViewModel(Account(member), ProfileUiState(member))
        val before = profile.state.value
        profile.save(ProfileAction.Save("alex2", "peach"))
        assertEquals(member, before.user)
        assertEquals(Member(7, "alex2", "peach"), profile.state.value.user)
        profile.identify(null)
        assertNull(profile.state.value.user)
    }

    @Test fun reportPrecedesHideAndRestoringRemovesOnlyTheSelectedReceipt() = runTest {
        val calls = mutableListOf<String?>()
        val first = Receipt(12, 2, null)
        val next = Receipt(11, null, 8)
        val repository = object : ModerationRepository {
            override suspend fun flag(target: Target, reason: String?): Receipt {
                assertEquals(2L, target.crack)
                calls += reason
                return first
            }
            override suspend fun hidden(before: Long?) =
                if (before == null) Page(listOf(first), before = first.id)
                else {
                    assertEquals(first.id, before)
                    Page(listOf(next))
                }
            override suspend fun restore(id: Long) { assertEquals(first.id, id) }
        }
        val model = ModerationViewModel(repository, ModeratePost(repository))
        val target = Target(crack = 2)
        model.options(target)
        model.hide(ModerationAction.Moderate(target, "Spam"))
        assertEquals(listOf("Spam", null), calls.toList())
        assertNull(model.state.value.options)
        model.load(false)
        model.load(true)
        assertEquals(listOf(first, next), model.state.value.hidden)
        assertNull(model.state.value.hiddenBefore)
        model.restore(first)
        assertEquals(listOf(next), model.state.value.hidden)
    }
}
