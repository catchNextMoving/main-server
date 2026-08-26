package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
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
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.request.PrepareSubscriptionRequest;
import wcwdfu.weasel.payment.api.request.StartSubscriptionRequest;
import wcwdfu.weasel.payment.api.response.PrepareSubscriptionResponse;
import wcwdfu.weasel.payment.api.response.StartSubscriptionResponse;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.BillingKey;
import wcwdfu.weasel.payment.domain.PaymentCustomer;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.BillingKeyRepository;
import wcwdfu.weasel.payment.infra.PaymentProductRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.PortOneScheduledPayment;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;
import wcwdfu.weasel.payment.service.SubscriptionPaymentService;

@ExtendWith(MockitoExtension.class)
class SubscriptionPaymentServiceTest {

    @Mock
    private PortOnePaymentClient portOnePaymentClient;

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private PaymentProductRepository paymentProductRepository;

    @Mock
    private PaymentTransactionRepository paymentTransactionRepository;

    @Mock
    private BillingKeyRepository billingKeyRepository;

    @Mock
    private UserSubscriptionRepository subscriptionRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void prepareReturnsBillingKeyIssueParameters() {
        UserAccount user = user(1L);
        PaymentProduct plan = plan("plus", 9900L);
        SubscriptionPaymentService service = service();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(paymentProductRepository.findByCode("plus")).thenReturn(Optional.of(plan));

        PrepareSubscriptionResponse response = service.prepare(
            "google-sub",
            new PrepareSubscriptionRequest("plus")
        );

        assertThat(response.storeId()).isEqualTo("store-id");
        assertThat(response.channelKey()).isEqualTo("billing-channel-key");
        assertThat(response.billingKeyMethod()).isEqualTo("CARD");
        assertThat(response.issueId()).startsWith("billing-key-");
        assertThat(response.issueName()).isEqualTo("plus subscription");
        assertThat(response.planCode()).isEqualTo("plus");
        assertThat(response.amount()).isEqualTo(9900L);
        assertThat(response.billingPeriodDays()).isEqualTo(30);
        assertThat(response.customer().fullName()).isEqualTo("User");
        assertThat(response.customer().phoneNumber()).isEqualTo("+821012345678");
        assertThat(response.customer().email()).isEqualTo("user@example.com");
    }

    @Test
    void prepareRejectsUserWithoutPaymentContactPhone() {
        UserAccount user = user(1L);
        user.updateContactPhone(null);
        SubscriptionPaymentService service = service();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);

