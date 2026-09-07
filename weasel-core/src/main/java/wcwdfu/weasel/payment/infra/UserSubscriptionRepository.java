package wcwdfu.weasel.payment.infra;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;

public interface UserSubscriptionRepository extends JpaRepository<UserSubscription, Long> {

    default Optional<UserSubscription> findCurrentByUserId(Long userId) {
        return findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDesc(
            userId,
            List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.CANCELED, SubscriptionStatus.PAST_DUE)
        );
    }

    boolean existsByUserAccountIdAndStatus(Long userId, SubscriptionStatus status);

    Optional<UserSubscription> findByUserAccountIdAndStatus(Long userId, SubscriptionStatus status);

    Optional<UserSubscription> findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDesc(
        Long userId,
        Collection<SubscriptionStatus> statuses
    );

    Optional<UserSubscription> findByNextPaymentId(String nextPaymentId);
}
