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
import jakarta.persistence.OneToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "payment_refund")
class PaymentRefund {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_transaction_id", nullable = false, unique = true)
    private var paymentTransaction: PaymentTransaction? = null

    @Column(name = "cancellation_id", unique = true, length = 160)
    var cancellationId: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: PaymentRefundStatus? = null
        protected set

    @Column(nullable = false, length = 500)
    private var reason: String? = null

    @Column(nullable = false)
    var amount: Long = 0
        protected set

    @Column(nullable = false, length = 3)
    var currency: String? = null
        protected set

    @Column(name = "requested_at", nullable = false)
    private var requestedAt: Instant? = null

    @Column(name = "succeeded_at")
    private var succeededAt: Instant? = null

    @Column(name = "failed_at")
    private var failedAt: Instant? = null

    @Column(name = "failure_reason", length = 500)
    private var failureReason: String? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(paymentTransaction: PaymentTransaction, reason: String?) {
        this.paymentTransaction = paymentTransaction
        this.status = PaymentRefundStatus.REQUESTED
        this.reason = reason
        this.amount = paymentTransaction.amount
        this.currency = paymentTransaction.currency
        this.requestedAt = Instant.now()
    }

    fun markSucceeded(cancellationId: String?, succeededAt: Instant?) {
        this.cancellationId = cancellationId
        this.status = PaymentRefundStatus.SUCCEEDED
        this.succeededAt = if (succeededAt == null) Instant.now() else succeededAt
        this.failureReason = null
    }

    fun markFailed(cancellationId: String?, failureReason: String?) {
        this.cancellationId = cancellationId
        this.status = PaymentRefundStatus.FAILED
        this.failedAt = Instant.now()
        this.failureReason = failureReason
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
