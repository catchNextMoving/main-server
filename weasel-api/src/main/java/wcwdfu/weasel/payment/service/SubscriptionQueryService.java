package wcwdfu.weasel.payment.service;

import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.response.CurrentSubscriptionResponse;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;

@Service
public class SubscriptionQueryService {

    private final UserAccountService userAccountService;
    private final UserSubscriptionRepository subscriptionRepository;
    private final Clock clock;

    public SubscriptionQueryService(
        UserAccountService userAccountService,
        UserSubscriptionRepository subscriptionRepository,
        Clock clock
    ) {
        this.userAccountService = userAccountService;
        this.subscriptionRepository = subscriptionRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CurrentSubscriptionResponse current(String googleSub) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return subscriptionRepository.findCurrentByUserId(user.getId())
            .map(this::toResponse)
            .orElseGet(CurrentSubscriptionResponse::none);
    }

    private CurrentSubscriptionResponse toResponse(UserSubscription subscription) {
        PaymentProduct plan = subscription.getPlan();
        PaymentProduct scheduledPlan = subscription.getScheduledPlan();
        return new CurrentSubscriptionResponse(
            true,
            subscription.hasAccessAt(clock.instant()),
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

}
