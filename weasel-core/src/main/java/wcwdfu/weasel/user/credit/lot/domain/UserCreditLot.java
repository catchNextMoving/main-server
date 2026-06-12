package wcwdfu.weasel.user.credit.lot.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.payment.domain.PaymentTransaction;

@Entity
@Table(name = "user_credit_lot")
public class UserCreditLot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_transaction_id", nullable = false, unique = true)
    private PaymentTransaction paymentTransaction;

    @Column(name = "original_amount", nullable = false)
    private long originalAmount;

    @Column(name = "remaining_amount", nullable = false)
    private long remainingAmount;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserCreditLot() {
    }

    public UserCreditLot(
        UserAccount userAccount,
        PaymentTransaction paymentTransaction,
        long originalAmount,
        Instant expiresAt
    ) {
        if (originalAmount <= 0) {
            throw new IllegalArgumentException("Credit lot amount must be positive.");
        }
        this.userAccount = userAccount;
        this.paymentTransaction = paymentTransaction;
        this.originalAmount = originalAmount;
        this.remainingAmount = originalAmount;
        this.expiresAt = expiresAt;
    }

    public long getOriginalAmount() {
        return originalAmount;
    }

    public long getRemainingAmount() {
        return remainingAmount;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean isUnused() {
        return originalAmount == remainingAmount;
    }

    public void markRefunded() {
        if (!isUnused()) {
            throw new IllegalStateException("Only unused credit lot can be refunded.");
        }
        this.remainingAmount = 0L;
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
