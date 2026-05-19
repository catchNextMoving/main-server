package wcwdfu.weasel.user.identity.domain;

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
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(
    name = "user_identity_verification",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_user_identity_verification_provider_ref",
            columnNames = {"provider", "provider_ref"}
        )
    }
)
public class UserIdentityVerification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @Column(name = "jurisdiction_code", nullable = false, length = 20)
    private String jurisdictionCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_type", nullable = false, length = 30)
    private IdentityVerificationType verificationType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private IdentityVerificationStatus status;

    @Column(nullable = false, length = 40)
    private String provider;

    @Column(name = "provider_ref", nullable = false, length = 120)
    private String providerRef;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserIdentityVerification() {
    }

    public UserIdentityVerification(
        UserAccount userAccount,
        String jurisdictionCode,
        IdentityVerificationType verificationType,
        IdentityVerificationStatus status,
        String provider,
        String providerRef,
        Instant verifiedAt,
        Instant expiresAt
    ) {
        this.userAccount = userAccount;
        this.jurisdictionCode = jurisdictionCode;
        this.verificationType = verificationType;
        this.status = status;
        this.provider = provider;
        this.providerRef = providerRef;
        this.verifiedAt = verifiedAt;
        this.expiresAt = expiresAt;
    }

    public Long getId() {
        return id;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public IdentityVerificationStatus getStatus() {
        return status;
    }

    public String getProviderRef() {
        return providerRef;
    }

    public boolean belongsTo(UserAccount userAccount) {
        return userAccount != null && Objects.equals(this.userAccount.getId(), userAccount.getId());
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && expiresAt.isBefore(now);
    }

    public void markVerified(Instant verifiedAt) {
        this.status = IdentityVerificationStatus.VERIFIED;
        this.verifiedAt = verifiedAt;
    }

    public void markFailed() {
        this.status = IdentityVerificationStatus.FAILED;
    }

    public void markExpired() {
        this.status = IdentityVerificationStatus.EXPIRED;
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
