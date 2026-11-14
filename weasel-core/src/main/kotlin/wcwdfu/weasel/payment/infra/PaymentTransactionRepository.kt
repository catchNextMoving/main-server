package wcwdfu.weasel.payment.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.payment.domain.PaymentTransaction
import java.util.*

interface PaymentTransactionRepository : JpaRepository<PaymentTransaction, Long> {
    fun findByPaymentId(paymentId: String?): Optional<PaymentTransaction>
}
