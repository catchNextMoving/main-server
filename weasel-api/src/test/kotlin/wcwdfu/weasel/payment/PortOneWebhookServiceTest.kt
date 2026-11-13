package wcwdfu.weasel.payment

import java.util.Base64
import java.util.Optional
import org.springframework.web.client.HttpClientErrorException.NotFound

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.stubbing.Answer
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.payment.config.PortOneWebhookProperties
import wcwdfu.weasel.payment.domain.PaymentWebhookEvent
import wcwdfu.weasel.payment.infra.PaymentWebhookEventRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.StandardWebhookVerifier
import wcwdfu.weasel.payment.service.PaymentWebhookDispatchService
import wcwdfu.weasel.payment.service.PortOneWebhookService
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.*
import java.util.function.Consumer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@ExtendWith(MockitoExtension::class)
class PortOneWebhookServiceTest {
    @Mock
    private lateinit var webhookEventRepository: PaymentWebhookEventRepository

    @Mock
    private lateinit var portOnePaymentClient: PortOnePaymentClient

    @Mock
    private lateinit var paymentWebhookDispatchService: PaymentWebhookDispatchService

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun handleIgnoresDuplicateWebhookEvent() {
        val service = service()
        val existing = PaymentWebhookEvent("webhook-1", "Transaction.Paid", "payment-1", "{}")
        org.mockito.kotlin.whenever(webhookEventRepository.findByEventId("webhook-1")).thenReturn(
            Optional.of<PaymentWebhookEvent>(existing)
        )
        executeTransactions()
        val payload: String = """{
  "type": "Transaction.Paid",
  "data": {
    "paymentId": "payment-1"
  }
}"""

        val response = service.handle(payload, headers("webhook-1", payload))

        Assertions.assertThat(response.received).isTrue()
        Assertions.assertThat(response.duplicate).isTrue()
        Assertions.assertThat(response.processed).isFalse()
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient, Mockito.never())
            .getPayment(org.mockito.kotlin.anyOrNull<String>())
        Mockito.verify<PaymentWebhookDispatchService>(paymentWebhookDispatchService, Mockito.never())
            .confirmPreparedPayment(org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<PortOnePayment>())
    }

    @Test
    fun handleRefetchesPaymentAndAppliesPreparedTransaction() {
        val service = service()
        val event = PaymentWebhookEvent("webhook-1", "Transaction.Paid", "payment-1", "{}")
        val payment = PortOnePayment(
            "payment-1",
            "PAID",
            4900L,
            "KRW",
            Instant.parse("2026-06-09T00:00:00Z"),
            null,
            null
        )
        org.mockito.kotlin.whenever(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty<PaymentWebhookEvent>(), Optional.of<PaymentWebhookEvent>(event))
        org.mockito.kotlin.whenever(
            webhookEventRepository.save<PaymentWebhookEvent>(
                org.mockito.kotlin.any<PaymentWebhookEvent>()
            )
        ).thenReturn(event)
        org.mockito.kotlin.whenever(portOnePaymentClient.getPayment("payment-1")).thenReturn(payment)
        executeTransactions()
        val payload: String = """{
  "type": "Transaction.Paid",
  "data": {
    "paymentId": "payment-1"
  }
}"""

        val response = service.handle(payload, headers("webhook-1", payload))

        Assertions.assertThat(response.received).isTrue()
        Assertions.assertThat(response.duplicate).isFalse()
        Assertions.assertThat(response.processed).isTrue()
        Assertions.assertThat(response.paymentId).isEqualTo("payment-1")
        Assertions.assertThat(event.processed).isTrue()
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).getPayment("payment-1")
        Mockito.verify<PaymentWebhookDispatchService>(paymentWebhookDispatchService)
            .confirmPreparedPayment("payment-1", payment)
    }

    @Test
    fun handleIgnoresWebhookWhenPortOnePaymentIsNotFound() {
        val service = service()
        val event = PaymentWebhookEvent("webhook-1", "Transaction.Paid", "payment-1", "{}")
        org.mockito.kotlin.whenever(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty<PaymentWebhookEvent>(), Optional.of<PaymentWebhookEvent>(event))
        org.mockito.kotlin.whenever(
            webhookEventRepository.save<PaymentWebhookEvent>(
                org.mockito.kotlin.any<PaymentWebhookEvent>()
            )
        ).thenReturn(event)
        org.mockito.kotlin.whenever(portOnePaymentClient.getPayment("payment-1")).thenThrow(
            HttpClientErrorException.NotFound.create(
                HttpStatus.NOT_FOUND,
                "Not Found",
                HttpHeaders.EMPTY,
                ByteArray(0),
                StandardCharsets.UTF_8
            )
        )
        executeTransactions()
        val payload: String = """{
  "type": "Transaction.Paid",
  "data": {
    "paymentId": "payment-1"
  }
}"""

        val response = service.handle(payload, headers("webhook-1", payload))

        Assertions.assertThat(response.received).isTrue()
        Assertions.assertThat(response.duplicate).isFalse()
        Assertions.assertThat(response.processed).isFalse()
        Assertions.assertThat(response.paymentId).isEqualTo("payment-1")
        Assertions.assertThat(event.processed).isTrue()
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).getPayment("payment-1")
        Mockito.verify<PaymentWebhookDispatchService>(paymentWebhookDispatchService, Mockito.never())
            .confirmPreparedPayment(org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<PortOnePayment>())
    }

    @Test
    fun handleIgnoresNonProcessablePaymentWebhook() {
        val service = service()
        val event = PaymentWebhookEvent("webhook-1", "Transaction.Ready", "payment-1", "{}")
        org.mockito.kotlin.whenever(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty<PaymentWebhookEvent>(), Optional.of<PaymentWebhookEvent>(event))
        org.mockito.kotlin.whenever(
            webhookEventRepository.save<PaymentWebhookEvent>(
                org.mockito.kotlin.any<PaymentWebhookEvent>()
            )
        ).thenReturn(event)
        executeTransactions()
        val payload: String = """{
  "type": "Transaction.Ready",
  "data": {
    "paymentId": "payment-1"
  }
}"""

        val response = service.handle(payload, headers("webhook-1", payload))

        Assertions.assertThat(response.received).isTrue()
        Assertions.assertThat(response.duplicate).isFalse()
        Assertions.assertThat(response.processed).isFalse()
        Assertions.assertThat(response.paymentId).isEqualTo("payment-1")
        Assertions.assertThat(event.processed).isTrue()
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient, Mockito.never())
            .getPayment(org.mockito.kotlin.anyOrNull<String>())
        Mockito.verify<PaymentWebhookDispatchService>(paymentWebhookDispatchService, Mockito.never())
            .confirmPreparedPayment(org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<PortOnePayment>())
    }

    @Test
    fun handleStoresAndProcessesNonPaymentWebhookWithoutPortOneLookup() {
        val service = service()
        val event = PaymentWebhookEvent("webhook-1", "Store.Updated", null, "{}")
        org.mockito.kotlin.whenever(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty<PaymentWebhookEvent>(), Optional.of<PaymentWebhookEvent>(event))
        org.mockito.kotlin.whenever(
            webhookEventRepository.save<PaymentWebhookEvent>(
                org.mockito.kotlin.any<PaymentWebhookEvent>()
            )
        ).thenReturn(event)
        executeTransactions()
        val payload: String = """{
  "type": "Store.Updated",
  "data": {}
}"""

        val response = service.handle(payload, headers("webhook-1", payload))

        Assertions.assertThat(response.received).isTrue()
        Assertions.assertThat(response.processed).isTrue()
        Assertions.assertThat(response.paymentId).isNull()
        Assertions.assertThat(event.processed).isTrue()
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient, Mockito.never())
            .getPayment(org.mockito.kotlin.anyOrNull<String>())
        Mockito.verify<PaymentWebhookDispatchService>(paymentWebhookDispatchService, Mockito.never())
            .confirmPreparedPayment(org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<PortOnePayment>())
    }

    private fun service(): PortOneWebhookService {
        return PortOneWebhookService(
            ObjectMapper(),
            webhookEventRepository,
            portOnePaymentClient,
            paymentWebhookDispatchService,
            StandardWebhookVerifier(PortOneWebhookProperties(WEBHOOK_SECRET)),
            transactionTemplate
        )
    }

    private fun headers(webhookId: String?, payload: String?): HttpHeaders {
        val timestamp = Instant.now().getEpochSecond().toString()
        val headers = HttpHeaders()
        headers.add("webhook-id", webhookId)
        headers.add("webhook-timestamp", timestamp)
        headers.add("webhook-signature", "v1," + signature(webhookId, timestamp, payload))
        return headers
    }

    private fun signature(webhookId: String?, timestamp: String?, payload: String?): String {
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec("test-webhook-secret".toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
            val signedContent = webhookId + "." + timestamp + "." + payload
            return Base64.getEncoder().encodeToString(mac.doFinal(signedContent.toByteArray(StandardCharsets.UTF_8)))
        } catch (exception: Exception) {
            throw IllegalStateException(exception)
        }
    }

    private fun executeTransactions() {
        Mockito.lenient()
            .`when`<Any?>(transactionTemplate.execute<Any?>(org.mockito.kotlin.anyOrNull<TransactionCallback<Any?>>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val callback = invocation.getArgument<TransactionCallback<*>?>(0)
                callback.doInTransaction(SimpleTransactionStatus())
            })
        Mockito.lenient().doAnswer(Answer { invocation: InvocationOnMock ->
            val callback = invocation.getArgument<Consumer<TransactionStatus>?>(0)
            callback.accept(SimpleTransactionStatus())
            null
        }).`when`<TransactionTemplate?>(transactionTemplate)
            .executeWithoutResult(org.mockito.kotlin.anyOrNull<Consumer<TransactionStatus>>())
    }

    companion object {
        private val WEBHOOK_SECRET = "whsec_" + Base64.getEncoder()
            .encodeToString("test-webhook-secret".toByteArray(StandardCharsets.UTF_8))
    }
}
