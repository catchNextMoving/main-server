package wcwdfu.weasel.user.account.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository
import wcwdfu.weasel.user.account.domain.AccountTier
import java.time.Clock
import java.time.Instant
import java.util.function.Function
import java.util.function.Predicate

@Service
class UserAccountTierService(private val subscriptionRepository: UserSubscriptionRepository, private val clock: Clock) {
    @Transactional(readOnly = true)
    fun resolve(userId: Long?): AccountTier {
        val now = clock.instant()
        return subscriptionRepository.findCurrentByUserId(userId)
            .filter(Predicate { subscription: UserSubscription -> subscription.hasAccessAt(now) })
            .map<AccountTier>(Function { subscription: UserSubscription -> AccountTier.PAID })
            .orElse(AccountTier.FREE)
    }

    @Transactional(readOnly = true)
    fun resolveAll(userIds: MutableCollection<Long>, asOf: Instant): MutableMap<Long, AccountTier> {
        if (userIds.isEmpty()) return java.util.Map.of<Long, AccountTier>()
        val tiers: MutableMap<Long, AccountTier> = HashMap<Long, AccountTier>()
        userIds.forEach({ userId: Long -> tiers.put(userId, AccountTier.FREE) })
        subscriptionRepository.findCurrentByUserIds(userIds).forEach({ subscription: UserSubscription ->
            tiers.put(
                requireNotNull(subscription.getUserAccount().id),
                if (subscription.hasAccessAt(asOf)) AccountTier.PAID else AccountTier.FREE
            )
        }
        )
        return tiers
    }
}
