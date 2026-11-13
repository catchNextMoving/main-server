package wcwdfu.weasel.payment.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "user_subscription")
class UserSubscription {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false)
    private var plan: PaymentProduct? = null

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scheduled_plan_id")
    var scheduledPlan: PaymentProduct? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "billing_key_id")
    var billingKey: BillingKey? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: SubscriptionStatus? = null
        protected set

    @Column(name = "current_period_start")
    var currentPeriodStart: Instant? = null
        protected set

    @Column(name = "current_period_end")
    var currentPeriodEnd: Instant? = null
        protected set

    @Column(name = "billing_anchor_day")
    var billingAnchorDay: Int? = null
        protected set

    @Column(name = "canceled_at")
    var canceledAt: Instant? = null
        protected set

    @Column(name = "next_payment_id", length = 120)
    var nextPaymentId: String? = null
        protected set

    @Column(name = "next_payment_scheduled_at")
    var nextPaymentScheduledAt: Instant? = null
        protected set

    @Column(name = "period_token_amount", nullable = false)
    var periodTokenAmount: Long = 0
        protected set

    @Column(name = "period_token_remaining", nullable = false)
    var periodTokenRemaining: Long = 0
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(userAccount: UserAccount?, plan: PaymentProduct?, billingKey: BillingKey?) {
        this.userAccount = userAccount
        this.plan = plan
        this.billingKey = billingKey
        this.status = SubscriptionStatus.PENDING
        this.periodTokenAmount = 0L
        this.periodTokenRemaining = 0L
    }

    fun getPlan(): PaymentProduct { return plan!! }

    fun getUserAccount(): UserAccount { return userAccount!! }

    fun belongsTo(userAccount: UserAccount?): Boolean {
        return userAccount != null && this.userAccount!!.id == userAccount.id
    }

    fun hasAccessAt(now: Instant): Boolean {
        if (currentPeriodEnd == null || !currentPeriodEnd!!.isAfter(now)) return false
        return status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.CANCELED
    }

    fun activate(periodStart: Instant?, periodEnd: Instant?, billingAnchorDay: Int) {
        require(!(periodStart == null || periodEnd == null || !periodEnd.isAfter(periodStart))) { "Subscription period is invalid." }
        require(!(billingAnchorDay < 1 || billingAnchorDay > 31)) { "Billing anchor day must be between 1 and 31." }
        this.status = SubscriptionStatus.ACTIVE
        this.currentPeriodStart = periodStart
        this.currentPeriodEnd = periodEnd
        this.billingAnchorDay = billingAnchorDay
        val effectivePlan = (if (scheduledPlan == null) plan else scheduledPlan)!!
        this.plan = effectivePlan
        this.scheduledPlan = null
        this.periodTokenAmount = requireNotNull(effectivePlan.subscriptionTokenAmount)
        this.periodTokenRemaining = requireNotNull(effectivePlan.subscriptionTokenAmount)
    }

    fun markPastDue() { this.status = SubscriptionStatus.PAST_DUE }

    fun scheduleNextPayment(nextPaymentId: String?, scheduledAt: Instant?) {
        this.nextPaymentId = nextPaymentId
        this.nextPaymentScheduledAt = scheduledAt
    }

    fun applyImmediatePlanChange(targetPlan: PaymentProduct?, additionalTokenAmount: Long) {
        requireNotNull(targetPlan) { "Target subscription plan is required." }
        require(additionalTokenAmount >= 0) { "Additional token amount cannot be negative." }
        this.plan = targetPlan
        this.scheduledPlan = null
        this.periodTokenAmount += additionalTokenAmount
        this.periodTokenRemaining += additionalTokenAmount
    }

    fun schedulePlanChange(targetPlan: PaymentProduct?) {
        requireNotNull(targetPlan) { "Target subscription plan is required." }
        this.scheduledPlan = targetPlan
    }

    fun cancelAtPeriodEnd(canceledAt: Instant?) {
        this.status = SubscriptionStatus.CANCELED
        this.canceledAt = if (canceledAt == null) Instant.now() else canceledAt
        this.nextPaymentId = null
        this.nextPaymentScheduledAt = null
        this.scheduledPlan = null
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
