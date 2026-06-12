package wcwdfu.weasel.payment.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.request.PrepareSubscriptionRequest;
import wcwdfu.weasel.payment.api.request.StartSubscriptionRequest;
import wcwdfu.weasel.payment.api.response.PrepareSubscriptionResponse;
import wcwdfu.weasel.payment.api.response.StartSubscriptionResponse;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.BillingKey;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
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

@Service
public class SubscriptionPaymentService {

    private static final String PROVIDER_PORTONE = "PORTONE";
    private static final String BILLING_KEY_METHOD_CARD = "CARD";
    private static final ZoneId BILLING_ZONE = ZoneId.of("Asia/Seoul");

    private final PortOnePaymentProperties portOnePaymentProperties;
    private final PortOnePaymentClient portOnePaymentClient;
    private final UserAccountService userAccountService;
    private final PaymentProductRepository paymentProductRepository;
    private final PaymentTransactionRepository paymentTransactionRepository;
    private final BillingKeyRepository billingKeyRepository;
    private final UserSubscriptionRepository subscriptionRepository;
    private final TransactionTemplate transactionTemplate;

    public SubscriptionPaymentService(
        PortOnePaymentProperties portOnePaymentProperties,
        PortOnePaymentClient portOnePaymentClient,
        UserAccountService userAccountService,
        PaymentProductRepository paymentProductRepository,
        PaymentTransactionRepository paymentTransactionRepository,
        BillingKeyRepository billingKeyRepository,
        UserSubscriptionRepository subscriptionRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.portOnePaymentProperties = portOnePaymentProperties;
        this.portOnePaymentClient = portOnePaymentClient;
        this.userAccountService = userAccountService;
        this.paymentProductRepository = paymentProductRepository;
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.billingKeyRepository = billingKeyRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public PrepareSubscriptionResponse prepare(String googleSub, PrepareSubscriptionRequest request) {
        portOnePaymentProperties.validateReady();
        userAccountService.getByGoogleSubOrThrow(googleSub);
        PaymentProduct plan = subscriptionPlan(request.planCode());
        return new PrepareSubscriptionResponse(
            portOnePaymentProperties.storeId(),
            portOnePaymentProperties.paymentChannelKey(),
            BILLING_KEY_METHOD_CARD,
            plan.getCode(),
            plan.getName(),
            plan.getPriceAmount(),
            plan.getCurrency(),
            plan.getBillingPeriodDays()
        );
    }

    public StartSubscriptionResponse start(String googleSub, StartSubscriptionRequest request) {
        if (request.billingKey() == null || request.billingKey().isBlank()) {
            throw new IllegalArgumentException("billingKey is required.");
        }
        PreparedSubscription prepared = transactionTemplate.execute(status -> prepareFirstPayment(googleSub, request));
        PortOnePayment payment = portOnePaymentClient.payWithBillingKey(
            prepared.paymentId(),
            prepared.billingKey().getBillingKey(),
            prepared.transaction().getOrderName(),
            prepared.user().getGoogleSub(),
            prepared.transaction().getAmount(),
            prepared.transaction().getCurrency()
        );
        ActivatedSubscription activated = transactionTemplate.execute(status -> completeFirstPayment(
            prepared.paymentId(),
            prepared.subscriptionId(),
            payment
        ));
        if (!activated.paid()) {
            return activated.toResponse(null, null);
        }

        String nextPaymentId = "subscription-payment-" + UUID.randomUUID();
        transactionTemplate.executeWithoutResult(status -> prepareScheduledPayment(
            prepared.user(),
            prepared.transaction().getProduct(),
            nextPaymentId
        ));
        PortOneScheduledPayment scheduledPayment = portOnePaymentClient.scheduleBillingKeyPayment(
            nextPaymentId,
            prepared.billingKey().getBillingKey(),
            prepared.transaction().getOrderName(),
            prepared.user().getGoogleSub(),
            prepared.transaction().getAmount(),
            prepared.transaction().getCurrency(),
            activated.currentPeriodEnd()
        );
        transactionTemplate.executeWithoutResult(status -> markNextPaymentScheduled(
            prepared.subscriptionId(),
            scheduledPayment.paymentId(),
            scheduledPayment.timeToPay()
        ));
        return activated.toResponse(scheduledPayment.paymentId(), scheduledPayment.timeToPay());
    }

    public StartSubscriptionResponse confirmScheduledPayment(String paymentId, PortOnePayment payment) {
        ActivatedSubscription activated = transactionTemplate.execute(status -> completeScheduledPayment(paymentId, payment));
        if (!activated.paid()) {
            return activated.toResponse(null, null);
        }

        PreparedSchedule schedule = transactionTemplate.execute(status -> prepareNextSchedule(paymentId));
        PortOneScheduledPayment scheduledPayment = portOnePaymentClient.scheduleBillingKeyPayment(
            schedule.nextPaymentId(),
            schedule.billingKey().getBillingKey(),
            schedule.orderName(),
            schedule.user().getGoogleSub(),
            schedule.amount(),
            schedule.currency(),
            schedule.timeToPay()
        );
        transactionTemplate.executeWithoutResult(status -> markNextPaymentScheduled(
            schedule.subscriptionId(),
            scheduledPayment.paymentId(),
            scheduledPayment.timeToPay()
        ));
        return activated.toResponse(scheduledPayment.paymentId(), scheduledPayment.timeToPay());
    }

    private PreparedSubscription prepareFirstPayment(String googleSub, StartSubscriptionRequest request) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        if (subscriptionRepository.existsByUserAccountIdAndStatus(user.getId(), SubscriptionStatus.ACTIVE)) {
            throw new IllegalStateException("Active subscription already exists.");
        }
        PaymentProduct plan = subscriptionPlan(request.planCode());
        BillingKey billingKey = billingKeyRepository.findByBillingKey(request.billingKey())
            .filter(BillingKey::isActive)
            .map(existing -> {
                if (!existing.belongsTo(user)) {
                    throw new IllegalArgumentException("Billing key does not belong to current user.");
                }
                return existing;
            })
            .orElseGet(() -> billingKeyRepository.save(new BillingKey(
                user,
                request.billingKey(),
                PROVIDER_PORTONE,
                portOnePaymentProperties.paymentChannelKey()
            )));

        String paymentId = "subscription-payment-" + UUID.randomUUID();
        PaymentTransaction transaction = paymentTransactionRepository.save(new PaymentTransaction(
            user,
            plan,
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            PROVIDER_PORTONE,
            portOnePaymentProperties.paymentChannelKey(),
            plan.getName() + " subscription"
        ));
        UserSubscription subscription = subscriptionRepository.save(new UserSubscription(user, plan, billingKey));
        return new PreparedSubscription(user, billingKey, transaction, subscription.getId(), transaction.getPaymentId());
    }

