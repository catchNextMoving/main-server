package wcwdfu.weasel.payment.infra;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.payment.domain.SubscriptionStatus;
import wcwdfu.weasel.payment.domain.UserSubscription;

public interface UserSubscriptionRepository extends JpaRepository<UserSubscription, Long> {

    default Optional<UserSubscription> findCurrentByUserId(Long userId) {
        return findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDescIdDesc(
            userId,
            List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.CANCELED, SubscriptionStatus.PAST_DUE)
        );
    }

    @Query(value = """
        select distinct on (user_id) * from user_subscription
        where user_id in (:userIds) and status in ('ACTIVE', 'CANCELED', 'PAST_DUE')
        order by user_id, current_period_end desc, id desc
        """, nativeQuery = true)
    List<UserSubscription> findCurrentByUserIds(@Param("userIds") Collection<Long> userIds);

    boolean existsByUserAccountIdAndStatus(Long userId, SubscriptionStatus status);

    Optional<UserSubscription> findByUserAccountIdAndStatus(Long userId, SubscriptionStatus status);

    Optional<UserSubscription> findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDescIdDesc(
        Long userId,
        Collection<SubscriptionStatus> statuses
    );

    Optional<UserSubscription> findByNextPaymentId(String nextPaymentId);
}
