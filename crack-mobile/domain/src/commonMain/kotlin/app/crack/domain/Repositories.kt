package app.crack.domain

import kotlinx.coroutines.flow.Flow

enum class AuthMode { Login, Register, Recover }
enum class Filter { Open, Ended, All }

class SignIn(val user: Member, val recoveryCode: String?)

enum class Failure { Expired, Unavailable, Closed, Rejected, RateLimited, Storage }

open class RepositoryException(
    val failure: Failure, message: String? = null, val waitSeconds: Long = 0
) : Exception(message)

interface AccountRepository {
    val signedIn: Boolean
    suspend fun authenticate(mode: AuthMode, name: String, password: String, face: String): SignIn
    suspend fun me(): Member
    suspend fun update(name: String, face: String): Member
    suspend fun logout()
}

interface FeedRepository {
    suspend fun random(recent: List<Long>, limit: Int = 2): Page<Crack>
    suspend fun history(mine: Boolean, filter: Filter, before: Long? = null): Page<Crack>
}

interface ConversationRepository {
    suspend fun crack(id: Long): Crack
    suspend fun dish(id: Long): Dish
    suspend fun children(root: Long, parent: Long?, before: Long? = null, limit: Int = 20): Page<Dish>
    suspend fun publish(draft: Draft): Crack
    suspend fun answer(draft: Draft): Dish
    suspend fun end(id: Long): Crack
    suspend fun events(id: Long, after: Long): Page<Event>
    fun watch(id: Long, after: Long): Flow<List<Event>>
}

interface ModerationRepository {
    suspend fun flag(target: Target, reason: String? = null): Receipt
    suspend fun hidden(before: Long? = null): Page<Receipt>
    suspend fun restore(id: Long)
}
