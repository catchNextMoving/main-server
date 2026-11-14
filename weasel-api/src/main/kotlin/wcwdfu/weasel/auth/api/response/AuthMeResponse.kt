package wcwdfu.weasel.auth.api.response

import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@kotlin.jvm.JvmRecord
data class AuthMeResponse(
    val provider: String?,
    val sub: String?,
    val userId: Long?,
    val email: String?,
    val emailVerified: Boolean,
    val nickname: String?,
    val name: String?,
    val picture: String?,
    val phoneNumber: String?,
    val nicknameChangedAt: Instant?,
    val nicknameChangeAvailableAt: Instant?,
    val role: String?,
    val accountTier: AccountTier?,
    val status: String?,
    val tokenBalance: Long,
    val identityVerified: Boolean
) {
    companion object {
        fun from(
            userAccount: UserAccount, accountTier: AccountTier?, tokenBalance: Long, identityVerified: Boolean
        ): AuthMeResponse {
            return AuthMeResponse(
                "google",
                userAccount.googleSub,
                userAccount.id,
                userAccount.email,
                userAccount.emailVerified,
                userAccount.getNickname(),
                userAccount.name,
                userAccount.pictureUrl,
                userAccount.contactPhoneE164,
                userAccount.nicknameChangedAt,
                userAccount.nicknameChangeAvailableAt,
                userAccount.role!!.name.lowercase(),
                accountTier,
                userAccount.status!!.name.lowercase(),
                tokenBalance,
                identityVerified
            )
        }
    }
}
