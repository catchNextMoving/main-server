package wcwdfu.weasel.common.text

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class JavaStringSemanticsTest {
    @Test
    fun matchesJvmStringIsBlankForEveryUnicodeCodePoint() {
        val javaIsBlank = String::class.java.getMethod("isBlank")
        val mismatches = mutableListOf<Int>()
        for (codePoint in 0..Character.MAX_CODE_POINT) {
            val value = String(Character.toChars(codePoint))
            if (value.isJavaBlank() != javaIsBlank.invoke(value)) mismatches.add(codePoint)
        }
        assertThat(mismatches).isEmpty()
    }

    @Test
    fun preservesNullEmptyMixedAndNonBreakingSpaceInputs() {
        assertThat((null as String?).isNullOrJavaBlank()).isTrue()
        assertThat("".isJavaBlank()).isTrue()
        assertThat(" \t\r\n\u2003".isJavaBlank()).isTrue()
        for (value in listOf("\u00a0", "\u2007", "\u202f", " \u00a0 ", "\ud83d\ude00", " x ")) {
            assertThat(value.isJavaBlank()).describedAs(value).isFalse()
            assertThat(value.isNullOrJavaBlank()).describedAs(value).isFalse()
        }
    }
}
