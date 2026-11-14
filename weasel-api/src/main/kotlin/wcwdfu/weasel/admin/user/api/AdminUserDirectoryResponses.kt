package wcwdfu.weasel.admin.user.api

import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus
import java.time.Instant

class AdminUserDirectoryResponses private constructor() {
    @kotlin.jvm.JvmRecord
    data class UserPage(
        val items: MutableList<UserSummary>?,
        val page: Int,
        val size: Int,
        val totalItems: Long,
        val totalPages: Long,
        val hasPrevious: Boolean,
        val hasNext: Boolean
    )

    @kotlin.jvm.JvmRecord
    data class UserSummary(
        val userId: Long,
        val email: String?,
        val nickname: String?,
        val name: String?,
        val role: UserRole?,
        val searchAccountTier: AccountTier?,
        val effectiveJournalTier: JournalTier?,
        val status: UserStatus?,
        val createdAt: Instant?,
        val lastLoginAt: Instant?,
        val searchRequestCount: Long,
        val communityPostCount: Long,
        val communityCommentCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class UserStatistics(
        val asOf: Instant?,
        val loginUserCountLast7Days: Long,
        val loginUserCountLast30Days: Long,
        val newUserCountLast7Days: Long,
        val totalUserCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class Error(val code: String?, val message: String?, val details: MutableMap<String, Any?>?)
}
