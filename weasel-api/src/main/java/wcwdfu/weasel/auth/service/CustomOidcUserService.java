package wcwdfu.weasel.auth.service;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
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

        String googleSub = oidcUser.getSubject();
        String email = oidcUser.getEmail();
        Boolean emailVerified = oidcUser.getEmailVerified();
        String name = oidcUser.getFullName();
        String picture = oidcUser.getPicture();
        String nickname = oidcUser.getGivenName();

        if (nickname == null || nickname.isBlank()) {
            nickname = name;
        }

        if (googleSub == null || email == null || name == null) {
            throw new OAuth2AuthenticationException(
                new OAuth2Error("invalid_oidc_user_info"),
                "Missing required Google OIDC user attributes"
            );
        }

        userAccountService.upsertGoogleUser(
            googleSub,
            email,
            Boolean.TRUE.equals(emailVerified),
            nickname,
            name,
            picture
        );

        return oidcUser;
    }
}
