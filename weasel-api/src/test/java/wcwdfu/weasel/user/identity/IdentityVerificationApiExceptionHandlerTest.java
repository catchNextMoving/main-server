package wcwdfu.weasel.user.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import wcwdfu.weasel.user.identity.api.IdentityVerificationApiExceptionHandler;
import wcwdfu.weasel.user.identity.api.IdentityVerificationErrorResponse;

class IdentityVerificationApiExceptionHandlerTest {

    private final IdentityVerificationApiExceptionHandler handler = new IdentityVerificationApiExceptionHandler();

    @Test
    void illegalArgumentMapsToInvalidRequest() {
        ResponseEntity<IdentityVerificationErrorResponse> response = handler.handleIllegalArgument(
            new IllegalArgumentException("identityVerificationId is required.")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("IDENTITY_INVALID_REQUEST");
    }

    @Test
    void portOneClientFailureMapsToBadGateway() {
        ResponseEntity<IdentityVerificationErrorResponse> response = handler.handleRestClient(
            new RestClientException("connection refused")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("PORTONE_IDENTITY_API_ERROR");
    }
}
