package wcwdfu.weasel.admin.user.service

import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.ActivityCounts
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.StatisticsRecord
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.UserRecord

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.iterable.ThrowingExtractor
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.*
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus
import wcwdfu.weasel.user.account.service.UserAccountTierService
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.function.Consumer

class AdminUserDirectoryServiceTest {
    private val repository: AdminUserDirectoryRepository =
        Mockito.mock<AdminUserDirectoryRepository>(AdminUserDirectoryRepository::class.java)
    private val accountTierService: UserAccountTierService = Mockito.mock<UserAccountTierService>(
        UserAccountTierService::class.java
    )
    private val journalPolicyService: TradingJournalPolicyService =
        Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
    private val service = AdminUserDirectoryService(
        repository, accountTierService, journalPolicyService, Clock.fixed(NOW, ZoneOffset.UTC)
    )

    @Test
    fun batchesOnlyPageUsersAndResolvesIndependentTiersAndZeroActivity() {
        val user = user(7L)
        val inactive = user(8L)
        org.mockito.kotlin.whenever(repository.count("user", null, null)).thenReturn(2L)
        org.mockito.kotlin.whenever(repository.findPage("user", 20, 0L, null, null))
            .thenReturn(java.util.List.of<UserRecord>(user, inactive))
        org.mockito.kotlin.whenever(
            accountTierService.resolveAll(
                mutableListOf<Long>(7L, 8L),
                NOW
            )
        ).thenReturn(
            java.util.Map.of<Long, AccountTier>(7L, AccountTier.PAID, 8L, AccountTier.FREE)
        )
        org.mockito.kotlin.whenever(
            journalPolicyService.resolveAll(
                java.util.Map.of<Long, UserRole>(
                    7L,
                    UserRole.USER,
                    8L,
                    UserRole.USER
                ), NOW
            )
        ).thenReturn(
            java.util.Map.of<Long, JournalPolicy>(7L, freePolicy(), 8L, freePolicy())
        )
        org.mockito.kotlin.whenever(repository.findActivityCounts(mutableListOf<Long>(7L, 8L)))
            .thenReturn(
                java.util.Map.of<Long, ActivityCounts>(7L, ActivityCounts(9, 2, 3))
            )

        val result = service.users("  user  ", 1, 20, null, null)

        Assertions.assertThat<UserSummary?>(result.items)
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { item: UserSummary -> item.userId })
            .containsExactly(7L, 8L)
        val first: UserSummary = result.items!!.first()
        Assertions.assertThat<AccountTier?>(first.searchAccountTier).isEqualTo(AccountTier.PAID)
        Assertions.assertThat<JournalTier?>(first.effectiveJournalTier).isEqualTo(JournalTier.FREE)
        Assertions.assertThat(first.createdAt).isEqualTo(NOW.minusSeconds(3600))
        Assertions.assertThat(first.lastLoginAt).isEqualTo(NOW)
        Assertions.assertThat<UserStatus?>(first.status).isEqualTo(UserStatus.ACTIVE)
        Assertions.assertThat(first.searchRequestCount).isEqualTo(9)
        Assertions.assertThat(first.communityPostCount).isEqualTo(2)
        Assertions.assertThat(first.communityCommentCount).isEqualTo(3)
        val second: UserSummary = result.items.last()
        Assertions.assertThat(second.searchRequestCount).isZero()
        Assertions.assertThat(second.communityPostCount).isZero()
        Assertions.assertThat(second.communityCommentCount).isZero()
        Mockito.verify<UserAccountTierService>(accountTierService).resolveAll(mutableListOf<Long>(7L, 8L), NOW)
        Mockito.verify<TradingJournalPolicyService>(journalPolicyService)
            .resolveAll(java.util.Map.of<Long, UserRole>(7L, UserRole.USER, 8L, UserRole.USER), NOW)
        Mockito.verify<AdminUserDirectoryRepository>(repository).findActivityCounts(mutableListOf<Long>(7L, 8L))
    }

    @Test
    fun blankQueryListsAllAndPageBeyondTheEndIsEmpty() {
        org.mockito.kotlin.whenever(repository.count(null, null, null)).thenReturn(3L)

        val result = service.users("  ", 3, 2, null, null)

        Assertions.assertThat<UserSummary?>(result.items).isEmpty()
        Assertions.assertThat(result.totalItems).isEqualTo(3)
        Assertions.assertThat(result.totalPages).isEqualTo(2)
        Assertions.assertThat(result.hasPrevious).isTrue()
        Assertions.assertThat(result.hasNext).isFalse()
        Mockito.verifyNoInteractions(accountTierService, journalPolicyService)
    }

    @Test
    fun statisticsUsesOneClockInstantAndPreservesLongCounts() {
        org.mockito.kotlin.whenever(repository.statistics(NOW))
            .thenReturn(StatisticsRecord(3000000000L, 10, 20, 4))

        val result = service.statistics()

        Assertions.assertThat(result.asOf).isEqualTo(NOW)
        Assertions.assertThat(result.totalUserCount).isEqualTo(3000000000L)
        Assertions.assertThat(result.loginUserCountLast7Days).isEqualTo(10)
        Assertions.assertThat(result.loginUserCountLast30Days).isEqualTo(20)
        Assertions.assertThat(result.newUserCountLast7Days).isEqualTo(4)
        Mockito.verifyNoInteractions(accountTierService, journalPolicyService)
    }

    @Test
    fun loginPeriodAppliesToFilteredTotalAndPageBeforeActivityQueries() {
        val from: Instant? = NOW.minusSeconds((7 * 24 * 3600).toLong())
        org.mockito.kotlin.whenever(repository.count("user", from, NOW)).thenReturn(23L)
        org.mockito.kotlin.whenever(repository.findPage("user", 20, 20L, from, NOW))
            .thenReturn(java.util.List.of<UserRecord>(user(7L)))
        org.mockito.kotlin.whenever(accountTierService.resolveAll(mutableListOf<Long>(7L), NOW))
            .thenReturn(
                java.util.Map.of<Long, AccountTier>(7L, AccountTier.FREE)
            )
        org.mockito.kotlin.whenever(
            journalPolicyService.resolveAll(
                java.util.Map.of<Long, UserRole>(
                    7L,
                    UserRole.USER
                ), NOW
            )
        ).thenReturn(
            java.util.Map.of<Long, JournalPolicy>(7L, freePolicy())
        )

        val result = service.users(" user ", 2, 20, from, NOW)

        Assertions.assertThat(result.totalItems).isEqualTo(23)
        Assertions.assertThat(result.totalPages).isEqualTo(2)
        Assertions.assertThat(result.hasPrevious).isTrue()
        Assertions.assertThat(result.hasNext).isFalse()
        Assertions.assertThat<UserSummary?>(result.items)
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { item: UserSummary -> item.userId })
            .containsExactly(7L)
        Mockito.verify<AdminUserDirectoryRepository>(repository).findPage("user", 20, 20L, from, NOW)
        Mockito.verify<AdminUserDirectoryRepository>(repository).findActivityCounts(mutableListOf<Long>(7L))
    }

    @Test
    fun loginFromWithoutToUsesServerNowAsUpperBound() {
        val from: Instant? = NOW.minusSeconds((7 * 24 * 3600).toLong())

        Assertions.assertThat<UserSummary?>(service.users(null, 1, 20, from, null).items).isEmpty()

        Mockito.verify<AdminUserDirectoryRepository>(repository).count(null, from, NOW)
        Mockito.verifyNoInteractions(accountTierService, journalPolicyService)
    }

    @Test
    fun loginToWithoutFromDoesNotAddALowerBound() {
        Assertions.assertThat<UserSummary?>(service.users(null, 1, 20, null, NOW.minusSeconds(1)).items).isEmpty()

        Mockito.verify<AdminUserDirectoryRepository>(repository).count(null, null, NOW.minusSeconds(1))
        Mockito.verifyNoInteractions(accountTierService, journalPolicyService)
    }

    @Test
    fun reversedLoginPeriodIsRejectedBeforeRepositoryAccess() {
        assertInvalid(
            ThrowingCallable { service.users(null, 1, 20, NOW, NOW.minusSeconds(1)) },
            "lastLoginFrom must not be after lastLoginTo."
        )
        assertInvalid(
            ThrowingCallable { service.users(null, 1, 20, NOW.plusSeconds(1), null) },
            "lastLoginFrom must not be after lastLoginTo."
        )
        Mockito.verifyNoInteractions(repository, accountTierService, journalPolicyService)
    }

    @Test
    fun validatesPageAndSizeBeforeRepositoryAccess() {
        assertInvalid(ThrowingCallable { service.users(null, 0, 20, null, null) }, "page must be at least 1.")
        assertInvalid(ThrowingCallable { service.users(null, 1, 0, null, null) }, "size must be between 1 and 100.")
        assertInvalid(ThrowingCallable { service.users(null, 1, 101, null, null) }, "size must be between 1 and 100.")
    }

    private fun assertInvalid(callable: ThrowingCallable?, message: String?) {
        Assertions.assertThatThrownBy(callable)
            .isInstanceOfSatisfying<AdminUserDirectoryApiException?>(
                AdminUserDirectoryApiException::class.java,
                Consumer { exception: AdminUserDirectoryApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("ADMIN_USER_INVALID_REQUEST")
                    Assertions.assertThat(exception.message).isEqualTo(message)
                })
    }

    private fun user(id: Long): UserRecord {
        return UserRecord(
            id, "user" + id + "@example.com", "nick" + id, "Name", UserRole.USER,
            UserStatus.ACTIVE, NOW.minusSeconds(3600), NOW
        )
    }

    private fun freePolicy(): JournalPolicy { return JournalPolicy(JournalTier.FREE, 3, 50000, 100000) }

    companion object { private val NOW: Instant = Instant.parse("2026-09-28T03:00:00Z") }
}
