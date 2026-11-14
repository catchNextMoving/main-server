package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Instant

class CommunityAuthorizationPolicyTest {
    private val policy = CommunityAuthorizationPolicy()

    @Test
    fun memberCannotCreateNotice() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            policy.requireCanCreatePost(
                actor(1L, UserRole.USER),
                CommunityCategory.NOTICES
            )
        })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("status.value")
            .isEqualTo(403)
    }

    @Test
    fun memberCannotManageAnotherAuthorsContent() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            policy.requireCanManage(
                actor(1L, UserRole.USER), user(2L, UserRole.USER)
            )
        }).isInstanceOf(CommunityApiException::class.java)
    }

    @Test
    fun authorCanManageOwnContent() {
        val author = user(1L, UserRole.USER)

        Assertions.assertThatCode(ThrowingCallable { policy.requireCanManage(CommunityActor(author), author) })
            .doesNotThrowAnyException()
    }

    @Test
    fun adminCanManageAnotherAuthorsContent() {
        Assertions.assertThatCode(ThrowingCallable {
            policy.requireCanManage(
                actor(1L, UserRole.ADMIN), user(2L, UserRole.USER)
            )
        }).doesNotThrowAnyException()
    }

    @Test
    fun nonNoticeCannotBePinnedEvenByAdmin() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            policy.requireCanPin(
                actor(1L, UserRole.ADMIN),
                CommunityCategory.FREE
            )
        })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_PIN_NOT_ALLOWED")
    }

    private fun actor(id: Long?, role: UserRole?): CommunityActor { return CommunityActor(user(id, role)) }

    private fun user(id: Long?, role: UserRole?): UserAccount {
        val user = UserAccount("sub-" + id, id.toString() + "@example.com", true, "user", "User", null, Instant.now())
        ReflectionTestUtils.setField(user, "id", id)
        ReflectionTestUtils.setField(user, "role", role)
        return user
    }
}
