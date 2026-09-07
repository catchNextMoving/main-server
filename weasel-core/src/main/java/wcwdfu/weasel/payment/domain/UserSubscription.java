package wcwdfu.weasel.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "user_subscription")
public class UserSubscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false)
    private PaymentProduct plan;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scheduled_plan_id")
    private PaymentProduct scheduledPlan;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "billing_key_id")
    private BillingKey billingKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SubscriptionStatus status;

    @Column(name = "current_period_start")
    private Instant currentPeriodStart;

    @Column(name = "current_period_end")
    private Instant currentPeriodEnd;

    @Column(name = "billing_anchor_day")
    private Integer billingAnchorDay;

    @Column(name = "canceled_at")
    private Instant canceledAt;

    @Column(name = "next_payment_id", length = 120)
    private String nextPaymentId;

    @Column(name = "next_payment_scheduled_at")
    private Instant nextPaymentScheduledAt;

    @Column(name = "period_token_amount", nullable = false)
    private long periodTokenAmount;

    @Column(name = "period_token_remaining", nullable = false)
    private long periodTokenRemaining;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserSubscription() {
    }

    public UserSubscription(UserAccount userAccount, PaymentProduct plan, BillingKey billingKey) {
        this.userAccount = userAccount;
        this.plan = plan;
        this.billingKey = billingKey;
        this.status = SubscriptionStatus.PENDING;
        this.periodTokenAmount = 0L;
        this.periodTokenRemaining = 0L;
    }

    public Long getId() {
        return id;
    }

    public PaymentProduct getPlan() {
        return plan;
    }

    public PaymentProduct getScheduledPlan() {
        return scheduledPlan;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public BillingKey getBillingKey() {
        return billingKey;
    }

    public SubscriptionStatus getStatus() {
        return status;
    }

    public Instant getCurrentPeriodStart() {
        return currentPeriodStart;
    }

    public Instant getCurrentPeriodEnd() {
        return currentPeriodEnd;
    }

    public Integer getBillingAnchorDay() {
        return billingAnchorDay;
    }

    public Instant getCanceledAt() {
        return canceledAt;
    }

    public String getNextPaymentId() {
        return nextPaymentId;
    }

    public Instant getNextPaymentScheduledAt() {
        return nextPaymentScheduledAt;
    }

    public long getPeriodTokenAmount() {
        return periodTokenAmount;
    }

    public long getPeriodTokenRemaining() {
        return periodTokenRemaining;
    }

    public boolean belongsTo(UserAccount userAccount) {
        return userAccount != null && Objects.equals(this.userAccount.getId(), userAccount.getId());
    }

    public boolean hasAccessAt(Instant now) {
        if (currentPeriodEnd == null || !currentPeriodEnd.isAfter(now)) return false;
        return status == SubscriptionStatus.ACTIVE || status == SubscriptionStatus.CANCELED;
    }

    public void activate(Instant periodStart, Instant periodEnd, int billingAnchorDay) {
        if (periodStart == null || periodEnd == null || !periodEnd.isAfter(periodStart)) {
            throw new IllegalArgumentException("Subscription period is invalid.");
        }
        if (billingAnchorDay < 1 || billingAnchorDay > 31) {
            throw new IllegalArgumentException("Billing anchor day must be between 1 and 31.");
        }
        this.status = SubscriptionStatus.ACTIVE;
        this.currentPeriodStart = periodStart;
        this.currentPeriodEnd = periodEnd;
        this.billingAnchorDay = billingAnchorDay;
        PaymentProduct effectivePlan = scheduledPlan == null ? plan : scheduledPlan;
        this.plan = effectivePlan;
        this.scheduledPlan = null;
        this.periodTokenAmount = effectivePlan.getSubscriptionTokenAmount();
        this.periodTokenRemaining = effectivePlan.getSubscriptionTokenAmount();
    }

    public void markPastDue() {
        this.status = SubscriptionStatus.PAST_DUE;
    }

    public void scheduleNextPayment(String nextPaymentId, Instant scheduledAt) {
        this.nextPaymentId = nextPaymentId;
        this.nextPaymentScheduledAt = scheduledAt;
    }

    public void applyImmediatePlanChange(PaymentProduct targetPlan, long additionalTokenAmount) {
        if (targetPlan == null) {
            throw new IllegalArgumentException("Target subscription plan is required.");
        }
        if (additionalTokenAmount < 0) {
            throw new IllegalArgumentException("Additional token amount cannot be negative.");
        }
        this.plan = targetPlan;
        this.scheduledPlan = null;
        this.periodTokenAmount += additionalTokenAmount;
        this.periodTokenRemaining += additionalTokenAmount;
    }

    public void schedulePlanChange(PaymentProduct targetPlan) {
        if (targetPlan == null) {
            throw new IllegalArgumentException("Target subscription plan is required.");
        }
        this.scheduledPlan = targetPlan;
    }

    public void cancelAtPeriodEnd(Instant canceledAt) {
        this.status = SubscriptionStatus.CANCELED;
        this.canceledAt = canceledAt == null ? Instant.now() : canceledAt;
        this.nextPaymentId = null;
        this.nextPaymentScheduledAt = null;
        this.scheduledPlan = null;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
