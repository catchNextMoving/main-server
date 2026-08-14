package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.community.domain.CommunityCategory;

class CommunityContentValidatorTest {
    private final CommunityContentValidator validator = new CommunityContentValidator();

    @Test
    void categoryApiValuesAreMappedToDomainCategories() {
        assertThat(validator.category("suggestions")).isEqualTo(CommunityCategory.SUGGESTIONS);
        assertThat(validator.category("free")).isEqualTo(CommunityCategory.FREE);
        assertThat(validator.category("notices")).isEqualTo(CommunityCategory.NOTICES);
    }

    @Test
    void unknownCategoryIsRejected() {
        assertThatThrownBy(() -> validator.category("unknown"))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_REQUEST");
    }

    @Test
    void commentIsValidatedAfterTrimming() {
        assertThat(validator.comment(" 댓글 ")).isEqualTo("댓글");
        assertThatThrownBy(() -> validator.comment("   ")).isInstanceOf(CommunityApiException.class);
    }
}
