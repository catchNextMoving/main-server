package wcwdfu.weasel.payment.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Lob
import jakarta.persistence.PrePersist
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "payment_webhook_event")
class PaymentWebhookEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @Column(name = "event_id", nullable = false, unique = true, length = 160)
    var eventId: String? = null
        protected set

    @Column(name = "event_type", length = 120)
    private var eventType: String? = null

    @Column(name = "payment_id", length = 120)
    var paymentId: String? = null
        protected set

    @Lob
    @Column(name = "raw_payload", nullable = false, columnDefinition = "text")
    private var rawPayload: String? = null

    @Column(nullable = false)
    var processed: Boolean = false
        protected set

    @Column(name = "received_at", nullable = false, updatable = false)
    private var receivedAt: Instant? = null

    @Column(name = "processed_at")
    private var processedAt: Instant? = null

    protected constructor()

    constructor(eventId: String?, eventType: String?, paymentId: String?, rawPayload: String?) {
        this.eventId = eventId
        this.eventType = eventType
        this.paymentId = paymentId
        this.rawPayload = rawPayload
        this.processed = false
    }

    fun markProcessed() {
        this.processed = true
        this.processedAt = Instant.now()
    }

    @PrePersist
    fun onCreate() { this.receivedAt = Instant.now() }
}
