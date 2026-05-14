package wcwdfu.weasel.auth.service;

import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class CustomOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    private final DefaultOAuth2UserService delegate = new DefaultOAuth2UserService();
    private final UserAccountService userAccountService;

    public CustomOAuth2UserService(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {
        OAuth2User oauth2User = delegate.loadUser(userRequest);

        String googleSub = oauth2User.getAttribute("sub");
        String email = oauth2User.getAttribute("email");
        String name = oauth2User.getAttribute("name");
        String picture = oauth2User.getAttribute("picture");
        Boolean emailVerified = oauth2User.getAttribute("email_verified");
        String nickname = oauth2User.getAttribute("given_name");
        if (nickname == null || nickname.isBlank()) {
            nickname = name;
        }

        if (googleSub == null || email == null || name == null) {
            throw new OAuth2AuthenticationException(
                new OAuth2Error("invalid_user_info"),
                "Missing required Google user attributes"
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
        return oauth2User;
    }
}
