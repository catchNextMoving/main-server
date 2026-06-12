package wcwdfu.weasel.payment.infra;

import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;

public interface UserSubscriptionRepository extends JpaRepository<UserSubscription, Long> {

    boolean existsByUserAccountIdAndStatus(Long userId, SubscriptionStatus status);

    Optional<UserSubscription> findByUserAccountIdAndStatus(Long userId, SubscriptionStatus status);

    Optional<UserSubscription> findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDesc(
        Long userId,
        Collection<SubscriptionStatus> statuses
    );

    Optional<UserSubscription> findByNextPaymentId(String nextPaymentId);
}
