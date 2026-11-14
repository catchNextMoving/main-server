package wcwdfu.weasel.user.credit.domain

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
import jakarta.persistence.PrePersist
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "user_credit_ledger")
class UserCreditLedger {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private var type: UserCreditLedgerType? = null

    @Column(nullable = false)
    private var amount: Long = 0

    @Column(name = "balance_after", nullable = false)
    private var balanceAfter: Long = 0

    @Column(name = "reference_type", length = 40)
    private var referenceType: String? = null

    @Column(name = "reference_id", length = 120)
    private var referenceId: String? = null

    @Column(name = "reason_code", length = 80)
    private var reasonCode: String? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    protected constructor()

    constructor(
        userAccount: UserAccount?,
        type: UserCreditLedgerType?,
        amount: Long,
        balanceAfter: Long,
        referenceType: String?,
        referenceId: String?,
        reasonCode: String?
    ) {
        this.userAccount = userAccount
        this.type = type
        this.amount = amount
        this.balanceAfter = balanceAfter
        this.referenceType = referenceType
        this.referenceId = referenceId
        this.reasonCode = reasonCode
    }

    @PrePersist
    fun onCreate() { this.createdAt = Instant.now() }
}
