package app.crack.data

import app.crack.domain.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class MemberDto(val id: Long, val username: String, val avatar: String)

@Serializable
internal data class SessionDto(
    val user: MemberDto, val access: String, val refresh: String,
    @SerialName("recovery_code") val recoveryCode: String? = null,
    val origin: String? = null
) {
    override fun toString() = "SessionDto(redacted)"
}

@Serializable
internal data class CrackDto(
    val id: Long, val author: MemberDto, val body: String, val revision: Long,
    @SerialName("direct_count") val directCount: Int,
    @SerialName("total_count") val totalCount: Int,
    @SerialName("ended_at") val endedAt: String? = null
)

@Serializable
internal data class DishDto(
    val id: Long, @SerialName("crack_id") val crackId: Long,
    @SerialName("parent_id") val parentId: Long?, val author: MemberDto?,
    val body: String?, val hidden: Boolean, val position: Long,
    @SerialName("child_count") val childCount: Int
)

@Serializable
internal data class ReceiptDto(
    val id: Long, @SerialName("crack_id") val crackId: Long?,
    @SerialName("dish_id") val dishId: Long?
)

@Serializable
internal data class PageDto<T>(
    val results: List<T>,
    @SerialName("next_before") val before: Long? = null,
    @SerialName("next_after") val after: Long? = null,
    // Absent on older servers. An empty array explicitly means no visible previews.
    val previews: List<DishDto>? = null
)

@Serializable
internal data class EventDto(
    val type: String, val position: Long = 0,
    @SerialName("dish_id") val dishId: Long? = null,
    @SerialName("parent_id") val parentId: Long? = null,
    val revision: Long = 0
)

internal fun MemberDto.toDomain() = Member(id, username, avatar)
internal fun CrackDto.toDomain() = Crack(id, author.toDomain(), body, revision, directCount, totalCount, endedAt)
internal fun DishDto.toDomain() = Dish(id, crackId, parentId, author?.toDomain(), body, hidden, position, childCount)
internal fun ReceiptDto.toDomain() = Receipt(id, crackId, dishId)
internal fun EventDto.toDomain() = Event(type, position, dishId, parentId, revision)
internal fun <T, R> PageDto<T>.toDomain(map: (T) -> R) =
    Page(results.map(map), before, after, previews?.map { it.toDomain() })
