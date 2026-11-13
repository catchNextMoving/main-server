package wcwdfu.weasel.user.credit.lot.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot
import java.util.*

interface UserCreditLotRepository : JpaRepository<UserCreditLot, Long> {
    fun findByPaymentTransactionPaymentId(paymentId: String?): Optional<UserCreditLot>
}
