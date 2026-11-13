package wcwdfu.weasel.payment.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.payment.domain.PaymentProduct
import java.util.*

interface PaymentProductRepository : JpaRepository<PaymentProduct, Long> {
    fun findByCode(code: String?): Optional<PaymentProduct>
}
