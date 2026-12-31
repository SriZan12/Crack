package app.crack

interface CredentialStore {
    fun read(): String?
    fun write(value: String?): Boolean
}

class MemoryStore : CredentialStore {
    private var current: String? = null
    override fun read() = current
    override fun write(value: String?): Boolean { current = value; return true }
}
