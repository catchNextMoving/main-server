package wcwdfu.weasel.payment.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "payment_product")
class PaymentProduct {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(nullable = false, unique = true, length = 60)
    var code: String? = null
        protected set

    @Column(nullable = false, length = 120)
    var name: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 30)
    var productType: PaymentProductType? = null
        protected set

    @Column(name = "price_amount", nullable = false)
    var priceAmount: Long = 0
        protected set

    @Column(nullable = false, length = 3)
    var currency: String? = null
        protected set

    @Column(name = "token_amount")
    var tokenAmount: Long? = null
        protected set

    @Column(name = "subscription_token_amount")
    var subscriptionTokenAmount: Long? = null
        protected set

    @Column(name = "billing_period_days")
    var billingPeriodDays: Int? = null
        protected set

    @Column(name = "weekly_question_limit")
    var weeklyQuestionLimit: Int? = null
        protected set

    @Column(nullable = false)
    var active: Boolean = false
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        code: String?,
        name: String?,
        productType: PaymentProductType?,
        priceAmount: Long,
        currency: String?,
        tokenAmount: Long?,
        subscriptionTokenAmount: Long?,
        billingPeriodDays: Int?,
        weeklyQuestionLimit: Int?,
        active: Boolean
    ) {
        this.code = code
        this.name = name
        this.productType = productType
        this.priceAmount = priceAmount
        this.currency = currency
        this.tokenAmount = tokenAmount
        this.subscriptionTokenAmount = subscriptionTokenAmount
        this.billingPeriodDays = billingPeriodDays
        this.weeklyQuestionLimit = weeklyQuestionLimit
        this.active = active
    }

    val isOneTimeTokenProduct: Boolean
        get() = this.active
                && productType == PaymentProductType.ONE_TIME_TOKEN && tokenAmount != null && tokenAmount!! > 0

    val isSubscriptionPlan: Boolean
        get() = this.active
                && productType == PaymentProductType.SUBSCRIPTION && subscriptionTokenAmount != null && subscriptionTokenAmount!! > 0 && billingPeriodDays != null && billingPeriodDays!! > 0

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
