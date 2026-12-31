package app.crack.domain

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class Member(val id: Long, val username: String, val avatar: String)

data class Crack(
    val id: Long, val author: Member, val body: String, val revision: Long,
    val directCount: Int,
    val totalCount: Int,
    val endedAt: String? = null
) {
    val closed get() = endedAt != null
    val replies get() = totalCount - directCount
}

data class Dish(
    val id: Long, val crackId: Long,
    val parentId: Long?, val author: Member?,
    val body: String?, val hidden: Boolean, val position: Long,
    val childCount: Int
)

data class Receipt(
    val id: Long, val crackId: Long?,
    val dishId: Long?
)

data class Page<T>(
    val results: List<T>,
    val before: Long? = null,
    val after: Long? = null,
    val previews: List<Dish>? = null
)

data class Event(
    val type: String, val position: Long = 0,
    val dishId: Long? = null,
    val parentId: Long? = null,
    val revision: Long = 0
)

data class Target(val crack: Long? = null, val dish: Long? = null) {
    init { require((crack == null) != (dish == null)) }
}

@OptIn(ExperimentalUuidApi::class)
fun requestId() = Uuid.random().toString()

// UTF-16 surrogate pairs count as one character in Django's text limit.
fun String.characterCount(): Int = indices.count { i ->
    i == 0 || !this[i].isLowSurrogate() || !this[i-1].isHighSurrogate()
}

data class Draft(
    val root: Long? = null, val parent: Long? = null, val text: String = "",
    val key: String = requestId(), val closed: Boolean = false
) {
    val valid get() = !closed && text.trim().characterCount() in 1..500
    fun edit(value: String) = copy(
        text = value, key = if (text.trim() == value.trim()) key else requestId()
    )
}

sealed interface ThreadRow {
    data class Line(val dish: Dish, val depth: Int) : ThreadRow
    data class More(val parent: Long?, val before: Long) : ThreadRow
}

/** A null parent is the direct-Dish page. A missing entry means never loaded. */
data class Discussion(
    val root: Crack,
    val lines: Map<Long, Dish> = emptyMap(),
    val expanded: Set<Long> = emptySet(),
    val pages: Map<Long?, Long?> = emptyMap()
) {
    fun page(parent: Long?, result: Page<Dish>): Discussion {
        require(result.results.all { it.crackId == root.id && it.parentId == parent })
        return copy(lines = lines + result.results.associateBy { it.id },
            pages = pages + (parent to result.before))
    }

    fun merge(line: Dish): Discussion {
        require(line.crackId == root.id)
        val old = lines[line.id]
        val current = if (old != null && old.childCount > line.childCount)
            line.copy(childCount = old.childCount) else line
        return copy(lines = lines + (line.id to current))
    }

    /** Iterative preorder keeps call stack and Compose nesting constant at any depth. */
    fun rows(): List<ThreadRow> {
        val byParent = lines.values.groupBy { it.parentId }
        val result = mutableListOf<ThreadRow>()
        val stack = ArrayDeque<ThreadRow>()
        fun addChildren(parent: Long?, depth: Int) {
            pages[parent]?.let { stack.addLast(ThreadRow.More(parent, it)) }
            byParent[parent]?.sortedBy { it.id }?.forEach { stack.addLast(ThreadRow.Line(it, depth)) }
        }
        addChildren(null, 0)
        while (stack.isNotEmpty()) {
            val row = stack.removeLast()
            result.add(row)
            if (row is ThreadRow.Line && row.dish.id in expanded)
                addChildren(row.dish.id, row.depth + 1)
        }
        return result
    }
}
