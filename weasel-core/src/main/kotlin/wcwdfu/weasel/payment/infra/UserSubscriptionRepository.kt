package wcwdfu.weasel.payment.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription
import java.util.*

interface UserSubscriptionRepository : JpaRepository<UserSubscription, Long> {
    fun findCurrentByUserId(userId: Long?): Optional<UserSubscription> {
        return findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDescIdDesc(
            userId,
            java.util.List.of<SubscriptionStatus>(
                SubscriptionStatus.ACTIVE,
                SubscriptionStatus.CANCELED,
                SubscriptionStatus.PAST_DUE
            )
        )
    }

    @Query(
        value = """select distinct on (user_id) * from user_subscription
where user_id in (:userIds) and status in ('ACTIVE', 'CANCELED', 'PAST_DUE')
order by user_id, current_period_end desc, id desc""", nativeQuery = true
    )
    fun findCurrentByUserIds(@Param("userIds") userIds: MutableCollection<Long>?): MutableList<UserSubscription>

    fun existsByUserAccountIdAndStatus(userId: Long?, status: SubscriptionStatus?): Boolean

    fun findByUserAccountIdAndStatus(userId: Long?, status: SubscriptionStatus?): Optional<UserSubscription>

    fun findFirstByUserAccountIdAndStatusInOrderByCurrentPeriodEndDescIdDesc(
        userId: Long?,
        statuses: MutableCollection<SubscriptionStatus>?
    ): Optional<UserSubscription>

    fun findByNextPaymentId(nextPaymentId: String?): Optional<UserSubscription>
}
