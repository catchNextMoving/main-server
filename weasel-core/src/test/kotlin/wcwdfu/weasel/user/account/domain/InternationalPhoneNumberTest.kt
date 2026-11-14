package wcwdfu.weasel.user.account.domain

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class InternationalPhoneNumberTest {
    @ParameterizedTest
    @ValueSource(strings = ["\u00a0", "\u2007", "\u202f"])
    fun rejectsNonBreakingSpacesAroundInternationalPhoneNumbers(space: String) {
        Assertions.assertThatThrownBy { InternationalPhoneNumber.parse(space + "+14155552671" + space) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("International country code is required.")
    }

    @ParameterizedTest
    @ValueSource(strings = [" ", "\t", "\u2003"])
    fun stripsJavaWhitespaceAroundInternationalPhoneNumbers(space: String) {
        Assertions.assertThat(InternationalPhoneNumber.parse(space + "+14155552671" + space).value())
            .isEqualTo("+14155552671")
    }
    @Test
    fun acceptsAndNormalizesValidInternationalPhoneNumbers() {
        Assertions.assertThat(InternationalPhoneNumber.parse("+1 (415) 555-2671").value())
            .isEqualTo("+14155552671")
        Assertions.assertThat(InternationalPhoneNumber.parse("00 44 20 7946 0958").value())
            .isEqualTo("+442079460958")
        Assertions.assertThat(InternationalPhoneNumber.parse("010-1234-5678").value())
            .isEqualTo("+821012345678")
    }

    @Test
    fun rejectsLocalOrImpossiblePhoneNumbers() {
        Assertions.assertThatThrownBy(ThrowingCallable { InternationalPhoneNumber.parse("415-555-2671") })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { InternationalPhoneNumber.parse("+9991234") })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { InternationalPhoneNumber.parse("+8210123") })
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
