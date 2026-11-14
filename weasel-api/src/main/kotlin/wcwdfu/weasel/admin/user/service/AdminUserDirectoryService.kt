package wcwdfu.weasel.admin.user.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserStatistics
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.*
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.ActivityCounts
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.UserRecord
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.user.account.service.UserAccountTierService
import java.time.Clock
import java.time.Instant
import java.util.stream.Collectors

@Service
class AdminUserDirectoryService(
    private val repository: AdminUserDirectoryRepository,
    private val accountTierService: UserAccountTierService,
    private val journalPolicyService: TradingJournalPolicyService,
    private val clock: Clock
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun users(query: String?, page: Int, size: Int, lastLoginFrom: Instant?, lastLoginTo: Instant?): UserPage {
        if (page < 1) invalid("page must be at least 1.")
        if (size < 1 || size > 100) invalid("size must be between 1 and 100.")
        val asOf = clock.instant()
        val effectiveTo = if (lastLoginTo == null && lastLoginFrom != null) asOf else lastLoginTo
        if (lastLoginFrom != null && lastLoginFrom.isAfter(effectiveTo)) {
            invalid("lastLoginFrom must not be after lastLoginTo.")
        }
        val normalizedQuery: String? = if (query == null || query.isJavaBlank()) null else query.trim { it <= ' ' }
        val totalItems = repository.count(normalizedQuery, lastLoginFrom, effectiveTo)
        val totalPages = totalItems / size + (if (totalItems % size == 0L) 0 else 1)
        val users = if (page > totalPages) mutableListOf<UserRecord>() else
            repository.findPage(normalizedQuery, size, (page - 1).toLong() * size, lastLoginFrom, effectiveTo)
        val items = summaries(users, asOf)
        return UserPage(
            items, page, size, totalItems, totalPages,
            page > 1 && totalPages > 0, page < totalPages
        )
    }

    @Transactional(readOnly = true)
    fun statistics(): UserStatistics {
        val asOf = clock.instant()
        val statistics = repository.statistics(asOf)
        return UserStatistics(
            asOf, statistics!!.loginUserCountLast7Days, statistics.loginUserCountLast30Days,
            statistics.newUserCountLast7Days, statistics.totalUserCount
        )
    }

    private fun summaries(users: MutableList<UserRecord>, asOf: Instant?): MutableList<UserSummary> {
        if (users.isEmpty()) return mutableListOf<UserSummary>()
        val userIds = users.stream().map<Long>(UserRecord::id).toList()
        val roles = users.stream().collect(Collectors.toMap(UserRecord::id, { requireNotNull(it.role) }))
        val searchTiers = accountTierService.resolveAll(userIds, asOf!!)
        val journalPolicies = journalPolicyService.resolveAll(roles, asOf)
        val counts = repository.findActivityCounts(userIds)
        return users.stream().map<UserSummary> { user: UserRecord ->
            val activity = counts.getOrDefault(user.id, ActivityCounts.Companion.ZERO)
            UserSummary(
                user.id, user.email, user.nickname, user.name, user.role,
                searchTiers.get(user.id), journalPolicies.get(user.id)!!.tier,
                user.status, user.createdAt, user.lastLoginAt,
                activity.searchRequestCount, activity.communityPostCount, activity.communityCommentCount
            )
        }.toList()
    }

    private fun invalid(message: String?) {
        throw AdminUserDirectoryApiException(
            HttpStatus.BAD_REQUEST, "ADMIN_USER_INVALID_REQUEST", message
        )
    }
}
