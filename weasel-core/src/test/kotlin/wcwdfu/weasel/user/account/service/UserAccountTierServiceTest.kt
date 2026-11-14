package wcwdfu.weasel.user.account.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.*

@ExtendWith(MockitoExtension::class)
class UserAccountTierServiceTest {
    @Mock
    private lateinit var subscriptionRepository: UserSubscriptionRepository

    @Test
    fun resolvesFreeWithoutASubscription() {
        org.mockito.kotlin.whenever(subscriptionRepository.findCurrentByUserId(1L)).thenReturn(
            Optional.empty<UserSubscription>()
        )

        Assertions.assertThat<AccountTier?>(service().resolve(1L)).isEqualTo(AccountTier.FREE)
    }

    @ParameterizedTest
    @CsvSource(
        "ACTIVE, 1, PAID",
        "CANCELED, 1, PAID",
        "ACTIVE, 0, FREE",
        "CANCELED, 0, FREE",
        "ACTIVE, -1, FREE",
        "CANCELED, -1, FREE",
        "PAST_DUE, 1, FREE",
        "PENDING, 1, FREE",
        "EXPIRED, 1, FREE"
    )
    fun resolvesTierFromAccessStatusAndPeriodEnd(
        status: SubscriptionStatus?, secondsUntilEnd: Long, expected: AccountTier?
    ) {
        val subscription = UserSubscription(null, null, null)
        ReflectionTestUtils.setField(subscription, "status", status)
        ReflectionTestUtils.setField(subscription, "currentPeriodEnd", NOW.plusSeconds(secondsUntilEnd))
        org.mockito.kotlin.whenever(subscriptionRepository.findCurrentByUserId(1L)).thenReturn(
            Optional.of<UserSubscription>(subscription)
        )

        Assertions.assertThat<AccountTier?>(service().resolve(1L)).isEqualTo(expected)
    }

    @Test
    fun doesNotGrantPaidAccessWhenPeriodEndIsMissing() {
        val subscription = UserSubscription(null, null, null)
        ReflectionTestUtils.setField(subscription, "status", SubscriptionStatus.ACTIVE)
        org.mockito.kotlin.whenever(subscriptionRepository.findCurrentByUserId(1L)).thenReturn(
            Optional.of<UserSubscription>(subscription)
        )

        Assertions.assertThat<AccountTier?>(service().resolve(1L)).isEqualTo(AccountTier.FREE)
    }

    @Test
    fun batchUsesTheSameAccessPolicyAndDefaultsMissingSubscriptionsToFree() {
        val paidUser = UserAccount("sub", "paid@example.com", true, "paid", "Paid", null, NOW)
        ReflectionTestUtils.setField(paidUser, "id", 1L)
        val paid = UserSubscription(paidUser, null, null)
        ReflectionTestUtils.setField(paid, "status", SubscriptionStatus.CANCELED)
        ReflectionTestUtils.setField(paid, "currentPeriodEnd", NOW.plusSeconds(1))
        val expiredUser = UserAccount("sub2", "expired@example.com", true, "expired", "Expired", null, NOW)
        ReflectionTestUtils.setField(expiredUser, "id", 2L)
        val expired = UserSubscription(expiredUser, null, null)
        ReflectionTestUtils.setField(expired, "status", SubscriptionStatus.ACTIVE)
        ReflectionTestUtils.setField(expired, "currentPeriodEnd", NOW)
        org.mockito.kotlin.whenever(
            subscriptionRepository.findCurrentByUserIds(
                mutableListOf<Long>(
                    1L,
                    2L,
                    3L
                )
            )
        ).thenReturn(
            java.util.List.of<UserSubscription>(paid, expired)
        )

        Assertions.assertThat<Long?, AccountTier?>(service().resolveAll(mutableListOf<Long>(1L, 2L, 3L), NOW))
            .containsEntry(1L, AccountTier.PAID)
            .containsEntry(2L, AccountTier.FREE)
            .containsEntry(3L, AccountTier.FREE)
    }

    @Test
    fun emptyBatchDoesNotQuerySubscriptions() {
        Assertions.assertThat<Long?, AccountTier?>(service().resolveAll(mutableListOf<Long>(), NOW)).isEmpty()
        Mockito.verifyNoInteractions(subscriptionRepository)
    }

    private fun service(): UserAccountTierService {
        return UserAccountTierService(subscriptionRepository, Clock.fixed(NOW, ZoneOffset.UTC))
    }

    companion object { private val NOW: Instant = Instant.parse("2026-09-07T00:00:00Z") }
}
