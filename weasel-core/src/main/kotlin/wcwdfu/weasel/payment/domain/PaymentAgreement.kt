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
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "payment_agreement")
class PaymentAgreement {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_transaction_id", nullable = false, unique = true)
    private var paymentTransaction: PaymentTransaction? = null

    @Enumerated(EnumType.STRING)
    @Column(name = "agreement_type", nullable = false, length = 40)
    private var agreementType: PaymentAgreementType? = null

    @Column(name = "terms_version", nullable = false, length = 40)
    private var termsVersion: String? = null

    @Column(name = "token_expiration_agreed", nullable = false)
    private var tokenExpirationAgreed = false

    @Column(name = "refund_policy_agreed", nullable = false)
    private var refundPolicyAgreed = false

    @Column(name = "immediate_supply_agreed", nullable = false)
    private var immediateSupplyAgreed = false

    @Column(name = "agreed_at", nullable = false, updatable = false)
    private var agreedAt: Instant? = null

    protected constructor()

    constructor(
        userAccount: UserAccount?,
        paymentTransaction: PaymentTransaction?,
        agreementType: PaymentAgreementType?,
        termsVersion: String?,
        tokenExpirationAgreed: Boolean,
        refundPolicyAgreed: Boolean,
        immediateSupplyAgreed: Boolean
    ) {
        this.userAccount = userAccount
        this.paymentTransaction = paymentTransaction
        this.agreementType = agreementType
        this.termsVersion = termsVersion
        this.tokenExpirationAgreed = tokenExpirationAgreed
        this.refundPolicyAgreed = refundPolicyAgreed
        this.immediateSupplyAgreed = immediateSupplyAgreed
    }

    @PrePersist
    fun onCreate() { this.agreedAt = Instant.now() }
}
