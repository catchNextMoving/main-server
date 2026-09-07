package wcwdfu.weasel.user.account.service;

import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository;
import wcwdfu.weasel.user.account.domain.AccountTier;

@Service
public class UserAccountTierService {

    private final UserSubscriptionRepository subscriptionRepository;
    private final Clock clock;

    public UserAccountTierService(UserSubscriptionRepository subscriptionRepository, Clock clock) {
        this.subscriptionRepository = subscriptionRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AccountTier resolve(Long userId) {
        Instant now = clock.instant();
        return subscriptionRepository.findCurrentByUserId(userId)
            .filter(subscription -> subscription.hasAccessAt(now))
            .map(subscription -> AccountTier.PAID)
            .orElse(AccountTier.FREE);
    }
}
