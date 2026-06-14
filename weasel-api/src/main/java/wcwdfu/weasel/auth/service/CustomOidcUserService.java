package wcwdfu.weasel.auth.service;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class CustomOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final OidcUserService delegate = new OidcUserService();
    private final UserAccountService userAccountService;

    public CustomOidcUserService(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest userRequest) throws OAuth2AuthenticationException {
        OidcUser oidcUser = delegate.loadUser(userRequest);
        GoogleUserProfile profile = GoogleUserProfile.fromOidcUser(oidcUser);

        userAccountService.upsertGoogleUser(
            profile.googleSub(),
            profile.email(),
            profile.emailVerified(),
            profile.nickname(),
            profile.name(),
            profile.pictureUrl()
        );

        return oidcUser;
    }
}
