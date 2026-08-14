package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.user.account.service.UserAccountService;

class CommunityActorResolverTest {

    @Test
    void anonymousRequestIsRejectedWithUnauthorized() {
        CommunityActorResolver resolver = new CommunityActorResolver(mock(UserAccountService.class));

        assertThatThrownBy(() -> resolver.require(null))
            .isInstanceOf(CommunityApiException.class)
            .extracting("status.value", "code")
            .containsExactly(401, "COMMUNITY_AUTHENTICATION_REQUIRED");
    }
}
