package app.crack.domain

class ModeratePost(private val api: ModerationRepository) {
    suspend operator fun invoke(target: Target, reason: String?) {
        if (reason != null) api.flag(target, reason)
        api.flag(target)
    }
}
