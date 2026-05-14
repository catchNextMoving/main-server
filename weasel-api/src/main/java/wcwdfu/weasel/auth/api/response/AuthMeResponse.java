package wcwdfu.weasel.auth.api.response;

import wcwdfu.weasel.user.account.domain.UserAccount;

public record AuthMeResponse(
    String provider,
    String sub,
    String email,
    boolean emailVerified,
    String nickname,
    String name,
    String picture,
    long tokenBalance,
    boolean identityVerified
) {

    public static AuthMeResponse from(UserAccount userAccount, long tokenBalance, boolean identityVerified) {
        return new AuthMeResponse(
            "google",
            userAccount.getGoogleSub(),
            userAccount.getEmail(),
            userAccount.isEmailVerified(),
            userAccount.getNickname(),
            userAccount.getName(),
            userAccount.getPictureUrl(),
            tokenBalance,
            identityVerified
        );
    }
}
