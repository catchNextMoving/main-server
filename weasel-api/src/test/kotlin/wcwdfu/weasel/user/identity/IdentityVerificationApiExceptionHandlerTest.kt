package wcwdfu.weasel.user.identity

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import org.springframework.web.client.RestClientException
import wcwdfu.weasel.user.identity.api.IdentityVerificationApiExceptionHandler
import wcwdfu.weasel.user.identity.api.IdentityVerificationErrorResponse

class IdentityVerificationApiExceptionHandlerTest {
    private val handler = IdentityVerificationApiExceptionHandler()

    @Test
    fun illegalArgumentMapsToInvalidRequest() {
        val response: ResponseEntity<IdentityVerificationErrorResponse> = handler.handleIllegalArgument(
            IllegalArgumentException("identityVerificationId is required.")
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST)
        Assertions.assertThat<IdentityVerificationErrorResponse?>(response.getBody()).isNotNull()
        Assertions.assertThat(response.getBody()!!.code).isEqualTo("IDENTITY_INVALID_REQUEST")
    }

    @Test
    fun portOneClientFailureMapsToBadGateway() {
        val response: ResponseEntity<IdentityVerificationErrorResponse> = handler.handleRestClient(
            RestClientException("connection refused")
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY)
        Assertions.assertThat<IdentityVerificationErrorResponse?>(response.getBody()).isNotNull()
        Assertions.assertThat(response.getBody()!!.code).isEqualTo("PORTONE_IDENTITY_API_ERROR")
    }
}
