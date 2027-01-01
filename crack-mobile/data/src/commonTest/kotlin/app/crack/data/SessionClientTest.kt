package app.crack.data

import app.crack.domain.AuthMode

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SessionClientTest {
    @Test fun credentialStorageExcludesOneTimeCodeAndRefreshIsSerialized() = runTest {
        var stored: String? = null
        var rotated = 0
        val member = """{"id":8000000001,"username":"nina","avatar":"heart"}"""
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/register/" -> respond(
                    """{"user":$member,"access":"old","refresh":"old-pair","recovery_code":"one-off"}""")
                "/api/v1/auth/refresh/" -> {
                    rotated++
                    respond("""{"user":$member,"access":"fresh","refresh":"new-pair"}""")
                }
                "/api/v1/me/" -> if (request.headers[HttpHeaders.Authorization] == "Bearer fresh")
                    respond(member) else respond("""{"code":"expired","detail":"Expired"}""", HttpStatusCode.Unauthorized)
                "/api/v1/auth/logout/" -> respond("",HttpStatusCode.NoContent)
                else -> error("unexpected request")
            }
        }
        val api = CrackBackend("http://127.0.0.1:8000", { stored }, { stored = it; true }, HttpClient(engine))
        try {
            assertEquals("one-off",api.account.authenticate(AuthMode.Register,"nina","test password","heart").recoveryCode)
            assertFalse(stored!!.contains("one-off"))
            val users = List(6) { async { api.account.me() } }.awaitAll()
            assertTrue(users.all { it.id == 8000000001L })
            assertEquals(1,rotated)
            assertFalse(stored!!.contains("old-pair"))
            api.account.logout()
            assertNull(stored)
        } finally { api.close() }
    }

    @Test fun noRemotePlaintextOrigin() {
        val http = HttpClient(MockEngine { error("No network call expected") })
        try {
            assertFailsWith<IllegalArgumentException> { CrackBackend("http://example.org", { null }, { true }, http) }
        } finally { http.close() }
    }
}

class ApiIsolationTest {
    @Test fun originsAreUnambiguous() {
        assertEquals("dev", ApiTarget("http://10.0.2.2:8000").environment)
        assertEquals("qa", ApiTarget("https://127.0.0.1:18443").environment)
        assertEquals("prod", ApiTarget("https://api.crack-demo.org").environment)
        listOf("http://192.168.1.75:8000", "https://localhost", "https://127.0.0.1:8000",
            "https://api.crack.invalid", "https://api.crack-demo.org/api/v1", "https://a@b.org",
            "https://app.dev?token=1", "http://127.0.0.1:65536").forEach { origin ->
            assertFailsWith<IllegalArgumentException> { ApiTarget(origin) }
        }
    }

    @Test fun credentialsStayWithTheIssuingOrigin() = runTest {
        var saved: String? = null
        fun open(origin: String) = CrackBackend(origin, { saved }, { saved = it; true }, HttpClient(MockEngine {
            assertEquals("prod", it.headers["X-Crack-Environment"])
            respond("""{"user":{"id":1,"username":"qa","avatar":"lime"},"access":"temp","refresh":"temp-r"}""")
        }))
        val prod = "https://api.crack-demo.org"
        val original = open(prod)
        original.account.authenticate(AuthMode.Login, "qa", "test-only", "lime")
        original.close()
        for (origin in listOf(prod, "https://other.crack-demo.org", "http://localhost:8000", "https://127.0.0.1:18443")) {
            val reopened = open(origin)
            try { assertEquals(origin == prod, reopened.account.signedIn) } finally { reopened.close() }
        }
    }
}
