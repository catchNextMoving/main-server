package wcwdfu.weasel.user.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
@Table(name = "identity_verification_detail_kr")
public class IdentityVerificationDetailKr {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "verification_id", nullable = false, unique = true)
    private UserIdentityVerification verification;

    @Column(name = "phone_e164", nullable = false, length = 20)
    private String phoneE164;

    @Column(name = "phone_hash", nullable = false, length = 128)
    private String phoneHash;

    @Column(name = "ci_hash", nullable = false, unique = true, length = 128)
    private String ciHash;

    @Column(name = "di_hash", length = 128)
    private String diHash;

    @Column(length = 40)
    private String carrier;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected IdentityVerificationDetailKr() {
    }

    public IdentityVerificationDetailKr(
        UserIdentityVerification verification,
        String phoneE164,
        String phoneHash,
        String ciHash,
        String diHash,
        String carrier
    ) {
        this.verification = verification;
        this.phoneE164 = phoneE164;
        this.phoneHash = phoneHash;
        this.ciHash = ciHash;
        this.diHash = diHash;
        this.carrier = carrier;
    }

    public UserIdentityVerification getVerification() {
        return verification;
    }

    public String getCiHash() {
        return ciHash;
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
