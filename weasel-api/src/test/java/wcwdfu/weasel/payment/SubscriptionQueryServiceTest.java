package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.response.CurrentSubscriptionResponse;
import wcwdfu.weasel.payment.domain.BillingKey;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;
import wcwdfu.weasel.payment.service.SubscriptionQueryService;

@ExtendWith(MockitoExtension.class)
class SubscriptionQueryServiceTest {

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private UserSubscriptionRepository subscriptionRepository;

    @Test
    void currentReturnsActiveSubscriptionAccessAndPlanLimits() {
        UserAccount user = user(1L);
        UserSubscription subscription = activeSubscription(user);
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDesc(eq(1L), any()))
            .thenReturn(Optional.of(subscription));

        CurrentSubscriptionResponse response = service().current("google-sub");

        assertThat(response.subscribed()).isTrue();
        assertThat(response.accessActive()).isTrue();
        assertThat(response.status()).isEqualTo("ACTIVE");
        assertThat(response.planCode()).isEqualTo("plus");
        assertThat(response.amount()).isEqualTo(9900L);
        assertThat(response.billingAnchorDay()).isEqualTo(12);
        assertThat(response.periodTokenAmount()).isEqualTo(1650L);
        assertThat(response.periodTokenRemaining()).isEqualTo(1650L);
        assertThat(response.weeklyQuestionLimit()).isEqualTo(100);
        assertThat(response.nextPaymentId()).isEqualTo("subscription-payment-next");
    }

    @Test
    void currentReturnsNoneWhenSubscriptionIsAbsent() {
        UserAccount user = user(1L);
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDesc(eq(1L), any()))
            .thenReturn(Optional.empty());

        CurrentSubscriptionResponse response = service().current("google-sub");

        assertThat(response.subscribed()).isFalse();
        assertThat(response.accessActive()).isFalse();
        assertThat(response.status()).isEqualTo("NONE");
        assertThat(response.planCode()).isNull();
    }

    private SubscriptionQueryService service() {
        return new SubscriptionQueryService(userAccountService, subscriptionRepository);
    }

    private UserSubscription activeSubscription(UserAccount user) {
        PaymentProduct plan = new PaymentProduct(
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
        );
        ReflectionTestUtils.setField(plan, "id", 100L);
        BillingKey billingKey = new BillingKey(user, "billing-key-1", "PORTONE", "payment-channel-key");
        UserSubscription subscription = new UserSubscription(user, plan, billingKey);
        Instant start = Instant.now().minusSeconds(60L);
        subscription.activate(start, start.plusSeconds(30L * 24L * 60L * 60L), 12);
        subscription.scheduleNextPayment("subscription-payment-next", subscription.getCurrentPeriodEnd());
        return subscription;
    }

    private UserAccount user(Long id) {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}
