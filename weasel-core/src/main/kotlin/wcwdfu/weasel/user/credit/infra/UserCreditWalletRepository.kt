package wcwdfu.weasel.user.credit.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import java.util.*

interface UserCreditWalletRepository : JpaRepository<UserCreditWallet, Long> {
    fun findByUserAccountId(userId: Long?): Optional<UserCreditWallet>
}
