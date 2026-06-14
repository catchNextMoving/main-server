package wcwdfu.weasel.user.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.user.identity.service.KrPhoneNumbers;

class KrPhoneNumbersTest {

    @Test
    void normalizeLocalMobileNumberToE164() {
        assertThat(KrPhoneNumbers.normalizeE164("010-1234-5678")).isEqualTo("+821012345678");
    }

    @Test
    void normalizeCountryCodeNumberToE164() {
        assertThat(KrPhoneNumbers.normalizeE164("+82 10 1234 5678")).isEqualTo("+821012345678");
    }

    @Test
    void rejectUnsupportedNumber() {
        assertThatThrownBy(() -> KrPhoneNumbers.normalizeE164("1234"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unsupported KR phone number format");
    }
}
