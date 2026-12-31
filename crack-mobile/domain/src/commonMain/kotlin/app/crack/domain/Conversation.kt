package app.crack.domain

fun Discussion.canWrite(member: Long, parent: Long?): Boolean =
    !root.closed && if (parent == null) root.author.id != member else lines[parent]?.hidden == false

fun Crack.canEnd(member: Long?) = !closed && author.id == member

fun Discussion.withRoot(new: Crack): Discussion {
    require(new.id == root.id)
    return if (new.revision >= root.revision) copy(root = new) else this
}

class OpenConversation(private val api: ConversationRepository) {
    suspend operator fun invoke(id: Long, replyTo: Long?): Discussion {
        val root = api.crack(id)
        val initial = api.children(id, null)
        // Hidden rows or new arrivals may push a visible preview off page one.
        val target = if (root.closed || replyTo == null) null else {
            val line = initial.results.firstOrNull { it.id == replyTo }
                ?: if (initial.before != null) {
                    try { api.dish(replyTo) }
                    catch (e: RepositoryException) { if (e.failure == Failure.Unavailable) null else throw e }
                } else null
            line?.takeIf { it.id == replyTo && it.canPreview(id) }
        }
        val thread = Discussion(root).page(null, initial)
        return if (target == null) thread else thread.merge(target)
    }
}

class PublishCrack(private val api: ConversationRepository) {
    suspend operator fun invoke(draft: Draft): Discussion {
        require(draft.valid && draft.root == null)
        val root = api.publish(draft)
        // A successful retry can return an older Crack with an existing conversation.
        val page = if (root.directCount > 0) api.children(root.id, null) else Page<Dish>(emptyList())
        return Discussion(root).page(null, page)
    }
}
