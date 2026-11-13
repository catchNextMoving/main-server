package wcwdfu.weasel.payment.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.payment.domain.BillingKey
import java.util.*

interface BillingKeyRepository : JpaRepository<BillingKey, Long> {
    fun findByBillingKey(billingKey: String?): Optional<BillingKey>
}
