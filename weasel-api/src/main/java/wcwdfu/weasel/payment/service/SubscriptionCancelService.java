package wcwdfu.weasel.payment.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.payment.api.response.CancelSubscriptionResponse;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;

@Service
public class SubscriptionCancelService {

    private final PortOnePaymentClient portOnePaymentClient;
    private final UserAccountService userAccountService;
    private final UserSubscriptionRepository subscriptionRepository;
    private final TransactionTemplate transactionTemplate;

    public SubscriptionCancelService(
        PortOnePaymentClient portOnePaymentClient,
        UserAccountService userAccountService,
        UserSubscriptionRepository subscriptionRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.portOnePaymentClient = portOnePaymentClient;
        this.userAccountService = userAccountService;
        this.subscriptionRepository = subscriptionRepository;
        this.transactionTemplate = transactionTemplate;
    }

    public CancelSubscriptionResponse cancel(String googleSub) {
        CancelTarget target = transactionTemplate.execute(status -> findCancelTarget(googleSub));
        if (target.nextPaymentId() != null && !target.nextPaymentId().isBlank()) {
            portOnePaymentClient.cancelScheduledPayment(target.nextPaymentId());
        }
        return transactionTemplate.execute(status -> markCanceled(googleSub));
    }

    private CancelTarget findCancelTarget(String googleSub) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        UserSubscription subscription = subscriptionRepository.findByUserAccountIdAndStatus(
                user.getId(),
                SubscriptionStatus.ACTIVE
            )
            .orElseThrow(() -> new IllegalStateException("Active subscription not found."));
        return new CancelTarget(subscription.getNextPaymentId());
    }

    private CancelSubscriptionResponse markCanceled(String googleSub) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        UserSubscription subscription = subscriptionRepository.findByUserAccountIdAndStatus(
                user.getId(),
                SubscriptionStatus.ACTIVE
            )
            .orElseThrow(() -> new IllegalStateException("Active subscription not found."));
        subscription.cancelAtPeriodEnd(null);
        return new CancelSubscriptionResponse(
            true,
            subscription.getPlan().getCode(),
            subscription.getCurrentPeriodEnd()
        );
    }

    private record CancelTarget(
        String nextPaymentId
    ) {
    }
}
