package wcwdfu.weasel.auth.service;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;

record GoogleUserProfile(
    String googleSub,
    String email,
    boolean emailVerified,
    String name,
    String pictureUrl
) {

    static GoogleUserProfile fromOAuth2User(OAuth2User user) {
        String googleSub = user.getAttribute("sub");
        String email = user.getAttribute("email");
        String name = user.getAttribute("name");
        String picture = user.getAttribute("picture");
        Boolean emailVerified = user.getAttribute("email_verified");
        return of(
            googleSub,
            email,
            emailVerified,
            name,
            picture,
            "invalid_user_info",
            "Missing required Google user attributes"
        );
    }

    static GoogleUserProfile fromOidcUser(OidcUser user) {
        return of(
            user.getSubject(),
            user.getEmail(),
            user.getEmailVerified(),
            user.getFullName(),
            user.getPicture(),
            "invalid_oidc_user_info",
            "Missing required Google OIDC user attributes"
        );
    }

    private static GoogleUserProfile of(
        String googleSub,
        String email,
        Boolean emailVerified,
        String name,
        String pictureUrl,
        String errorCode,
        String errorMessage
    ) {
        if (isBlank(googleSub) || isBlank(email) || isBlank(name)) {
            throw new OAuth2AuthenticationException(new OAuth2Error(errorCode), errorMessage);
        }
        return new GoogleUserProfile(
            googleSub,
            email,
            Boolean.TRUE.equals(emailVerified),
            name,
            pictureUrl
        );
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
