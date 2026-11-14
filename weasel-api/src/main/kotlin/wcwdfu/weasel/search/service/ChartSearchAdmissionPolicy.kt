package wcwdfu.weasel.search.service

import kotlin.math.max
import java.util.EnumSet

import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.ChartSearchRateLimitProperties
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.Supplier

@Component
class ChartSearchAdmissionPolicy(
    private val userAccountRepository: UserAccountRepository,
    private val searchRequestRepository: ChartSearchRequestRepository,
    private val rateLimit: ChartSearchRateLimitProperties,
    private val clock: Clock
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun assertCanStart(userId: Long?, threadId: Long) {
        val user = userAccountRepository.findByIdForUpdate(userId)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("User was not found while reserving a chart search.") })

        if (searchRequestRepository.existsByThreadIdAndStatusIn(threadId, ACTIVE_STATUSES)) {
            throw ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_THREAD_SEARCH_ALREADY_RUNNING",
                "A search is already running in this chat thread.",
                java.util.Map.of<String, Any?>("threadId", threadId)
            )
        }

        val activeSearchCount = searchRequestRepository.countByUserAccountIdAndStatusIn(userId, ACTIVE_STATUSES)
        if (activeSearchCount >= MAX_ACTIVE_SEARCHES_PER_USER) {
            throw ChatApiException(
                HttpStatus.CONFLICT,
                "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED",
                "Concurrent search limit exceeded.",
                java.util.Map.of<String, Any?>("maxConcurrentSearches", MAX_ACTIVE_SEARCHES_PER_USER)
            )
        }

        if (user.role == UserRole.USER) assertWithinRateLimit(userId)
    }

    private fun assertWithinRateLimit(userId: Long?) {
        val now = clock.instant()
        val recentStarts = searchRequestRepository.findRecentCreatedAtByUserId(
            userId,
            now.minus(rateLimit.window()),
            PageRequest.of(0, rateLimit.maxRequests())
        )
        if (recentStarts.size < rateLimit.maxRequests()) return

        // The limit-th newest request must expire, even when a lowered limit is already exceeded.
        val availableAt: Instant? = recentStarts.last().plus(rateLimit.window())
        val wait = Duration.between(now, availableAt)
        val retryAfterSeconds: Long = max(1, wait.getSeconds() + (if (wait.getNano() == 0) 0 else 1))
        throw ChatApiException(
            HttpStatus.TOO_MANY_REQUESTS,
            "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED",
            "Search request limit exceeded. Please try again later.",
            java.util.Map.of<String, Any?>(
                "maxRequests", rateLimit.maxRequests(),
                "windowSeconds", rateLimit.window()!!.toSeconds(),
                "retryAfterSeconds", retryAfterSeconds
            )
        )
    }

    companion object {
        const val MAX_ACTIVE_SEARCHES_PER_USER: Int = 2
        private val ACTIVE_STATUSES: EnumSet<ChartSearchRequestStatus> = EnumSet.of<ChartSearchRequestStatus>(
            ChartSearchRequestStatus.PENDING,
            ChartSearchRequestStatus.RUNNING
        )
    }
}
