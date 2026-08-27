package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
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
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.request.ChangeSubscriptionPlanRequest;
import wcwdfu.weasel.payment.api.response.ChangeSubscriptionPlanResponse;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.BillingKey;
import wcwdfu.weasel.payment.domain.PaymentCustomer;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.PaymentProductRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.PortOneScheduledPayment;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;
import wcwdfu.weasel.payment.service.SubscriptionPlanChangeService;

@ExtendWith(MockitoExtension.class)
class SubscriptionPlanChangeServiceTest {

    @Mock
    private PortOnePaymentClient portOnePaymentClient;

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private PaymentProductRepository paymentProductRepository;

    @Mock
    private PaymentTransactionRepository paymentTransactionRepository;

    @Mock
    private UserSubscriptionRepository subscriptionRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void upgradePaysPriceDifferenceGrantsTokenDifferenceAndReschedulesNextPayment() {
        UserAccount user = user(1L);
        PaymentProduct plus = plan("plus", 9900L, 1650L, 100, 100L);
        PaymentProduct plusX2 = plan("plus_x2", 21900L, 3300L, 200, 200L);
        UserSubscription subscription = activeSubscription(user, plus, 20L);
        Map<String, PaymentTransaction> transactions = transactionStore(user, plus);
        SubscriptionPlanChangeService service = service();

        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.findByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE))
            .thenReturn(Optional.of(subscription));
        when(subscriptionRepository.findById(20L)).thenReturn(Optional.of(subscription));
        when(paymentProductRepository.findByCode("plus_x2")).thenReturn(Optional.of(plusX2));
        stubTransactionStore(transactions);
        when(portOnePaymentClient.payWithBillingKey(
            any(),
            any(),
            any(),
            any(),
            anyLong(),
            any()
        )).thenAnswer(invocation -> new PortOnePayment(
            invocation.getArgument(0),
            "PAID",
            invocation.getArgument(4),
            invocation.getArgument(5),
            Instant.parse("2026-06-12T00:00:00Z"),
            null,
            null
        ));
        when(portOnePaymentClient.scheduleBillingKeyPayment(
            any(),
            any(),
            any(),
            any(),
            anyLong(),
            any(),
            any()
        )).thenAnswer(invocation -> new PortOneScheduledPayment(
            invocation.getArgument(0),
            invocation.getArgument(6)
        ));
        executeTransactions();

        ChangeSubscriptionPlanResponse response = service.changePlan(
            "google-sub",
            new ChangeSubscriptionPlanRequest("plus_x2")
        );

        assertThat(response.changeType()).isEqualTo("UPGRADE");
        assertThat(response.changedImmediately()).isTrue();
        assertThat(response.scheduledForNextPeriod()).isFalse();
        assertThat(response.currentPlanCode()).isEqualTo("plus_x2");
        assertThat(response.scheduledPlanCode()).isNull();
        assertThat(response.chargedAmount()).isEqualTo(12000L);
        assertThat(response.additionalTokenAmount()).isEqualTo(1650L);
        assertThat(response.periodTokenAmount()).isEqualTo(3300L);
        assertThat(response.periodTokenRemaining()).isEqualTo(3300L);
        assertThat(response.nextPaymentId()).startsWith("subscription-payment-");
        assertThat(subscription.getPlan()).isSameAs(plusX2);
        assertThat(transactions.get("subscription-payment-old").getStatus()).isEqualTo(PaymentTransactionStatus.CANCELED);
        verify(portOnePaymentClient).cancelScheduledPayment("subscription-payment-old");
        verify(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId(),
            "billing-key-1",
            "plus x2 subscription",
            PaymentCustomer.from(user),
            21900L,
            "KRW",
            subscription.getCurrentPeriodEnd()
        );
    }

    @Test
    void downgradeKeepsCurrentPlanAndTokensThenSchedulesLowerPlanForNextPayment() {
        UserAccount user = user(1L);
        PaymentProduct plus = plan("plus", 9900L, 1650L, 100, 100L);
        PaymentProduct plusX2 = plan("plus_x2", 21900L, 3300L, 200, 200L);
        UserSubscription subscription = activeSubscription(user, plusX2, 20L);
        Map<String, PaymentTransaction> transactions = transactionStore(user, plusX2);
        SubscriptionPlanChangeService service = service();

        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.findByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE))
            .thenReturn(Optional.of(subscription));
        when(subscriptionRepository.findById(20L)).thenReturn(Optional.of(subscription));
        when(paymentProductRepository.findByCode("plus")).thenReturn(Optional.of(plus));
        stubTransactionStore(transactions);
        when(portOnePaymentClient.scheduleBillingKeyPayment(
            any(),
            any(),
            any(),
            any(),
            anyLong(),
            any(),
            any()
        )).thenAnswer(invocation -> new PortOneScheduledPayment(
            invocation.getArgument(0),
            invocation.getArgument(6)
        ));
        executeTransactions();

        ChangeSubscriptionPlanResponse response = service.changePlan(
            "google-sub",
            new ChangeSubscriptionPlanRequest("plus")
        );

        assertThat(response.changeType()).isEqualTo("DOWNGRADE");
        assertThat(response.changedImmediately()).isFalse();
        assertThat(response.scheduledForNextPeriod()).isTrue();
        assertThat(response.currentPlanCode()).isEqualTo("plus_x2");
        assertThat(response.scheduledPlanCode()).isEqualTo("plus");
        assertThat(response.chargedAmount()).isZero();
        assertThat(response.additionalTokenAmount()).isZero();
        assertThat(response.periodTokenAmount()).isEqualTo(3300L);
        assertThat(response.periodTokenRemaining()).isEqualTo(3300L);
        assertThat(subscription.getPlan()).isSameAs(plusX2);
        assertThat(subscription.getScheduledPlan()).isSameAs(plus);
        assertThat(transactions.get("subscription-payment-old").getStatus()).isEqualTo(PaymentTransactionStatus.CANCELED);
        verify(portOnePaymentClient, never()).payWithBillingKey(any(), any(), any(), any(), anyLong(), any());
        verify(portOnePaymentClient).cancelScheduledPayment("subscription-payment-old");
        verify(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId(),
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW",
            subscription.getCurrentPeriodEnd()
        );
    }

    private SubscriptionPlanChangeService service() {
        return new SubscriptionPlanChangeService(
            new PortOnePaymentProperties("api-secret", "store-id", "one-time-channel-key", "billing-channel-key"),
            portOnePaymentClient,
            userAccountService,
            paymentProductRepository,
            paymentTransactionRepository,
            subscriptionRepository,
            transactionTemplate
        );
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
        user.updateContactPhone(InternationalPhoneNumber.parse("+821012345678"));
        return user;
    }

    private PaymentProduct plan(String code, long amount, long tokenAmount, int weeklyLimit, Long id) {
        PaymentProduct plan = new PaymentProduct(
            code,
            code.replace('_', ' '),
            PaymentProductType.SUBSCRIPTION,
            amount,
            "KRW",
            null,
            tokenAmount,
            30,
            weeklyLimit,
            true
        );
        ReflectionTestUtils.setField(plan, "id", id);
        return plan;
    }

    private UserSubscription activeSubscription(UserAccount user, PaymentProduct plan, Long id) {
        BillingKey billingKey = new BillingKey(user, "billing-key-1", "PORTONE", "billing-channel-key");
        ReflectionTestUtils.setField(billingKey, "id", 10L);
        UserSubscription subscription = new UserSubscription(user, plan, billingKey);
        ReflectionTestUtils.setField(subscription, "id", id);
        Instant start = Instant.parse("2026-06-12T00:00:00Z");
        subscription.activate(start, Instant.parse("2026-07-12T00:00:00Z"), 12);
        subscription.scheduleNextPayment("subscription-payment-old", subscription.getCurrentPeriodEnd());
        return subscription;
    }

    private Map<String, PaymentTransaction> transactionStore(UserAccount user, PaymentProduct plan) {
        Map<String, PaymentTransaction> transactions = new HashMap<>();
        PaymentTransaction oldTransaction = new PaymentTransaction(
            user,
            plan,
            "subscription-payment-old",
            PaymentTransactionType.SUBSCRIPTION,
            "PORTONE",
            "billing-channel-key",
            plan.getName() + " subscription"
        );
        transactions.put(oldTransaction.getPaymentId(), oldTransaction);
        return transactions;
    }

    private void stubTransactionStore(Map<String, PaymentTransaction> transactions) {
        when(paymentTransactionRepository.save(any(PaymentTransaction.class))).thenAnswer(invocation -> {
            PaymentTransaction transaction = invocation.getArgument(0);
            transactions.put(transaction.getPaymentId(), transaction);
            return transaction;
        });
        lenient().when(paymentTransactionRepository.findByPaymentId(any())).thenAnswer(invocation -> Optional.ofNullable(
            transactions.get(invocation.getArgument(0))
        ));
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
