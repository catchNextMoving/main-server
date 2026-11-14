package wcwdfu.weasel.payment.infra

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.payment.domain.PaymentAgreement

interface PaymentAgreementRepository : JpaRepository<PaymentAgreement, Long>
