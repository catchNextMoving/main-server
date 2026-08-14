package wcwdfu.weasel.community.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Component
public class CommunityActorResolver {
    private final UserAccountService userAccountService;

    public CommunityActorResolver(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    public CommunityActor optional(OAuth2User principal) {
        if (principal == null) return null;
        String sub = principal.getAttribute("sub");
        if (sub == null || sub.isBlank()) return null;
        return new CommunityActor(userAccountService.getByGoogleSubOrThrow(sub));
    }

    public CommunityActor require(OAuth2User principal) {
        CommunityActor actor = optional(principal);
        if (actor == null) {
            throw new CommunityApiException(
                HttpStatus.UNAUTHORIZED,
                "COMMUNITY_AUTHENTICATION_REQUIRED",
                "로그인이 필요합니다."
            );
        }
        return actor;
    }
}
