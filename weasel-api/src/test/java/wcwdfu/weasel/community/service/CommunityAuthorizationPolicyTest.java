package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;

class CommunityAuthorizationPolicyTest {
    private final CommunityAuthorizationPolicy policy = new CommunityAuthorizationPolicy();

    @Test
    void memberCannotCreateNotice() {
        assertThatThrownBy(() -> policy.requireCanCreatePost(actor(1L, UserRole.USER), CommunityCategory.NOTICES))
            .isInstanceOf(CommunityApiException.class)
            .extracting("status.value")
            .isEqualTo(403);
    }

    @Test
    void memberCannotManageAnotherAuthorsContent() {
        assertThatThrownBy(() -> policy.requireCanManage(
            actor(1L, UserRole.USER), user(2L, UserRole.USER)
        )).isInstanceOf(CommunityApiException.class);
    }

    @Test
    void authorCanManageOwnContent() {
        UserAccount author = user(1L, UserRole.USER);

        assertThatCode(() -> policy.requireCanManage(new CommunityActor(author), author))
            .doesNotThrowAnyException();
    }

    @Test
    void adminCanManageAnotherAuthorsContent() {
        assertThatCode(() -> policy.requireCanManage(
            actor(1L, UserRole.ADMIN), user(2L, UserRole.USER)
        )).doesNotThrowAnyException();
    }

    @Test
    void nonNoticeCannotBePinnedEvenByAdmin() {
        assertThatThrownBy(() -> policy.requireCanPin(actor(1L, UserRole.ADMIN), CommunityCategory.FREE))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_PIN_NOT_ALLOWED");
    }

    private CommunityActor actor(Long id, UserRole role) { return new CommunityActor(user(id, role)); }

    private UserAccount user(Long id, UserRole role) {
        UserAccount user = new UserAccount("sub-" + id, id + "@example.com", true, "user", "User", null, Instant.now());
        ReflectionTestUtils.setField(user, "id", id);
        ReflectionTestUtils.setField(user, "role", role);
        return user;
    }
}
