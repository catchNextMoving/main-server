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
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "payment_refund")
public class PaymentRefund {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_transaction_id", nullable = false, unique = true)
    private PaymentTransaction paymentTransaction;

    @Column(name = "cancellation_id", unique = true, length = 160)
    private String cancellationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private PaymentRefundStatus status;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "succeeded_at")
    private Instant succeededAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentRefund() {
    }

    public PaymentRefund(PaymentTransaction paymentTransaction, String reason) {
        this.paymentTransaction = paymentTransaction;
        this.status = PaymentRefundStatus.REQUESTED;
        this.reason = reason;
        this.amount = paymentTransaction.getAmount();
        this.currency = paymentTransaction.getCurrency();
        this.requestedAt = Instant.now();
    }

    public PaymentRefundStatus getStatus() {
        return status;
    }

    public String getCancellationId() {
        return cancellationId;
    }

    public long getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void markSucceeded(String cancellationId, Instant succeededAt) {
        this.cancellationId = cancellationId;
        this.status = PaymentRefundStatus.SUCCEEDED;
        this.succeededAt = succeededAt == null ? Instant.now() : succeededAt;
        this.failureReason = null;
    }

    public void markFailed(String cancellationId, String failureReason) {
        this.cancellationId = cancellationId;
        this.status = PaymentRefundStatus.FAILED;
        this.failedAt = Instant.now();
        this.failureReason = failureReason;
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
