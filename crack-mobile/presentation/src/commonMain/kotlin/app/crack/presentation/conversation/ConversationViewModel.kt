package app.crack.presentation

import app.crack.domain.*

sealed interface ConversationAction : AppAction {
    data class Open(val root: Crack, val write: Boolean = false, val replyTo: Long? = null) : ConversationAction
    data class Expand(val parent: Long) : ConversationAction
    data class LoadPage(val parent: Long?, val cursor: Long?) : ConversationAction
    data class Focused(val id: Long) : ConversationAction
    data class Seen(val id: Long) : ConversationAction
    data object ConfirmEnd : ConversationAction
    data object End : ConversationAction
}

data class ConversationUiState(
    val discussion: Discussion? = null,
    val applied: Long = 0,
    val offline: Boolean = false,
    val focusDish: Long? = null,
    val activityDish: Long? = null,
    val confirmEnd: Boolean = false
)

class ConversationViewModel(
    private val conversations: ConversationRepository,
    private val openConversation: OpenConversation,
    private val sync: ConversationSync,
    initial: ConversationUiState = ConversationUiState()
) : FeatureViewModel<ConversationUiState>(initial) {
    internal fun reset() = replace(ConversationUiState())
    internal fun enter(discussion: Discussion, focus: Long? = null) =
        replace(ConversationUiState(discussion, discussion.root.revision, focusDish = focus))

    internal suspend fun open(action: ConversationAction.Open): Discussion {
        val discussion = openConversation(action.root.id, action.replyTo)
        val focus = action.replyTo?.takeIf {
            !discussion.root.closed && discussion.lines[it]?.canPreview(discussion.root.id) == true
        }
        enter(discussion, focus)
        return discussion
    }

    internal fun focused(id: Long) = update { if (id == it.focusDish) it.copy(focusDish = null) else it }
    internal fun seen(id: Long) = update { if (id == it.activityDish) it.copy(activityDish = null) else it }
    internal fun confirm(value: Boolean) = update { it.copy(confirmEnd = value) }

    private fun change(transform: (Discussion) -> Discussion) =
        update { it.copy(discussion = it.discussion?.let(transform)) }

    internal fun toggle(parent: Long): Boolean {
        val d = current.discussion ?: return false
        if (parent !in d.expanded && parent !in d.pages) return false
        change { it.copy(expanded = if (parent in it.expanded) it.expanded - parent else it.expanded + parent) }
        return true
    }

    internal suspend fun loadPage(action: ConversationAction.LoadPage) {
        val id = current.discussion?.root?.id ?: return
        val (parent, cursor) = action
        val rows = conversations.children(id, parent, cursor)
        change { d ->
            d.page(parent, rows).copy(expanded = if (parent == null) d.expanded else d.expanded + parent)
        }
    }

    internal fun rename(user: Member) = change { d ->
        d.copy(
            root = if (d.root.author.id == user.id) d.root.copy(author = user) else d.root,
            lines = d.lines.mapValues { (_, line) -> if (line.author?.id == user.id) line.copy(author = user) else line }
        )
    }

    internal fun hide(id: Long) = change { d ->
        val line = d.lines[id] ?: return@change d
        d.merge(line.copy(author = null, body = null, hidden = true))
    }

    internal suspend fun restore(id: Long) {
        if (current.discussion?.lines?.containsKey(id) != true) return
        val line = conversations.dish(id)
        change { it.merge(line) }
    }

    internal suspend fun posted(line: Dish) {
        val parentId = line.parentId
        val d = current.discussion ?: return
        update { it.copy(
            activityDish = null, focusDish = line.id,
            discussion = d.merge(line).copy(expanded = if (parentId == null) d.expanded else d.expanded + parentId)
        ) }
        val root = conversations.crack(line.crackId)
        val parent = parentId?.let { conversations.dish(it) }
        val siblings = if (parent != null && parent.id !in d.pages) conversations.children(root.id, parent.id) else null
        change { latest ->
            var updated = latest.withRoot(root)
            if (parent != null) updated = updated.merge(parent)
            if (siblings != null) updated = updated.page(parentId, siblings)
            updated
        }
    }

    private fun close(root: Crack) = update {
        it.copy(discussion = it.discussion?.withRoot(root), confirmEnd = false, activityDish = null)
    }

    internal suspend fun refreshClosed(id: Long) = close(conversations.crack(id))
    internal suspend fun end(id: Long) = close(conversations.end(id))

    internal suspend fun monitor(id: Long, member: Long?, onClosed: () -> Unit) {
        sync.monitor(id, current.applied, { current.discussion }, { offline ->
            update { it.copy(offline = offline) }
        }) { batch ->
            val d = current.discussion?.takeIf { it.root.id == id } ?: return@monitor
            val merged = batch.merge(d)
            update { old ->
                old.copy(
                    discussion = merged,
                    applied = batch.events.last().position,
                    activityDish = if (merged.root.closed) null else batch.arrival(d, merged, member) ?: old.activityDish,
                    confirmEnd = old.confirmEnd && !merged.root.closed
                )
            }
            if (merged.root.closed) onClosed()
        }
    }
}
