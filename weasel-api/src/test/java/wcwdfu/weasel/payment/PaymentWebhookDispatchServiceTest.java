package wcwdfu.weasel.payment;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.service.OneTimePaymentRefundService;
import wcwdfu.weasel.payment.service.OneTimePaymentService;
import wcwdfu.weasel.payment.service.PaymentWebhookDispatchService;
import wcwdfu.weasel.payment.service.SubscriptionPaymentService;
import wcwdfu.weasel.user.account.domain.UserAccount;

class PaymentWebhookDispatchServiceTest {

    private final PaymentTransactionRepository paymentTransactionRepository =
        org.mockito.Mockito.mock(PaymentTransactionRepository.class);
    private final OneTimePaymentService oneTimePaymentService = org.mockito.Mockito.mock(OneTimePaymentService.class);
    private final OneTimePaymentRefundService oneTimePaymentRefundService =
        org.mockito.Mockito.mock(OneTimePaymentRefundService.class);
    private final SubscriptionPaymentService subscriptionPaymentService =
        org.mockito.Mockito.mock(SubscriptionPaymentService.class);

    @Test
    void subscriptionWebhookForAlreadyPaidTransactionIsIgnored() {
        PaymentWebhookDispatchService service = new PaymentWebhookDispatchService(
            paymentTransactionRepository,
            oneTimePaymentService,
            oneTimePaymentRefundService,
            subscriptionPaymentService
        );
        PaymentTransaction transaction = subscriptionTransaction("subscription-payment-1");
        transaction.markPaid(Instant.parse("2026-06-12T00:00:00Z"));
        PortOnePayment payment = new PortOnePayment(
            "subscription-payment-1",
            "PAID",
            9900L,
            "KRW",
            Instant.parse("2026-06-12T00:00:00Z"),
            null,
            null
        );
        when(paymentTransactionRepository.findByPaymentId("subscription-payment-1"))
            .thenReturn(Optional.of(transaction));

        service.confirmPreparedPayment("subscription-payment-1", payment);

        verify(subscriptionPaymentService, never()).confirmScheduledPayment("subscription-payment-1", payment);
    }

    private PaymentTransaction subscriptionTransaction(String paymentId) {
        return new PaymentTransaction(
            user(),
            plan(),
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            "PORTONE",
            "billing-channel-key",
            "plus subscription"
        );
    }

    private UserAccount user() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", 1L);
        return user;
    }

    private PaymentProduct plan() {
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
        return plan;
    }
}
