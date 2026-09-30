package wcwdfu.weasel.user.account.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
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

    @Transactional(readOnly = true)
    public Map<Long, AccountTier> resolveAll(Collection<Long> userIds, Instant asOf) {
        if (userIds.isEmpty()) return Map.of();
        Map<Long, AccountTier> tiers = new HashMap<>();
        userIds.forEach(userId -> tiers.put(userId, AccountTier.FREE));
        subscriptionRepository.findCurrentByUserIds(userIds).forEach(subscription ->
            tiers.put(subscription.getUserAccount().getId(),
                subscription.hasAccessAt(asOf) ? AccountTier.PAID : AccountTier.FREE)
        );
        return tiers;
    }
}
