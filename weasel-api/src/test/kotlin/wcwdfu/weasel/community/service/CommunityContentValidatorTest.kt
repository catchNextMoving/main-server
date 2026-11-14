package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.community.domain.CommunityCategory

class CommunityContentValidatorTest {
    private val validator = CommunityContentValidator()

    @Test
    fun categoryApiValuesAreMappedToDomainCategories() {
        Assertions.assertThat<CommunityCategory?>(validator.category("suggestions"))
            .isEqualTo(CommunityCategory.SUGGESTIONS)
        Assertions.assertThat<CommunityCategory?>(validator.category("free")).isEqualTo(CommunityCategory.FREE)
        Assertions.assertThat<CommunityCategory?>(validator.category("notices")).isEqualTo(CommunityCategory.NOTICES)
    }

    @Test
    fun unknownCategoryIsRejected() {
        Assertions.assertThatThrownBy(ThrowingCallable { validator.category("unknown") })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_REQUEST")
    }

    @Test
    fun commentIsValidatedAfterTrimming() {
        Assertions.assertThat(validator.comment(" 댓글 ")).isEqualTo("댓글")
        Assertions.assertThatThrownBy(ThrowingCallable { validator.comment("   ") })
            .isInstanceOf(CommunityApiException::class.java)
    }
}
