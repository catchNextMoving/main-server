package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import wcwdfu.weasel.payment.api.PaymentApiExceptionHandler;
import wcwdfu.weasel.payment.api.PaymentErrorResponse;
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException;

class PaymentApiExceptionHandlerTest {

    private final PaymentApiExceptionHandler handler = new PaymentApiExceptionHandler();

    @Test
    void illegalStateMapsToPaymentStateConflict() {
        ResponseEntity<PaymentErrorResponse> response = handler.handleIllegalState(
            new IllegalStateException("Refund window has expired.")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("PAYMENT_STATE_CONFLICT");
        assertThat(response.getBody().message()).isEqualTo("Refund window has expired.");
    }

    @Test
    void portOneClientFailureMapsToBadGateway() {
        ResponseEntity<PaymentErrorResponse> response = handler.handleRestClient(
            new RestClientException("connection refused")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("PORTONE_API_ERROR");
    }

    @Test
    void missingPhoneMapsToActionableConflict() {
        ResponseEntity<PaymentErrorResponse> response = handler.handlePaymentPhoneRequired(
            new PaymentPhoneRequiredException()
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("PAYMENT_PHONE_REQUIRED");
        assertThat(response.getBody().details()).containsEntry("parameter", "phoneNumber");
    }
}
