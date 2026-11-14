package wcwdfu.weasel.payment.infra

import wcwdfu.weasel.common.text.isJavaBlank

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriBuilder
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.PaymentCustomer
import java.time.Instant
import java.util.function.Function

@Component
class PortOnePaymentClient(private val properties: PortOnePaymentProperties) {
    private val restClient: RestClient

    init {
        this.restClient = RestClient.builder()
            .baseUrl(BASE_URL)
            .defaultHeader(HttpHeaders.CONTENT_TYPE, "application/json")
            .build()
    }

    fun getPayment(paymentId: String): PortOnePayment {
        properties.validateReady()
        val payment: PortOnePaymentResponse? = restClient.get()
            .uri(Function { uriBuilder: UriBuilder ->
                uriBuilder
                    .path("/payments/")
                    .pathSegment(paymentId)
                    .queryParam("storeId", properties.storeId())
                    .build()
            }
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .body<PortOnePaymentResponse>(PortOnePaymentResponse::class.java)

        return toPayment(paymentId, payment)
    }

    fun cancelPayment(paymentId: String, reason: String?, currentCancellableAmount: Long): PortOnePaymentCancellation {
        properties.validateReady()
        val body: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        body.put("storeId", properties.storeId())
        body.put("reason", reason)
        body.put("currentCancellableAmount", currentCancellableAmount)

        val response: CancelPaymentResponse? = restClient.post()
            .uri(Function { uriBuilder: UriBuilder ->
                uriBuilder
                    .path("/payments/")
                    .pathSegment(paymentId)
                    .path("/cancel")
                    .build()
            }
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body<CancelPaymentResponse>(CancelPaymentResponse::class.java)

        val cancellation = requireCancellation(response)
        return PortOnePaymentCancellation(
            firstNonBlank(cancellation.id, cancellation.cancellationId, cancellation.pgCancellationId),
            required(cancellation.status, "PortOne cancellation response does not contain status."),
            firstNonNull<Instant?>(cancellation.cancelledAt, cancellation.canceledAt),
            cancellation.failureReason
        )
    }

    fun payWithBillingKey(
        paymentId: String,
        billingKey: String?,
        orderName: String?,
        customer: PaymentCustomer,
        amount: Long,
        currency: String?
    ): PortOnePayment {
        properties.validateReady()
        val body: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        body.put("billingKey", billingKey)
        body.put("orderName", orderName)
        body.put("customer", customerPayload(customer))
        body.put("amount", java.util.Map.of<String, Long>("total", amount))
        body.put("currency", currency)

        val response: PayWithBillingKeyResponse? = restClient.post()
            .uri(Function { uriBuilder: UriBuilder ->
                uriBuilder
                    .path("/payments/")
                    .pathSegment(paymentId)
                    .path("/billing-key")
                    .build()
            }
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body<PayWithBillingKeyResponse>(PayWithBillingKeyResponse::class.java)

        return toPayment(paymentId, requirePayment(response))
    }

    fun scheduleBillingKeyPayment(
        paymentId: String,
        billingKey: String?,
        orderName: String?,
        customer: PaymentCustomer,
        amount: Long,
        currency: String?,
        timeToPay: Instant
    ): PortOneScheduledPayment {
        properties.validateReady()
        val payment: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        payment.put("billingKey", billingKey)
        payment.put("orderName", orderName)
        payment.put("customer", customerPayload(customer))
        payment.put("amount", java.util.Map.of<String, Long>("total", amount))
        payment.put("currency", currency)

        val body: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        body.put("payment", payment)
        body.put("timeToPay", timeToPay.toString())

        restClient.post()
            .uri(Function { uriBuilder: UriBuilder ->
                uriBuilder
                    .path("/payments/")
                    .pathSegment(paymentId)
                    .path("/schedule")
                    .build()
            }
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .toBodilessEntity()

        return PortOneScheduledPayment(paymentId, timeToPay)
    }

    fun cancelScheduledPayment(paymentId: String) {
        properties.validateReady()
        restClient.delete()
            .uri(Function { uriBuilder: UriBuilder ->
                uriBuilder
                    .path("/payments/")
                    .pathSegment(paymentId)
                    .path("/schedule")
                    .build()
            }
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .toBodilessEntity()
    }

    private fun customerPayload(customer: PaymentCustomer): MutableMap<String, Any?> {
        val payload: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        payload.put("id", customer.id)
        payload.put("name", java.util.Map.of<String, String>("full", customer.fullName))
        payload.put("phoneNumber", customer.phoneNumber)
        payload.put("email", customer.email)
        return payload
    }

    private fun toPayment(paymentId: String?, payment: PortOnePaymentResponse?): PortOnePayment {
        checkNotNull(payment) { "PortOne payment response is empty." }
        val cancellation = latestSucceededCancellation(payment)
        return PortOnePayment(
            firstNonBlank(payment.id, payment.paymentId, paymentId),
            required(payment.status, "PortOne payment response does not contain status."),
            amountValue(payment),
            firstNonBlank(payment.currency, "KRW"),
            payment.paidAt,
            cancellationId(cancellation),
            cancellationInstant(cancellation)
        )
    }

    private fun amountValue(payment: PortOnePaymentResponse): Long {
        if (payment.totalAmount != null) return payment.totalAmount
        if (payment.amount != null) {
            if (payment.amount.total != null) return payment.amount.total
            if (payment.amount.paid != null) return payment.amount.paid
        }
        throw IllegalStateException("PortOne payment response does not contain payment amount.")
    }

    private fun requirePayment(response: PayWithBillingKeyResponse?): PortOnePaymentResponse {
        check(!(response == null || response.payment == null)) { "PortOne billing payment response does not contain payment." }
        return response.payment
    }

    private fun requireCancellation(response: CancelPaymentResponse?): PortOnePaymentCancellationResponse {
        check(!(response == null || response.cancellation == null)) { "PortOne cancellation response does not contain cancellation." }
        return response.cancellation
    }

    private fun required(value: String?, message: String?): String {
        check(!(value == null || value.isJavaBlank())) { message ?: "Required value is missing." }
        return value
    }

    private fun firstNonBlank(vararg values: String?): String? {
        for (value in values) {
            if (value != null && !value.isJavaBlank()) return value
        }
        return null
    }

    @SafeVarargs
    private fun <T> firstNonNull(vararg values: T?): T? {
        for (value in values) {
            if (value != null) return value
        }
        return null
    }

    private fun cancellationId(cancellation: PortOnePaymentCancellationResponse?): String? {
        if (cancellation == null) return null
        return firstNonBlank(cancellation.id, cancellation.cancellationId, cancellation.pgCancellationId)
    }

    private fun cancellationInstant(cancellation: PortOnePaymentCancellationResponse?): Instant? {
        if (cancellation == null) return null
        return firstNonNull<Instant?>(cancellation.cancelledAt, cancellation.canceledAt)
    }

    private fun latestSucceededCancellation(payment: PortOnePaymentResponse): PortOnePaymentCancellationResponse? {
        if (payment.cancellations != null) {
            var latest: PortOnePaymentCancellationResponse? = null
            for (cancellation in payment.cancellations) {
                if (cancellation != null && "SUCCEEDED" == cancellation.status) latest = cancellation
            }
            return latest
        }
        val cancellation = payment.cancellation
        if (cancellation != null && "SUCCEEDED" == cancellation.status) return cancellation
        return null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @kotlin.jvm.JvmRecord
    private data class PortOnePaymentResponse(
        val id: String?,
        val paymentId: String?,
        val status: String?,
        val totalAmount: Long?,
        val amount: PortOnePaymentAmountResponse?,
        val currency: String?,
        val paidAt: Instant?,
        val cancellations: MutableList<PortOnePaymentCancellationResponse?>?,
        val cancellation: PortOnePaymentCancellationResponse?
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    @kotlin.jvm.JvmRecord
    private data class PortOnePaymentAmountResponse(
        val total: Long?,
        val paid: Long?
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    @kotlin.jvm.JvmRecord
    private data class PayWithBillingKeyResponse(
        val payment: PortOnePaymentResponse?
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    @kotlin.jvm.JvmRecord
    private data class CancelPaymentResponse(
        val cancellation: PortOnePaymentCancellationResponse?
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    @kotlin.jvm.JvmRecord
    private data class PortOnePaymentCancellationResponse(
        val id: String?,
        val cancellationId: String?,
        val pgCancellationId: String?,
        val status: String?,
        val cancelledAt: Instant?,
        val canceledAt: Instant?,
        val failureReason: String?
    )

    companion object { private const val BASE_URL = "https://api.portone.io" }
}
