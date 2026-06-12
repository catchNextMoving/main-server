package wcwdfu.weasel.payment.service;

import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.request.ChangeSubscriptionPlanRequest;
import wcwdfu.weasel.payment.api.response.ChangeSubscriptionPlanResponse;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.BillingKey;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.PaymentProductRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.PortOneScheduledPayment;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;

@Service
public class SubscriptionPlanChangeService {

    private static final String PROVIDER_PORTONE = "PORTONE";

    private final PortOnePaymentProperties portOnePaymentProperties;
    private final PortOnePaymentClient portOnePaymentClient;
    private final UserAccountService userAccountService;
    private final PaymentProductRepository paymentProductRepository;
    private final PaymentTransactionRepository paymentTransactionRepository;
    private final UserSubscriptionRepository subscriptionRepository;
    private final TransactionTemplate transactionTemplate;

    public SubscriptionPlanChangeService(
        PortOnePaymentProperties portOnePaymentProperties,
        PortOnePaymentClient portOnePaymentClient,
        UserAccountService userAccountService,
        PaymentProductRepository paymentProductRepository,
        PaymentTransactionRepository paymentTransactionRepository,
        UserSubscriptionRepository subscriptionRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.portOnePaymentProperties = portOnePaymentProperties;
        this.portOnePaymentClient = portOnePaymentClient;
        this.userAccountService = userAccountService;
        this.paymentProductRepository = paymentProductRepository;
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.transactionTemplate = transactionTemplate;
    }

    public ChangeSubscriptionPlanResponse changePlan(String googleSub, ChangeSubscriptionPlanRequest request) {
        portOnePaymentProperties.validateReady();
        PreparedPlanChange prepared = transactionTemplate.execute(status -> preparePlanChange(googleSub, request));
        if (prepared.upgrade()) {
            PortOnePayment payment = portOnePaymentClient.payWithBillingKey(
                prepared.paymentId(),
                prepared.billingKey(),
                prepared.orderName(),
                prepared.customerId(),
                prepared.chargeAmount(),
                prepared.currency()
            );
            AppliedPlanChange applied = transactionTemplate.execute(status -> completeUpgrade(prepared, payment));
            if (!applied.changedImmediately()) {
                return applied.toResponse(null, null);
            }
            return replaceNextSchedule(applied);
        }

        if (prepared.oldNextPaymentId() != null && !prepared.oldNextPaymentId().isBlank()) {
            portOnePaymentClient.cancelScheduledPayment(prepared.oldNextPaymentId());
        }
        AppliedPlanChange applied = transactionTemplate.execute(status -> scheduleDowngrade(prepared));
        return scheduleNextPayment(applied);
    }

    private PreparedPlanChange preparePlanChange(String googleSub, ChangeSubscriptionPlanRequest request) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        UserSubscription subscription = activeSubscription(user);
        PaymentProduct currentPlan = subscription.getPlan();
        PaymentProduct targetPlan = subscriptionPlan(request.planCode());
        if (currentPlan.getCode().equals(targetPlan.getCode())) {
            throw new IllegalArgumentException("Target plan is already active.");
        }
        if (!currentPlan.getCurrency().equals(targetPlan.getCurrency())) {
            throw new IllegalStateException("Subscription plan currency cannot be changed.");
        }
        BillingKey billingKey = subscription.getBillingKey();
        if (billingKey == null || !billingKey.isActive()) {
            throw new IllegalStateException("Active billing key not found.");
        }
        if (subscription.getCurrentPeriodEnd() == null) {
            throw new IllegalStateException("Current subscription period end is missing.");
        }

        long priceDiff = targetPlan.getPriceAmount() - currentPlan.getPriceAmount();
        long tokenDiff = targetPlan.getSubscriptionTokenAmount() - currentPlan.getSubscriptionTokenAmount();
        if (priceDiff == 0L) {
            throw new IllegalArgumentException("Target plan price is the same as the current plan.");
        }
        if (priceDiff > 0L && tokenDiff < 0L) {
            throw new IllegalStateException("Upgrade target token amount is lower than current plan.");
        }

        String paymentId = null;
        String orderName = targetPlan.getName() + " subscription";
        if (priceDiff > 0L) {
            paymentId = "subscription-upgrade-" + UUID.randomUUID();
            orderName = targetPlan.getName() + " subscription upgrade";
            PaymentTransaction transaction = new PaymentTransaction(
                user,
                targetPlan,
                paymentId,
                PaymentTransactionType.SUBSCRIPTION,
                PROVIDER_PORTONE,
                portOnePaymentProperties.paymentChannelKey(),
                orderName,
                priceDiff,
                targetPlan.getCurrency()
            );
            paymentTransactionRepository.save(transaction);
        }

