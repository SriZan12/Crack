package app.crack

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ClientTest {
    private val alex = Member(1, "alex", "lime")
    private val root = Crack(22,alex,"Opening",1,0,0)
    private fun line(id: Long, parent: Long? = null) =
        Dish(id,22,parent,alex,"line",false,id+1,0)

    @Test fun unicodeAndWhitespace() {
        assertTrue(Draft(text = " 😁".trim().repeat(500)).valid)
        assertFalse(Draft(text = "😁".repeat(501)).valid)
        assertFalse(Draft(text = "\n  ").valid)
        assertFalse(Draft(text = "Late",closed = true).valid)
    }

    @Test fun stableRetryKey() {
        val draft = Draft(root=22,parent=4,text="Again")
        assertEquals(draft.key,draft.edit(" Again ").key)
        assertNotEquals(draft.key,draft.edit("Change").key)
        assertEquals(36,draft.key.length)
    }

    @Test fun branchesAndCursorsAreIndependent() {
        val d = Discussion(root).page(null,Page(listOf(line(1),line(2)),1))
            .page(1,Page(listOf(line(3,1),line(4,1)),3))
            .page(2,Page(listOf(line(5,2))))
            .copy(expanded=setOf(1L,2L))
        val rows = d.rows()
        assertEquals(listOf(2L,5L,1L,4L,3L),rows.filterIsInstance<ThreadRow.Line>().map { it.dish.id })
        assertEquals(listOf(3L,1L),rows.filterIsInstance<ThreadRow.More>().map { it.before })
        val subset = d.copy(expanded=setOf(2L)).rows()
        assertEquals(listOf(2L,5L,1L),subset.filterIsInstance<ThreadRow.Line>().map { it.dish.id })
        assertFailsWith<IllegalArgumentException> { d.merge(line(33).copy(crackId=42)) }
    }

    @Test fun noRecursionOrDuplicateRows() {
        val chain = (1L..4000L).associateWith { line(it, (it-1).takeIf { p -> p>0 }) }
        val d = Discussion(root,chain,chain.keys).merge(line(4000L,3999L))
        assertEquals(4000,d.rows().size)
        assertEquals(3999,(d.rows().last() as ThreadRow.Line).depth)
    }

    @Test fun redactedParentKeepsChildren() {
        val redacted = line(1).copy(author=null,body=null,hidden=true,childCount=1)
        val d = Discussion(root).merge(redacted).merge(line(2,1)).copy(expanded=setOf(1L))
        assertEquals(2,d.rows().size)
        assertNull((d.rows()[0] as ThreadRow.Line).dish.author)
    }

    @Test fun credentialStorageExcludesOneTimeCodeAndRefreshIsSerialized() = runTest {
        val storage = MemoryStore()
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
        val api = CrackApi("https://example.invalid",storage,HttpClient(engine))
        try {
            assertEquals("one-off",api.authenticate("register","nina","test password","heart"))
            assertFalse(storage.read()!!.contains("one-off"))
            val users = List(6) { async { api.me() } }.awaitAll()
            assertTrue(users.all { it.id == 8000000001L })
            assertEquals(1,rotated)
            assertFalse(storage.read()!!.contains("old-pair"))
            api.logout()
            assertNull(storage.read())
        } finally { api.close() }
    }

    @Test fun noRemotePlaintextOrigin() {
        val http = HttpClient(MockEngine { error("No network call expected") })
        try {
            assertFailsWith<IllegalArgumentException> { CrackApi("http://example.org",MemoryStore(),http) }
        } finally { http.close() }
    }
}
