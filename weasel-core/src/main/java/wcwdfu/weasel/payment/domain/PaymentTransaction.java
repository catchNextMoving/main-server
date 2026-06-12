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
@Table(name = "payment_transaction")
public class PaymentTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private PaymentProduct product;

    @Column(name = "payment_id", nullable = false, unique = true, length = 120)
    private String paymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 30)
    private PaymentTransactionType transactionType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private PaymentTransactionStatus status;

    @Column(nullable = false, length = 40)
    private String provider;

    @Column(name = "channel_key", nullable = false, length = 120)
    private String channelKey;

    @Column(name = "order_name", nullable = false, length = 180)
    private String orderName;

    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "canceled_at")
    private Instant canceledAt;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentTransaction() {
    }

    public PaymentTransaction(
        UserAccount userAccount,
        PaymentProduct product,
        String paymentId,
        PaymentTransactionType transactionType,
        String provider,
        String channelKey,
        String orderName
    ) {
        this(
            userAccount,
            product,
            paymentId,
            transactionType,
            provider,
            channelKey,
            orderName,
            product.getPriceAmount(),
            product.getCurrency()
        );
    }

    public PaymentTransaction(
        UserAccount userAccount,
        PaymentProduct product,
        String paymentId,
        PaymentTransactionType transactionType,
        String provider,
        String channelKey,
        String orderName,
        long amount,
        String currency
    ) {
        this.userAccount = userAccount;
        this.product = product;
        this.paymentId = paymentId;
        this.transactionType = transactionType;
        this.status = PaymentTransactionStatus.READY;
        this.provider = provider;
        this.channelKey = channelKey;
        this.orderName = orderName;
        this.amount = amount;
        this.currency = currency;
    }

    public Long getId() {
        return id;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public PaymentProduct getProduct() {
        return product;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public PaymentTransactionStatus getStatus() {
        return status;
    }

    public PaymentTransactionType getTransactionType() {
        return transactionType;
    }

    public String getOrderName() {
        return orderName;
    }

    public long getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public boolean belongsTo(UserAccount userAccount) {
        return userAccount != null && Objects.equals(this.userAccount.getId(), userAccount.getId());
    }

    public boolean isPaid() {
        return status == PaymentTransactionStatus.PAID;
    }

    public void markPaid(Instant paidAt) {
        this.status = PaymentTransactionStatus.PAID;
        this.paidAt = paidAt == null ? Instant.now() : paidAt;
        this.failureReason = null;
    }

    public void markFailed(String reason) {
        this.status = PaymentTransactionStatus.FAILED;
        this.failedAt = Instant.now();
        this.failureReason = reason;
    }

    public void markCanceled(String reason) {
        this.status = PaymentTransactionStatus.CANCELED;
        this.canceledAt = Instant.now();
        this.failureReason = reason;
    }

    public void markRefunded(Instant refundedAt) {
        this.status = PaymentTransactionStatus.REFUNDED;
        this.canceledAt = refundedAt == null ? Instant.now() : refundedAt;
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
