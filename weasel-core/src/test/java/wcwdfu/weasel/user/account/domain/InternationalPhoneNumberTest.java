package wcwdfu.weasel.user.account.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class InternationalPhoneNumberTest {

    @Test
    void acceptsAndNormalizesValidInternationalPhoneNumbers() {
        assertThat(InternationalPhoneNumber.parse("+1 (415) 555-2671").value())
            .isEqualTo("+14155552671");
        assertThat(InternationalPhoneNumber.parse("00 44 20 7946 0958").value())
            .isEqualTo("+442079460958");
        assertThat(InternationalPhoneNumber.parse("010-1234-5678").value())
            .isEqualTo("+821012345678");
    }

    @Test
    void rejectsLocalOrImpossiblePhoneNumbers() {
        assertThatThrownBy(() -> InternationalPhoneNumber.parse("415-555-2671"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InternationalPhoneNumber.parse("+9991234"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InternationalPhoneNumber.parse("+8210123"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
