package wcwdfu.weasel.auth.api.response;

import wcwdfu.weasel.user.domain.UserAccount;

public record AuthMeResponse(
    String provider,
    String sub,
    String email,
    boolean emailVerified,
    String nickname,
    String name,
    String picture
) {

    public static AuthMeResponse from(UserAccount userAccount) {
        return new AuthMeResponse(
            "google",
            userAccount.getGoogleSub(),
            userAccount.getEmail(),
            userAccount.isEmailVerified(),
            userAccount.getNickname(),
            userAccount.getName(),
            userAccount.getPictureUrl()
        );
    }
}

