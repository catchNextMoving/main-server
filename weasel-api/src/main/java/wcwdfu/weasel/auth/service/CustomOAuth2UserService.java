package wcwdfu.weasel.auth.service;

import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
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
        GoogleUserProfile profile = GoogleUserProfile.fromOAuth2User(oauth2User);

        userAccountService.upsertGoogleUser(
            profile.googleSub(),
            profile.email(),
            profile.emailVerified(),
            profile.nickname(),
            profile.name(),
            profile.pictureUrl()
        );
        return oauth2User;
    }
}