    private ActivatedSubscription completeFirstPayment(
        String paymentId,
        Long subscriptionId,
        PortOnePayment payment
    ) {
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Prepared subscription payment not found."));
        validatePaymentMatchesTransaction(transaction, payment);
        UserSubscription subscription = subscriptionRepository.findById(subscriptionId)
            .orElseThrow(() -> new IllegalArgumentException("Prepared subscription not found."));

        if (!payment.isPaid()) {
            transaction.markFailed("PortOne billing-key payment status is " + payment.status() + ".");
            subscription.markPastDue();
            return new ActivatedSubscription(false, false, paymentId, transaction.getProduct().getCode(), null, 0L, 0L, null, null);
        }

        Instant paidAt = payment.paidAt() == null ? Instant.now() : payment.paidAt();
        int billingAnchorDay = billingAnchorDay(paidAt);
        Instant periodEnd = nextMonthlyPeriodEnd(paidAt, billingAnchorDay);
        transaction.markPaid(paidAt);
        subscription.activate(paidAt, periodEnd, billingAnchorDay);
        return new ActivatedSubscription(
            true,
            true,
            paymentId,
            transaction.getProduct().getCode(),
            subscription.getBillingAnchorDay(),
            subscription.getPeriodTokenAmount(),
            subscription.getPeriodTokenRemaining(),
            subscription.getCurrentPeriodStart(),
            subscription.getCurrentPeriodEnd()
        );
    }

    private void markNextPaymentScheduled(Long subscriptionId, String paymentId, Instant scheduledAt) {
        UserSubscription subscription = subscriptionRepository.findById(subscriptionId)
            .orElseThrow(() -> new IllegalArgumentException("Subscription not found."));
        subscription.scheduleNextPayment(paymentId, scheduledAt);
    }

    private void prepareScheduledPayment(UserAccount user, PaymentProduct plan, String paymentId) {
        paymentTransactionRepository.save(new PaymentTransaction(
            user,
            plan,
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            PROVIDER_PORTONE,
            portOnePaymentProperties.paymentChannelKey(),
            plan.getName() + " subscription"
        ));
    }

