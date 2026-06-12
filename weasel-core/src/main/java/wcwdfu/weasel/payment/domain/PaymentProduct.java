package wcwdfu.weasel.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "payment_product")
public class PaymentProduct {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 60)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 30)
    private PaymentProductType productType;

    @Column(name = "price_amount", nullable = false)
    private long priceAmount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "token_amount")
    private Long tokenAmount;

    @Column(name = "subscription_token_amount")
    private Long subscriptionTokenAmount;

    @Column(name = "billing_period_days")
    private Integer billingPeriodDays;

    @Column(name = "weekly_question_limit")
    private Integer weeklyQuestionLimit;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentProduct() {
    }

    public PaymentProduct(
        String code,
        String name,
        PaymentProductType productType,
        long priceAmount,
        String currency,
        Long tokenAmount,
        Long subscriptionTokenAmount,
        Integer billingPeriodDays,
        Integer weeklyQuestionLimit,
        boolean active
    ) {
        this.code = code;
        this.name = name;
        this.productType = productType;
        this.priceAmount = priceAmount;
        this.currency = currency;
        this.tokenAmount = tokenAmount;
        this.subscriptionTokenAmount = subscriptionTokenAmount;
        this.billingPeriodDays = billingPeriodDays;
        this.weeklyQuestionLimit = weeklyQuestionLimit;
        this.active = active;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public PaymentProductType getProductType() {
        return productType;
    }

    public long getPriceAmount() {
        return priceAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public Long getTokenAmount() {
        return tokenAmount;
    }

    public Long getSubscriptionTokenAmount() {
        return subscriptionTokenAmount;
    }

    public Integer getBillingPeriodDays() {
        return billingPeriodDays;
    }

    public Integer getWeeklyQuestionLimit() {
        return weeklyQuestionLimit;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isOneTimeTokenProduct() {
        return active
            && productType == PaymentProductType.ONE_TIME_TOKEN
            && tokenAmount != null
            && tokenAmount > 0;
    }

    public boolean isSubscriptionPlan() {
        return active
            && productType == PaymentProductType.SUBSCRIPTION
            && subscriptionTokenAmount != null
            && subscriptionTokenAmount > 0
            && billingPeriodDays != null
            && billingPeriodDays > 0;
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
