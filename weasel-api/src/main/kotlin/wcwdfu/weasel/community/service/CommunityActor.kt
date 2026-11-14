package wcwdfu.weasel.community.service

import com.fasterxml.jackson.annotation.JsonProperty
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole

@kotlin.jvm.JvmRecord
data class CommunityActor(val user: UserAccount?) {
    fun userId(): Long? { return user!!.id }

    @get:JsonProperty("admin")
    val isAdmin: Boolean
        get() = user!!.role == UserRole.ADMIN
}
