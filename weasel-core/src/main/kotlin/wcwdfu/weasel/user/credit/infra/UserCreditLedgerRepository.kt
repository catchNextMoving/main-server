package wcwdfu.weasel.user.credit.infra

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.user.credit.domain.UserCreditLedger

interface UserCreditLedgerRepository : JpaRepository<UserCreditLedger, Long> {
    fun findByUserAccountIdOrderByCreatedAtDesc(userId: Long?): MutableList<UserCreditLedger>
}
