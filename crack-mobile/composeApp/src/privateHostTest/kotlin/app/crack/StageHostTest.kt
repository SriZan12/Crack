package app.crack

import app.crack.domain.*
import app.crack.data.CrackBackend

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StageHostTest {
    @Test fun stagingIdentityAndPublicCertificate() {
        assumeTrue(BuildConfig.BUILD_TYPE == "staging")
        val app = RuntimeEnvironment.getApplication()
        assertEquals("app.crack.mobile.staging",app.packageName)
        assertEquals("https://127.0.0.1:18443",BuildConfig.ORIGIN)
        assertFalse(BuildConfig.DEBUG)
        val raw = app.resources.getIdentifier("crack_stage_ca", "raw", app.packageName)
        val ca = app.resources.openRawResource(raw).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        ca.checkValidity()
        assertEquals(0,ca.basicConstraints)
    }

    @Test fun realTlsAndSocketFromStagingVariant() {
        assumeTrue(BuildConfig.BUILD_TYPE == "staging" &&
            System.getenv("CRACK_TEST_ORIGIN") == "https://127.0.0.1:18443")
        runBlocking {
            withTimeout(90_000) {
                val api = CrackBackend(BuildConfig.ORIGIN, { null }, { true })
                try {
                    api.account.authenticate(AuthMode.Register, "stage" + requestId().take(7), requestId(), "lime")
                    val root = api.conversations.publish(Draft(text = "Are we live?"))
                    val ready = CompletableDeferred<Unit>()
                    val stream = async {
                        api.conversations.watch(root.id,0).onEach { if (it.isEmpty()) ready.complete(Unit) }
                            .toList().flatten()
                    }
                    ready.await()
                    api.conversations.end(root.id)
                    assertEquals(listOf("crack.created","crack.ended"), stream.await().map { it.type })
                    api.account.logout()
                } finally { api.close() }
            }
        }
    }
}
