package wcwdfu.weasel.payment

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent
import org.springframework.web.client.RestClient
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.infra.PortOnePaymentClient

class PortOnePaymentClientContractTest {
    @Test
    fun paymentHelperJsonKeepsTheOriginalBooleanNames() {
        val mapper = tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()
        val payment = wcwdfu.weasel.payment.infra.PortOnePayment("id", "PAID", 100L, "KRW", null, null, null)
        val cancellation = wcwdfu.weasel.payment.infra.PortOnePaymentCancellation("id", "REQUESTED", null, null)
        val paymentJson = mapper.readTree(mapper.writeValueAsString(payment))
        val cancellationJson = mapper.readTree(mapper.writeValueAsString(cancellation))
        org.assertj.core.api.Assertions.assertThat(paymentJson.path("paid").asBoolean()).isTrue()
        org.assertj.core.api.Assertions.assertThat(paymentJson.has("cancelled")).isTrue()
        org.assertj.core.api.Assertions.assertThat(paymentJson.has("isPaid") || paymentJson.has("isCancelled")).isFalse()
        org.assertj.core.api.Assertions.assertThat(cancellationJson.path("requested").asBoolean()).isTrue()
        org.assertj.core.api.Assertions.assertThat(cancellationJson.has("succeeded")).isTrue()
        org.assertj.core.api.Assertions.assertThat(cancellationJson.has("isRequested") || cancellationJson.has("isSucceeded")).isFalse()
    }

    @Test
    fun paymentResponseSkipsNullAndFailedCancellations() {
        val properties = mock<PortOnePaymentProperties>()
        whenever(properties.storeId()).thenReturn("store")
        whenever(properties.apiSecret()).thenReturn("test-secret")
        val client = PortOnePaymentClient(properties)
        val builder = RestClient.builder().baseUrl("https://api.portone.io")
        val server = MockRestServiceServer.bindTo(builder).build()
        ReflectionTestUtils.setField(client, "restClient", builder.build())
        val payload = """{"status":"CANCELLED","amount":{"paid":100},"cancellations":[null,{"id":"old","status":"SUCCEEDED"},{"id":"failed","status":"FAILED"},{"id":"latest","status":"SUCCEEDED","canceledAt":"2026-11-01T00:00:00Z"}]}"""
        server.expect(requestTo("https://api.portone.io/payments/payment-id?storeId=store"))
            .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(payload, org.springframework.http.MediaType.APPLICATION_JSON))

        val payment = client.getPayment("payment-id")

        org.assertj.core.api.Assertions.assertThat(payment.paymentId).isEqualTo("payment-id")
        org.assertj.core.api.Assertions.assertThat(payment.amount).isEqualTo(100L)
        org.assertj.core.api.Assertions.assertThat(payment.currency).isEqualTo("KRW")
        org.assertj.core.api.Assertions.assertThat(payment.cancellationId).isEqualTo("latest")
        org.assertj.core.api.Assertions.assertThat(payment.cancelledAt).isEqualTo(java.time.Instant.parse("2026-11-01T00:00:00Z"))
        server.verify()
    }
    @Test
    fun emptyPaymentResponseRetainsTheStateConflictContract() {
        val properties = mock<PortOnePaymentProperties>()
        whenever(properties.storeId()).thenReturn("store")
        whenever(properties.apiSecret()).thenReturn("test-secret")
        val client = PortOnePaymentClient(properties)
        val builder = RestClient.builder().baseUrl("https://api.portone.io")
        val server = MockRestServiceServer.bindTo(builder).build()
        ReflectionTestUtils.setField(client, "restClient", builder.build())
        server.expect(requestTo("https://api.portone.io/payments/payment-id?storeId=store")).andRespond(withNoContent())

        assertThatThrownBy { client.getPayment("payment-id") }
            .isInstanceOf(IllegalStateException::class.java).hasMessage("PortOne payment response is empty.")
        server.verify()
    }
}