    private ActivatedSubscription completeScheduledPayment(String paymentId, PortOnePayment payment) {
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Prepared subscription payment not found."));
        validatePaymentMatchesTransaction(transaction, payment);
        UserSubscription subscription = subscriptionRepository.findByNextPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Subscription scheduled payment not found."));

        if (subscription.getStatus() == SubscriptionStatus.CANCELED) {
            transaction.markFailed("Subscription was canceled before scheduled payment completion.");
            return new ActivatedSubscription(false, false, paymentId, transaction.getProduct().getCode(), null, 0L, 0L, null, null);
        }
        if (!payment.isPaid()) {
            transaction.markFailed("PortOne scheduled billing-key payment status is " + payment.status() + ".");
            subscription.markPastDue();
            return new ActivatedSubscription(false, false, paymentId, transaction.getProduct().getCode(), null, 0L, 0L, null, null);
        }

        Instant paidAt = payment.paidAt() == null ? Instant.now() : payment.paidAt();
        int billingAnchorDay = subscription.getBillingAnchorDay() == null
            ? billingAnchorDay(paidAt)
            : subscription.getBillingAnchorDay();
        Instant periodEnd = nextMonthlyPeriodEnd(paidAt, billingAnchorDay);
        transaction.markPaid(paidAt);
        subscription.activate(paidAt, periodEnd, billingAnchorDay);
        return new ActivatedSubscription(
            true,
            true,
            paymentId,
            transaction.getProduct().getCode(),
            subscription.getBillingAnchorDay(),
            subscription.getPeriodTokenAmount(),
            subscription.getPeriodTokenRemaining(),
            subscription.getCurrentPeriodStart(),
            subscription.getCurrentPeriodEnd()
        );
    }

    private PreparedSchedule prepareNextSchedule(String paidPaymentId) {
        PaymentTransaction paidTransaction = paymentTransactionRepository.findByPaymentId(paidPaymentId)
            .orElseThrow(() -> new IllegalArgumentException("Subscription payment not found."));
        UserSubscription subscription = subscriptionRepository.findByNextPaymentId(paidPaymentId)
            .orElseThrow(() -> new IllegalArgumentException("Subscription scheduled payment not found."));

        String nextPaymentId = "subscription-payment-" + UUID.randomUUID();
        prepareScheduledPayment(subscription.getUserAccount(), paidTransaction.getProduct(), nextPaymentId);
        return new PreparedSchedule(
            subscription.getId(),
            subscription.getUserAccount(),
            subscription.getBillingKey(),
            nextPaymentId,
            paidTransaction.getOrderName(),
            paidTransaction.getAmount(),
            paidTransaction.getCurrency(),
            subscription.getCurrentPeriodEnd()
        );
    }

    private PaymentProduct subscriptionPlan(String planCode) {
        if (planCode == null || planCode.isBlank()) {
            throw new IllegalArgumentException("planCode is required.");
        }
        return paymentProductRepository.findByCode(planCode)
            .filter(PaymentProduct::isSubscriptionPlan)
            .orElseThrow(() -> new IllegalArgumentException("Subscription plan not found."));
    }

    private void validatePaymentMatchesTransaction(PaymentTransaction transaction, PortOnePayment payment) {
        if (transaction.getAmount() != payment.amount()) {
            throw new IllegalStateException("Payment amount does not match prepared transaction.");
        }
        if (!transaction.getCurrency().equals(payment.currency())) {
            throw new IllegalStateException("Payment currency does not match prepared transaction.");
        }
    }

    private int billingAnchorDay(Instant paidAt) {
        return paidAt.atZone(BILLING_ZONE).getDayOfMonth();
    }

    private Instant nextMonthlyPeriodEnd(Instant periodStart, int billingAnchorDay) {
        ZonedDateTime start = periodStart.atZone(BILLING_ZONE);
        LocalDate nextMonth = start.toLocalDate().plusMonths(1);
        int billingDay = Math.min(billingAnchorDay, nextMonth.lengthOfMonth());
        LocalDate billingDate = nextMonth.withDayOfMonth(billingDay);
        LocalDateTime billingDateTime = LocalDateTime.of(billingDate, start.toLocalTime());
        return billingDateTime.atZone(BILLING_ZONE).toInstant();
    }

    private record PreparedSubscription(
        UserAccount user,
        BillingKey billingKey,
        PaymentTransaction transaction,
        Long subscriptionId,
        String paymentId
    ) {
    }

    private record ActivatedSubscription(
        boolean paid,
        boolean subscriptionActivated,
        String paymentId,
        String planCode,
        Integer billingAnchorDay,
        long periodTokenAmount,
        long periodTokenRemaining,
        Instant currentPeriodStart,
        Instant currentPeriodEnd
    ) {

        StartSubscriptionResponse toResponse(String nextPaymentId, Instant nextPaymentScheduledAt) {
            return new StartSubscriptionResponse(
                paid,
                subscriptionActivated,
                paymentId,
                planCode,
                billingAnchorDay,
                periodTokenAmount,
                periodTokenRemaining,
                currentPeriodStart,
                currentPeriodEnd,
                nextPaymentId,
                nextPaymentScheduledAt
            );
        }
    }

    private record PreparedSchedule(
        Long subscriptionId,
        UserAccount user,
        BillingKey billingKey,
        String nextPaymentId,
        String orderName,
        long amount,
        String currency,
        Instant timeToPay
    ) {
    }
}
