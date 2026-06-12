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
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "payment_agreement")
public class PaymentAgreement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_transaction_id", nullable = false, unique = true)
    private PaymentTransaction paymentTransaction;

    @Enumerated(EnumType.STRING)
    @Column(name = "agreement_type", nullable = false, length = 40)
    private PaymentAgreementType agreementType;

    @Column(name = "terms_version", nullable = false, length = 40)
    private String termsVersion;

    @Column(name = "token_expiration_agreed", nullable = false)
    private boolean tokenExpirationAgreed;

    @Column(name = "refund_policy_agreed", nullable = false)
    private boolean refundPolicyAgreed;

    @Column(name = "immediate_supply_agreed", nullable = false)
    private boolean immediateSupplyAgreed;

    @Column(name = "agreed_at", nullable = false, updatable = false)
    private Instant agreedAt;

    protected PaymentAgreement() {
    }

    public PaymentAgreement(
        UserAccount userAccount,
        PaymentTransaction paymentTransaction,
        PaymentAgreementType agreementType,
        String termsVersion,
        boolean tokenExpirationAgreed,
        boolean refundPolicyAgreed,
        boolean immediateSupplyAgreed
    ) {
        this.userAccount = userAccount;
        this.paymentTransaction = paymentTransaction;
        this.agreementType = agreementType;
        this.termsVersion = termsVersion;
        this.tokenExpirationAgreed = tokenExpirationAgreed;
        this.refundPolicyAgreed = refundPolicyAgreed;
        this.immediateSupplyAgreed = immediateSupplyAgreed;
    }

    @PrePersist
    void onCreate() {
        this.agreedAt = Instant.now();
    }
}
