package wcwdfu.weasel.payment.service;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.response.CurrentSubscriptionResponse;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;

@Service
public class SubscriptionQueryService {

    private static final List<SubscriptionStatus> VISIBLE_STATUSES = List.of(
        SubscriptionStatus.ACTIVE,
        SubscriptionStatus.CANCELED,
        SubscriptionStatus.PAST_DUE
    );

    private final UserAccountService userAccountService;
    private final UserSubscriptionRepository subscriptionRepository;

    public SubscriptionQueryService(
        UserAccountService userAccountService,
        UserSubscriptionRepository subscriptionRepository
    ) {
        this.userAccountService = userAccountService;
        this.subscriptionRepository = subscriptionRepository;
    }

    @Transactional(readOnly = true)
    public CurrentSubscriptionResponse current(String googleSub) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return subscriptionRepository.findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDesc(
                user.getId(),
                VISIBLE_STATUSES
            )
            .map(this::toResponse)
            .orElseGet(CurrentSubscriptionResponse::none);
    }

    private CurrentSubscriptionResponse toResponse(UserSubscription subscription) {
        PaymentProduct plan = subscription.getPlan();
        PaymentProduct scheduledPlan = subscription.getScheduledPlan();
        return new CurrentSubscriptionResponse(
            true,
            hasAccess(subscription),
            subscription.getStatus().name(),
            plan.getCode(),
            plan.getName(),
            scheduledPlan == null ? null : scheduledPlan.getCode(),
            scheduledPlan == null ? null : scheduledPlan.getName(),
            plan.getPriceAmount(),
            plan.getCurrency(),
            plan.getBillingPeriodDays(),
            subscription.getBillingAnchorDay(),
            subscription.getPeriodTokenAmount(),
            subscription.getPeriodTokenRemaining(),
            plan.getWeeklyQuestionLimit(),
            subscription.getCurrentPeriodStart(),
            subscription.getCurrentPeriodEnd(),
            subscription.getCanceledAt(),
            subscription.getNextPaymentId(),
            subscription.getNextPaymentScheduledAt()
        );
    }

    private boolean hasAccess(UserSubscription subscription) {
        if (subscription.getCurrentPeriodEnd() == null || !subscription.getCurrentPeriodEnd().isAfter(Instant.now())) {
            return false;
        }
        return subscription.getStatus() == SubscriptionStatus.ACTIVE
            || subscription.getStatus() == SubscriptionStatus.CANCELED;
    }
}