        return new PreparedPlanChange(
            user.getId(),
            user.getGoogleSub(),
            subscription.getId(),
            billingKey.getBillingKey(),
            currentPlan.getCode(),
            targetPlan.getCode(),
            targetPlan.getName(),
            priceDiff > 0L,
            paymentId,
            orderName,
            Math.max(priceDiff, 0L),
            targetPlan.getCurrency(),
            Math.max(tokenDiff, 0L),
            subscription.getCurrentPeriodEnd(),
            subscription.getNextPaymentId()
        );
    }

    private AppliedPlanChange completeUpgrade(PreparedPlanChange prepared, PortOnePayment payment) {
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(prepared.paymentId())
            .orElseThrow(() -> new IllegalArgumentException("Prepared upgrade payment not found."));
        validatePaymentMatchesTransaction(transaction, payment);
        UserSubscription subscription = subscriptionRepository.findById(prepared.subscriptionId())
            .orElseThrow(() -> new IllegalArgumentException("Active subscription not found."));

        if (!payment.isPaid()) {
            transaction.markFailed("PortOne billing-key payment status is " + payment.status() + ".");
            return AppliedPlanChange.notChanged(
                "UPGRADE",
                subscription,
                prepared.paymentId(),
                prepared.chargeAmount(),
                prepared.currency(),
                prepared.additionalTokenAmount()
            );
        }

        PaymentProduct targetPlan = subscriptionPlan(prepared.targetPlanCode());
        transaction.markPaid(payment.paidAt() == null ? Instant.now() : payment.paidAt());
        subscription.applyImmediatePlanChange(targetPlan, prepared.additionalTokenAmount());
        return AppliedPlanChange.changed(
            "UPGRADE",
            true,
            false,
            subscription,
            prepared.paymentId(),
            prepared.chargeAmount(),
            prepared.currency(),
            prepared.additionalTokenAmount()
        );
    }

    private AppliedPlanChange scheduleDowngrade(PreparedPlanChange prepared) {
        UserSubscription subscription = subscriptionRepository.findById(prepared.subscriptionId())
            .orElseThrow(() -> new IllegalArgumentException("Active subscription not found."));
        PaymentProduct targetPlan = subscriptionPlan(prepared.targetPlanCode());
        subscription.schedulePlanChange(targetPlan);
        markOldNextPaymentCanceled(prepared.oldNextPaymentId());
        return AppliedPlanChange.changed(
            "DOWNGRADE",
            false,
            true,
            subscription,
            null,
            0L,
            targetPlan.getCurrency(),
            0L
        );
    }

    private ChangeSubscriptionPlanResponse replaceNextSchedule(AppliedPlanChange applied) {
        if (applied.oldNextPaymentId() != null && !applied.oldNextPaymentId().isBlank()) {
            portOnePaymentClient.cancelScheduledPayment(applied.oldNextPaymentId());
        }
        AppliedPlanChange preparedSchedule = transactionTemplate.execute(status -> prepareReplacementSchedule(applied));
        return scheduleNextPayment(preparedSchedule);
    }

    private AppliedPlanChange prepareReplacementSchedule(AppliedPlanChange applied) {
        UserSubscription subscription = subscriptionRepository.findById(applied.subscriptionId())
            .orElseThrow(() -> new IllegalArgumentException("Active subscription not found."));
        markOldNextPaymentCanceled(applied.oldNextPaymentId());
        return applied.withPreparedSchedule(prepareNextPaymentTransaction(subscription));
    }

    private ChangeSubscriptionPlanResponse scheduleNextPayment(AppliedPlanChange applied) {
        PreparedNextPayment nextPayment = transactionTemplate.execute(status -> prepareScheduleIfMissing(applied));
        PortOneScheduledPayment scheduledPayment = portOnePaymentClient.scheduleBillingKeyPayment(
            nextPayment.paymentId(),
            nextPayment.billingKey(),
            nextPayment.orderName(),
            nextPayment.customerId(),
            nextPayment.amount(),
            nextPayment.currency(),
            nextPayment.timeToPay()
        );
        AppliedPlanChange marked = transactionTemplate.execute(status -> markNextPaymentScheduled(
            applied,
            scheduledPayment.paymentId(),
            scheduledPayment.timeToPay()
        ));
        return marked.toResponse(scheduledPayment.paymentId(), scheduledPayment.timeToPay());
    }

    private PreparedNextPayment prepareScheduleIfMissing(AppliedPlanChange applied) {
        if (applied.preparedNextPayment() != null) {
            return applied.preparedNextPayment();
        }
        UserSubscription subscription = subscriptionRepository.findById(applied.subscriptionId())
            .orElseThrow(() -> new IllegalArgumentException("Active subscription not found."));
        return prepareNextPaymentTransaction(subscription);
    }

    private PreparedNextPayment prepareNextPaymentTransaction(UserSubscription subscription) {
        PaymentProduct nextPlan = subscription.getScheduledPlan() == null
            ? subscription.getPlan()
            : subscription.getScheduledPlan();
        String paymentId = "subscription-payment-" + UUID.randomUUID();
        String orderName = nextPlan.getName() + " subscription";
        PaymentTransaction transaction = new PaymentTransaction(
            subscription.getUserAccount(),
            nextPlan,
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            PROVIDER_PORTONE,
            portOnePaymentProperties.paymentChannelKey(),
            orderName
        );
        paymentTransactionRepository.save(transaction);
        return new PreparedNextPayment(
            paymentId,
            subscription.getBillingKey().getBillingKey(),
            orderName,
            subscription.getUserAccount().getGoogleSub(),
            transaction.getAmount(),
            transaction.getCurrency(),
            subscription.getCurrentPeriodEnd()
        );
    }

    private AppliedPlanChange markNextPaymentScheduled(
        AppliedPlanChange applied,
        String paymentId,
        Instant scheduledAt
    ) {
        UserSubscription subscription = subscriptionRepository.findById(applied.subscriptionId())
            .orElseThrow(() -> new IllegalArgumentException("Active subscription not found."));
        subscription.scheduleNextPayment(paymentId, scheduledAt);
        return applied.withSubscription(subscription);
    }

    private void markOldNextPaymentCanceled(String paymentId) {
        if (paymentId == null || paymentId.isBlank()) {
            return;
        }
        paymentTransactionRepository.findByPaymentId(paymentId)
            .ifPresent(transaction -> transaction.markCanceled("Replaced by subscription plan change."));
    }

    private UserSubscription activeSubscription(UserAccount user) {
        return subscriptionRepository.findByUserAccountIdAndStatus(user.getId(), SubscriptionStatus.ACTIVE)
            .orElseThrow(() -> new IllegalStateException("Active subscription not found."));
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

    private record PreparedPlanChange(
        Long userId,
        String customerId,
        Long subscriptionId,
        String billingKey,
        String currentPlanCode,
        String targetPlanCode,
        String targetPlanName,
        boolean upgrade,
        String paymentId,
        String orderName,
        long chargeAmount,
        String currency,
        long additionalTokenAmount,
        Instant currentPeriodEnd,
        String oldNextPaymentId
    ) {
    }

    private record AppliedPlanChange(
        String changeType,
        boolean changedImmediately,
        boolean scheduledForNextPeriod,
        Long subscriptionId,
        String currentPlanCode,
        String scheduledPlanCode,
        String paymentId,
        long chargedAmount,
        String currency,
        long additionalTokenAmount,
        long periodTokenAmount,
        long periodTokenRemaining,
        Instant currentPeriodEnd,
        String oldNextPaymentId,
        PreparedNextPayment preparedNextPayment
    ) {

        static AppliedPlanChange changed(
            String changeType,
            boolean changedImmediately,
            boolean scheduledForNextPeriod,
            UserSubscription subscription,
            String paymentId,
            long chargedAmount,
            String currency,
            long additionalTokenAmount
        ) {
            return fromSubscription(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                subscription,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount
            );
        }

        static AppliedPlanChange notChanged(
            String changeType,
            UserSubscription subscription,
            String paymentId,
            long chargedAmount,
            String currency,
            long additionalTokenAmount
        ) {
            return fromSubscription(
                changeType,
                false,
                false,
                subscription,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount
            );
        }

        private static AppliedPlanChange fromSubscription(
            String changeType,
            boolean changedImmediately,
            boolean scheduledForNextPeriod,
            UserSubscription subscription,
            String paymentId,
            long chargedAmount,
            String currency,
            long additionalTokenAmount
        ) {
            PaymentProduct scheduledPlan = subscription.getScheduledPlan();
            return new AppliedPlanChange(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                subscription.getId(),
                subscription.getPlan().getCode(),
                scheduledPlan == null ? null : scheduledPlan.getCode(),
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                subscription.getPeriodTokenAmount(),
                subscription.getPeriodTokenRemaining(),
                subscription.getCurrentPeriodEnd(),
                subscription.getNextPaymentId(),
                null
            );
        }

        AppliedPlanChange withPreparedSchedule(PreparedNextPayment preparedNextPayment) {
            return new AppliedPlanChange(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                subscriptionId,
                currentPlanCode,
                scheduledPlanCode,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                periodTokenAmount,
                periodTokenRemaining,
                currentPeriodEnd,
                oldNextPaymentId,
                preparedNextPayment
            );
        }

        AppliedPlanChange withSubscription(UserSubscription subscription) {
            PaymentProduct scheduledPlan = subscription.getScheduledPlan();
            return new AppliedPlanChange(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                subscription.getId(),
                subscription.getPlan().getCode(),
                scheduledPlan == null ? null : scheduledPlan.getCode(),
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                subscription.getPeriodTokenAmount(),
                subscription.getPeriodTokenRemaining(),
                subscription.getCurrentPeriodEnd(),
                oldNextPaymentId,
                preparedNextPayment
            );
        }

        ChangeSubscriptionPlanResponse toResponse(String nextPaymentId, Instant nextPaymentScheduledAt) {
            return new ChangeSubscriptionPlanResponse(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                currentPlanCode,
                scheduledPlanCode,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                periodTokenAmount,
                periodTokenRemaining,
                currentPeriodEnd,
                nextPaymentId,
                nextPaymentScheduledAt
            );
        }
    }

    private record PreparedNextPayment(
        String paymentId,
        String billingKey,
        String orderName,
        String customerId,
        long amount,
        String currency,
        Instant timeToPay
    ) {
    }
}
