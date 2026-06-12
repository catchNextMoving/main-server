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
@Table(name = "billing_key")
public class BillingKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @Column(name = "billing_key", nullable = false, unique = true, length = 200)
    private String billingKey;

    @Column(nullable = false, length = 40)
    private String provider;

    @Column(name = "channel_key", nullable = false, length = 120)
    private String channelKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private BillingKeyStatus status;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BillingKey() {
    }

    public BillingKey(UserAccount userAccount, String billingKey, String provider, String channelKey) {
        this.userAccount = userAccount;
        this.billingKey = billingKey;
        this.provider = provider;
        this.channelKey = channelKey;
        this.status = BillingKeyStatus.ACTIVE;
        this.issuedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public String getBillingKey() {
        return billingKey;
    }

    public BillingKeyStatus getStatus() {
        return status;
    }

    public boolean isActive() {
        return status == BillingKeyStatus.ACTIVE;
    }

    public boolean belongsTo(UserAccount userAccount) {
        return userAccount != null && Objects.equals(this.userAccount.getId(), userAccount.getId());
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
