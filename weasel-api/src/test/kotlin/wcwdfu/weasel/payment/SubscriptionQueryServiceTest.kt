package wcwdfu.weasel.payment

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.payment.domain.BillingKey
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository
import wcwdfu.weasel.payment.service.SubscriptionQueryService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Clock
import java.time.Instant
import java.util.*

@ExtendWith(MockitoExtension::class)
class SubscriptionQueryServiceTest {
    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var subscriptionRepository: UserSubscriptionRepository

    @Test
    fun currentReturnsActiveSubscriptionAccessAndPlanLimits() {
        val user = user(1L)
        val subscription = activeSubscription(user)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(subscriptionRepository.findCurrentByUserId(1L))
            .thenReturn(Optional.of<UserSubscription>(subscription))

        val response = service().current("google-sub")

        Assertions.assertThat(response.subscribed).isTrue()
        Assertions.assertThat(response.accessActive).isTrue()
        Assertions.assertThat(response.status).isEqualTo("ACTIVE")
        Assertions.assertThat(response.planCode).isEqualTo("plus")
        Assertions.assertThat(response.amount).isEqualTo(9900L)
        Assertions.assertThat(response.billingAnchorDay).isEqualTo(12)
        Assertions.assertThat(response.periodTokenAmount).isEqualTo(1650L)
        Assertions.assertThat(response.periodTokenRemaining).isEqualTo(1650L)
        Assertions.assertThat(response.weeklyQuestionLimit).isEqualTo(100)
        Assertions.assertThat(response.nextPaymentId).isEqualTo("subscription-payment-next")
    }

    @Test
    fun currentReturnsNoneWhenSubscriptionIsAbsent() {
        val user = user(1L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(subscriptionRepository.findCurrentByUserId(1L))
            .thenReturn(Optional.empty<UserSubscription>())

        val response = service().current("google-sub")

        Assertions.assertThat(response.subscribed).isFalse()
        Assertions.assertThat(response.accessActive).isFalse()
        Assertions.assertThat(response.status).isEqualTo("NONE")
        Assertions.assertThat(response.planCode).isNull()
    }

    private fun service(): SubscriptionQueryService {
        return SubscriptionQueryService(userAccountService, subscriptionRepository, Clock.systemUTC())
    }

    private fun activeSubscription(user: UserAccount?): UserSubscription {
        val plan = PaymentProduct(
            "plus",
            "plus",
            PaymentProductType.SUBSCRIPTION,
            9900L,
            "KRW",
            null,
            1650L,
            30,
            100,
            true
        )
        ReflectionTestUtils.setField(plan, "id", 100L)
        val billingKey = BillingKey(user!!, "billing-key-1", "PORTONE", "billing-channel-key")
        val subscription = UserSubscription(user, plan, billingKey)
        val start = Instant.now().minusSeconds(60L)
        subscription.activate(start, start.plusSeconds(30L * 24L * 60L * 60L), 12)
        subscription.scheduleNextPayment("subscription-payment-next", subscription.currentPeriodEnd)
        return subscription
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }
}
