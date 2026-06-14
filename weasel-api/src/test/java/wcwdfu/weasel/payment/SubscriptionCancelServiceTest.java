package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.response.CancelSubscriptionResponse;
import wcwdfu.weasel.payment.domain.BillingKey;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;
import wcwdfu.weasel.payment.service.SubscriptionCancelService;

@ExtendWith(MockitoExtension.class)
class SubscriptionCancelServiceTest {

    @Mock
    private PortOnePaymentClient portOnePaymentClient;

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private UserSubscriptionRepository subscriptionRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void cancelStopsNextPaymentAndKeepsCurrentPeriodEnd() {
        UserAccount user = user(1L);
        UserSubscription subscription = activeSubscription(user);
        Instant periodEnd = subscription.getCurrentPeriodEnd();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.findByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE))
            .thenReturn(Optional.of(subscription));
        executeTransactions();

        CancelSubscriptionResponse response = service().cancel("google-sub");

        assertThat(response.canceled()).isTrue();
        assertThat(response.planCode()).isEqualTo("plus");
        assertThat(response.currentPeriodEnd()).isEqualTo(periodEnd);
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.CANCELED);
        assertThat(subscription.getNextPaymentId()).isNull();
        verify(portOnePaymentClient).cancelScheduledPayment("subscription-payment-next");
    }

    private SubscriptionCancelService service() {
        return new SubscriptionCancelService(
            portOnePaymentClient,
            userAccountService,
            subscriptionRepository,
            transactionTemplate
        );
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
        BillingKey billingKey = new BillingKey(user, "billing-key-1", "PORTONE", "billing-channel-key");
        UserSubscription subscription = new UserSubscription(user, plan, billingKey);
        Instant start = Instant.parse("2026-06-12T00:00:00Z");
        subscription.activate(start, Instant.parse("2026-07-12T00:00:00Z"), 12);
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

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void executeTransactions() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        lenient().doAnswer(invocation -> {
            Consumer<TransactionStatus> callback = invocation.getArgument(0);
            callback.accept(new SimpleTransactionStatus());
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }
}
