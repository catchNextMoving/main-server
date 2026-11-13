package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.HexFormat
import org.springframework.web.client.HttpClientErrorException.NotFound
import wcwdfu.weasel.payment.infra.PaymentWebhookEventRepository
import wcwdfu.weasel.payment.infra.PortOneJson
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.StandardWebhookVerifier

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse
import wcwdfu.weasel.payment.domain.PaymentWebhookEvent
import wcwdfu.weasel.payment.infra.*
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.*
import java.util.function.Consumer
import java.util.function.Supplier

@Service
class PortOneWebhookService(
    private val objectMapper: ObjectMapper,
    private val webhookEventRepository: PaymentWebhookEventRepository,
    private val portOnePaymentClient: PortOnePaymentClient,
    private val paymentWebhookDispatchService: PaymentWebhookDispatchService,
    private val webhookVerifier: StandardWebhookVerifier,
    private val transactionTemplate: TransactionTemplate
) {
    fun handle(rawPayload: String?, headers: HttpHeaders?): PortOneWebhookResponse {
        require(!(rawPayload == null || rawPayload.isJavaBlank())) { "PortOne webhook payload is required." }

        val verifiedWebhook = webhookVerifier.verify(rawPayload, headers!!)
        val parsed = parse(rawPayload, verifiedWebhook.webhookId)
        log.info(
            "PortOne webhook received: eventId={}, eventType={}, paymentId={}",
            parsed.eventId,
            parsed.eventType,
            parsed.paymentId
        )
        val registered = transactionTemplate.execute<Boolean?>(TransactionCallback { status: TransactionStatus ->
            registerEvent(
                parsed,
                rawPayload
            )
        })
        if (false == registered) {
            log.info("PortOne webhook ignored as duplicate: eventId={}", parsed.eventId)
            return PortOneWebhookResponse(true, true, false, parsed.eventId, parsed.paymentId)
        }

        if (parsed.paymentId == null || parsed.paymentId.isJavaBlank()) {
            markProcessed(parsed.eventId)
            log.info("PortOne webhook processed without payment lookup: eventId={}", parsed.eventId)
            return PortOneWebhookResponse(true, false, true, parsed.eventId, null)
        }

        if (!PROCESSABLE_EVENT_TYPES.contains(parsed.eventType)) {
            markProcessed(parsed.eventId)
            log.info(
                "PortOne webhook ignored for non-processable event type: eventId={}, eventType={}, paymentId={}",
                parsed.eventId,
                parsed.eventType,
                parsed.paymentId
            )
            return PortOneWebhookResponse(true, false, false, parsed.eventId, parsed.paymentId)
        }

        val payment: PortOnePayment?
        try { payment = portOnePaymentClient.getPayment(parsed.paymentId) } catch (exception: HttpClientErrorException.NotFound) {
            markProcessed(parsed.eventId)
            log.warn(
                "PortOne webhook ignored because payment was not found: eventId={}, paymentId={}",
                parsed.eventId,
                parsed.paymentId
            )
            return PortOneWebhookResponse(true, false, false, parsed.eventId, parsed.paymentId)
        }

        paymentWebhookDispatchService.confirmPreparedPayment(parsed.paymentId, payment)
        markProcessed(parsed.eventId)
        log.info("PortOne webhook processed: eventId={}, paymentId={}", parsed.eventId, parsed.paymentId)

        return PortOneWebhookResponse(true, false, true, parsed.eventId, parsed.paymentId)
    }

    private fun registerEvent(parsed: ParsedWebhook, rawPayload: String?): Boolean {
        if (webhookEventRepository.findByEventId(parsed.eventId).isPresent()) return false
        webhookEventRepository.save<PaymentWebhookEvent>(
            PaymentWebhookEvent(
                parsed.eventId,
                parsed.eventType,
                parsed.paymentId,
                rawPayload
            )
        )
        return true
    }

    private fun markProcessed(eventId: String?) {
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            val event = webhookEventRepository.findByEventId(eventId)
                .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Payment webhook event not found: " + eventId) })
            event.markProcessed()
        })
    }

    private fun parse(rawPayload: String, verifiedWebhookId: String?): ParsedWebhook {
        try {
            val root = objectMapper.readTree(rawPayload)
            var eventId = verifiedWebhookId
            if (eventId == null || eventId.isJavaBlank()) {
                eventId = PortOneJson.firstText(root, "webhookId", "eventId", "id")
            }
            if (eventId == null || eventId.isJavaBlank()) eventId = "sha256:" + sha256(rawPayload)
            val eventType = PortOneJson.firstText(root, "type", "eventType")
            val paymentId = PortOneJson.textValue(root, "paymentId", null)
            return ParsedWebhook(eventId, eventType, paymentId)
        } catch (exception: Exception) {
            throw IllegalArgumentException("Invalid PortOne webhook payload.", exception)
        }
    }

    @kotlin.Throws(Exception::class)
    private fun sha256(value: String): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        return HexFormat.of().formatHex(digest.digest(value.toByteArray(StandardCharsets.UTF_8)))
    }

    @kotlin.jvm.JvmRecord
    private data class ParsedWebhook(
        val eventId: String?,
        val eventType: String?,
        val paymentId: String?
    )

    companion object {
        private val log: Logger = LoggerFactory.getLogger(PortOneWebhookService::class.java)
        private val PROCESSABLE_EVENT_TYPES: MutableSet<String> = mutableSetOf<String>(
            "Transaction.Paid",
            "Transaction.Cancelled",
            "Transaction.PartialCancelled"
        )
    }
}
