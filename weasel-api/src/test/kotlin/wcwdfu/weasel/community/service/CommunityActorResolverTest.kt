package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.user.account.service.UserAccountService

class CommunityActorResolverTest {
    @Test
    fun anonymousRequestIsRejectedWithUnauthorized() {
        val resolver = CommunityActorResolver(Mockito.mock<UserAccountService>(UserAccountService::class.java))

        Assertions.assertThatThrownBy(ThrowingCallable { resolver.require(null) })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("status.value", "code")
            .containsExactly(401, "COMMUNITY_AUTHENTICATION_REQUIRED")
    }
}
