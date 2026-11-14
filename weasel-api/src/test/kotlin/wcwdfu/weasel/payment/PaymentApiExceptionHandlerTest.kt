package wcwdfu.weasel.payment

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import org.springframework.web.client.RestClientException
import wcwdfu.weasel.payment.api.PaymentApiExceptionHandler
import wcwdfu.weasel.payment.api.PaymentErrorResponse
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException

class PaymentApiExceptionHandlerTest {
    private val handler = PaymentApiExceptionHandler()

    @Test
    fun illegalStateMapsToPaymentStateConflict() {
        val response: ResponseEntity<PaymentErrorResponse> = handler.handleIllegalState(
            IllegalStateException("Refund window has expired.")
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)
        Assertions.assertThat<PaymentErrorResponse?>(response.getBody()).isNotNull()
        Assertions.assertThat(response.getBody()!!.code).isEqualTo("PAYMENT_STATE_CONFLICT")
        Assertions.assertThat(response.getBody()!!.message).isEqualTo("Refund window has expired.")
    }

    @Test
    fun portOneClientFailureMapsToBadGateway() {
        val response: ResponseEntity<PaymentErrorResponse> = handler.handleRestClient(
            RestClientException("connection refused")
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY)
        Assertions.assertThat<PaymentErrorResponse?>(response.getBody()).isNotNull()
        Assertions.assertThat(response.getBody()!!.code).isEqualTo("PORTONE_API_ERROR")
    }

    @Test
    fun missingPhoneMapsToActionableConflict() {
        val response: ResponseEntity<PaymentErrorResponse> = handler.handlePaymentPhoneRequired(
            PaymentPhoneRequiredException()
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)
        Assertions.assertThat<PaymentErrorResponse?>(response.getBody()).isNotNull()
        Assertions.assertThat(response.getBody()!!.code).isEqualTo("PAYMENT_PHONE_REQUIRED")
        Assertions.assertThat<String?, Any?>(response.getBody()!!.details).containsEntry("parameter", "phoneNumber")
    }
}
