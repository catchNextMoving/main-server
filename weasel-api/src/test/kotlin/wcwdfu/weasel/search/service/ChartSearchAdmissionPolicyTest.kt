package wcwdfu.weasel.search.service

import java.util.Collections
import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.ChartSearchRateLimitProperties
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.*
import java.util.function.Consumer

class ChartSearchAdmissionPolicyTest {
    private val userAccountRepository: UserAccountRepository = Mockito.mock<UserAccountRepository>(
        UserAccountRepository::class.java
    )
    private val searchRequestRepository: ChartSearchRequestRepository = Mockito.mock<ChartSearchRequestRepository>(
        ChartSearchRequestRepository::class.java
    )
    private val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
    private val policy: ChartSearchAdmissionPolicy = policy(20, 3600)

    @BeforeEach
    fun setUp() {
        org.mockito.kotlin.whenever(userAccountRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<UserAccount>(user))
        org.mockito.kotlin.whenever(user.role).thenReturn(UserRole.USER)
    }

    @Test
    fun rejectsAnotherActiveSearchInTheSameThread() {
        org.mockito.kotlin.whenever(
            searchRequestRepository.existsByThreadIdAndStatusIn(
                org.mockito.kotlin.eq(10L),
                ArgumentMatchers.anyCollection<ChartSearchRequestStatus?>()
            )
        ).thenReturn(true)

        Assertions.assertThatThrownBy(ThrowingCallable { policy.assertCanStart(1L, 10L) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("CHAT_THREAD_SEARCH_ALREADY_RUNNING")
                    Assertions.assertThat(exception.status.value()).isEqualTo(409)
                })

        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository, Mockito.never())
            .countByUserAccountIdAndStatusIn(
                org.mockito.kotlin.eq(1L),
                ArgumentMatchers.anyCollection<ChartSearchRequestStatus?>()
            )
        verifyQuotaNotChecked()
    }

    @Test
    fun rejectsTheThirdActiveThreadForTheSameUserIncludingAdmins() {
        org.mockito.kotlin.whenever(user.role).thenReturn(UserRole.ADMIN)
        org.mockito.kotlin.whenever(
            searchRequestRepository.countByUserAccountIdAndStatusIn(
                org.mockito.kotlin.eq(1L),
                ArgumentMatchers.anyCollection<ChartSearchRequestStatus?>()
            )
        ).thenReturn(2L)

        Assertions.assertThatThrownBy(ThrowingCallable { policy.assertCanStart(1L, 30L) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED")
                    Assertions.assertThat<String?, Any?>(exception.details)
                        .containsEntry("maxConcurrentSearches", 2)
                })
        verifyQuotaNotChecked()
    }

    @Test
    fun allowsTheTwentiethSearchAndASecondActiveSearch() {
        org.mockito.kotlin.whenever(
            searchRequestRepository.countByUserAccountIdAndStatusIn(
                org.mockito.kotlin.eq(1L),
                ArgumentMatchers.anyCollection<ChartSearchRequestStatus?>()
            )
        ).thenReturn(1L)
        recentStarts(Collections.nCopies<Instant?>(19, NOW.minusSeconds(60)))

        policy.assertCanStart(1L, 20L)

        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository).findRecentCreatedAtByUserId(
            1L, NOW.minusSeconds(3600), PageRequest.of(0, 20)
        )
    }

    @Test
    fun rejectsTheTwentyFirstSearchWithRoundedUpWaitTime() {
        recentStarts(Collections.nCopies<Instant?>(20, NOW.minusSeconds(3590).plusNanos(1)))

        Assertions.assertThatThrownBy(ThrowingCallable { policy.assertCanStart(1L, 20L) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat(exception.status.value()).isEqualTo(429)
                    Assertions.assertThat(exception.code).isEqualTo("ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED")
                    Assertions.assertThat<String?, Any?>(exception.details)
                        .containsEntry("maxRequests", 20)
                        .containsEntry("windowSeconds", 3600L)
                        .containsEntry("retryAfterSeconds", 11L)
                })
    }

    @Test
    fun usesTheLimitThNewestRequestWhenTheConfiguredLimitWasLowered() {
        val loweredLimit = policy(2, 60)
        org.mockito.kotlin.whenever(
            searchRequestRepository.findRecentCreatedAtByUserId(
                1L,
                NOW.minusSeconds(60),
                PageRequest.of(0, 2)
            )
        )
            .thenReturn(java.util.List.of<Instant>(NOW.minusSeconds(5), NOW.minusSeconds(10)))

        Assertions.assertThatThrownBy(ThrowingCallable { loweredLimit.assertCanStart(1L, 20L) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat<String?, Any?>(exception.details)
                        .containsEntry("maxRequests", 2)
                        .containsEntry("windowSeconds", 60L)
                        .containsEntry("retryAfterSeconds", 50L)
                })
    }

    @Test
    fun adminsDoNotQueryTheHourlyQuota() {
        org.mockito.kotlin.whenever(user.role).thenReturn(UserRole.ADMIN)

        policy.assertCanStart(1L, 20L)

        verifyQuotaNotChecked()
    }

    private fun recentStarts(starts: MutableList<Instant>?) {
        org.mockito.kotlin.whenever(
            searchRequestRepository.findRecentCreatedAtByUserId(
                1L, NOW.minusSeconds(3600), PageRequest.of(0, 20)
            )
        ).thenReturn(starts)
    }

    private fun verifyQuotaNotChecked() {
        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository, Mockito.never())
            .findRecentCreatedAtByUserId(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Pageable>()
            )
    }

    private fun policy(limit: Int, windowSeconds: Long): ChartSearchAdmissionPolicy {
        return ChartSearchAdmissionPolicy(
            userAccountRepository, searchRequestRepository,
            ChartSearchRateLimitProperties(limit, windowSeconds), Clock.fixed(NOW, ZoneOffset.UTC)
        )
    }

    companion object { private val NOW: Instant = Instant.parse("2026-09-05T04:30:00Z") }
}
