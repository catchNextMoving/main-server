package wcwdfu.weasel.payment.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.payment.domain.PaymentWebhookEvent
import java.util.*

interface PaymentWebhookEventRepository : JpaRepository<PaymentWebhookEvent, Long> {
    fun findByEventId(eventId: String?): Optional<PaymentWebhookEvent>
}