        assertThatThrownBy(() -> service.prepare(
            "google-sub",
            new PrepareSubscriptionRequest("plus")
        ))
            .isInstanceOf(PaymentPhoneRequiredException.class)
            .hasMessageContaining("contact phone number");
        verify(paymentProductRepository, never()).findByCode(any());
    }

    @Test
    void startStoresBillingKeyPaysImmediatelyAndActivatesSubscription() {
        UserAccount user = user(1L);
        PaymentProduct plan = plan("plus", 9900L);
        BillingKey billingKey = billingKey(user, "billing-key-1", 10L);
        PaymentTransaction transaction = transaction(user, plan, "subscription-payment-1");
        UserSubscription subscription = subscription(user, plan, billingKey, 20L);
        Instant paidAt = Instant.parse("2026-06-09T00:00:00Z");
        SubscriptionPaymentService service = service();

        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.existsByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE)).thenReturn(false);
        when(paymentProductRepository.findByCode("plus")).thenReturn(Optional.of(plan));
        when(billingKeyRepository.findByBillingKey("billing-key-1")).thenReturn(Optional.empty());
        when(billingKeyRepository.save(any(BillingKey.class))).thenReturn(billingKey);
        when(paymentTransactionRepository.save(any(PaymentTransaction.class))).thenReturn(transaction);
        when(subscriptionRepository.save(any(UserSubscription.class))).thenReturn(subscription);
        when(portOnePaymentClient.payWithBillingKey(
            "subscription-payment-1",
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW"
        )).thenReturn(new PortOnePayment("subscription-payment-1", "PAID", 9900L, "KRW", paidAt, null, null));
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
        when(paymentTransactionRepository.findByPaymentId("subscription-payment-1")).thenReturn(Optional.of(transaction));
        when(subscriptionRepository.findById(20L)).thenReturn(Optional.of(subscription));
        executeTransactions();

        StartSubscriptionResponse response = service.start(
            "google-sub",
            new StartSubscriptionRequest("plus", "billing-key-1")
        );

        assertThat(response.paid()).isTrue();
        assertThat(response.subscriptionActivated()).isTrue();
        assertThat(response.planCode()).isEqualTo("plus");
        assertThat(response.billingAnchorDay()).isEqualTo(9);
        assertThat(response.periodTokenAmount()).isEqualTo(1650L);
        assertThat(response.periodTokenRemaining()).isEqualTo(1650L);
        assertThat(response.currentPeriodStart()).isEqualTo(paidAt);
        assertThat(response.currentPeriodEnd()).isEqualTo(Instant.parse("2026-07-09T00:00:00Z"));
        assertThat(response.nextPaymentId()).startsWith("subscription-payment-");
        assertThat(response.nextPaymentScheduledAt()).isEqualTo(response.currentPeriodEnd());
        assertThat(transaction.getStatus()).isEqualTo(PaymentTransactionStatus.PAID);
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        verify(portOnePaymentClient).payWithBillingKey(
            "subscription-payment-1",
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW"
        );
        verify(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId(),
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW",
            response.currentPeriodEnd()
        );
    }

    @Test
    void scheduledPaymentKeepsOriginalBillingDayAfterShortFebruary() {
        UserAccount user = user(1L);
        PaymentProduct plan = plan("plus", 9900L);
        BillingKey billingKey = billingKey(user, "billing-key-1", 10L);
        PaymentTransaction transaction = transaction(user, plan, "subscription-payment-feb");
        UserSubscription subscription = subscription(user, plan, billingKey, 20L);
        subscription.activate(
            Instant.parse("2026-01-30T03:00:00Z"),
            Instant.parse("2026-02-28T03:00:00Z"),
            30
        );
        subscription.scheduleNextPayment("subscription-payment-feb", subscription.getCurrentPeriodEnd());
        Instant paidAt = Instant.parse("2026-02-28T03:00:00Z");
        SubscriptionPaymentService service = service();

        when(paymentTransactionRepository.findByPaymentId("subscription-payment-feb")).thenReturn(Optional.of(transaction));
        when(subscriptionRepository.findByNextPaymentId("subscription-payment-feb")).thenReturn(Optional.of(subscription));
        when(subscriptionRepository.findById(20L)).thenReturn(Optional.of(subscription));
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

        StartSubscriptionResponse response = service.confirmScheduledPayment(
            "subscription-payment-feb",
            new PortOnePayment("subscription-payment-feb", "PAID", 9900L, "KRW", paidAt, null, null)
        );

        assertThat(response.paid()).isTrue();
        assertThat(response.billingAnchorDay()).isEqualTo(30);
        assertThat(response.periodTokenAmount()).isEqualTo(1650L);
        assertThat(response.periodTokenRemaining()).isEqualTo(1650L);
        assertThat(response.currentPeriodStart()).isEqualTo(paidAt);
        assertThat(response.currentPeriodEnd()).isEqualTo(Instant.parse("2026-03-30T03:00:00Z"));
        assertThat(response.nextPaymentScheduledAt()).isEqualTo(Instant.parse("2026-03-30T03:00:00Z"));
        verify(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId(),
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW",
            Instant.parse("2026-03-30T03:00:00Z")
        );
    }

    @Test
    void startRejectsWhenActiveSubscriptionExists() {
        UserAccount user = user(1L);
        SubscriptionPaymentService service = service();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(subscriptionRepository.existsByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE)).thenReturn(true);
        executeTransactions();

        assertThatThrownBy(() -> service.start(
            "google-sub",
            new StartSubscriptionRequest("plus", "billing-key-1")
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Active subscription");
    }

    private SubscriptionPaymentService service() {
        return new SubscriptionPaymentService(
            new PortOnePaymentProperties("api-secret", "store-id", "one-time-channel-key", "billing-channel-key"),
            portOnePaymentClient,
            userAccountService,
            paymentProductRepository,
            paymentTransactionRepository,
            billingKeyRepository,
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

    private PaymentProduct plan(String code, long amount) {
        PaymentProduct plan = new PaymentProduct(
            code,
            code,
            PaymentProductType.SUBSCRIPTION,
            amount,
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

    private BillingKey billingKey(UserAccount user, String billingKeyValue, Long id) {
        BillingKey billingKey = new BillingKey(user, billingKeyValue, "PORTONE", "billing-channel-key");
        ReflectionTestUtils.setField(billingKey, "id", id);
        return billingKey;
    }

    private PaymentTransaction transaction(UserAccount user, PaymentProduct plan, String paymentId) {
        return new PaymentTransaction(
            user,
            plan,
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            "PORTONE",
            "billing-channel-key",
            plan.getName() + " subscription"
        );
    }

    private UserSubscription subscription(UserAccount user, PaymentProduct plan, BillingKey billingKey, Long id) {
        UserSubscription subscription = new UserSubscription(user, plan, billingKey);
        ReflectionTestUtils.setField(subscription, "id", id);
        return subscription;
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
