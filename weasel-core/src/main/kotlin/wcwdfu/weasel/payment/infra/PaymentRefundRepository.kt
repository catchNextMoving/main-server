package wcwdfu.weasel.payment.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.payment.domain.PaymentRefund
import java.util.*

interface PaymentRefundRepository : JpaRepository<PaymentRefund, Long> {
    fun findByPaymentTransactionPaymentId(paymentId: String?): Optional<PaymentRefund>

    fun existsByPaymentTransactionPaymentId(paymentId: String?): Boolean
}
