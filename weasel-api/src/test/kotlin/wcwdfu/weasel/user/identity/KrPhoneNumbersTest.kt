package wcwdfu.weasel.user.identity

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.user.identity.service.KrPhoneNumbers

class KrPhoneNumbersTest {
    @Test
    fun normalizeLocalMobileNumberToE164() {
        Assertions.assertThat(KrPhoneNumbers.normalizeE164("010-1234-5678")).isEqualTo("+821012345678")
    }

    @Test
    fun normalizeCountryCodeNumberToE164() {
        Assertions.assertThat(KrPhoneNumbers.normalizeE164("+82 10 1234 5678")).isEqualTo("+821012345678")
    }

    @Test
    fun rejectUnsupportedNumber() {
        Assertions.assertThatThrownBy(ThrowingCallable { KrPhoneNumbers.normalizeE164("1234") })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Unsupported KR phone number format")
    }
}
