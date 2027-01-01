package app.crack.data

/** A bare origin is also the boundary for a persisted device session. */
internal class ApiTarget(val origin: String) {
    val environment: String = when {
        origin == "https://127.0.0.1:18443" -> "qa"
        Regex("""http://(127\.0\.0\.1|localhost|10\.0\.2\.2):[1-9][0-9]{0,4}""").matches(origin) &&
            origin.substringAfterLast(':').toInt() <= 65535 -> "dev"
        Regex("""https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""").matches(origin) &&
            origin.length <= 261 && origin.substringAfterLast('.') !in
            setOf("invalid", "localhost", "local", "test", "example", "internal") -> "prod"
        else -> throw IllegalArgumentException("Expected a local development origin or a public HTTPS hostname.")
    }
}
