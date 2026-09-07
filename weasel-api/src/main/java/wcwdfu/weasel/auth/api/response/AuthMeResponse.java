package wcwdfu.weasel.auth.api.response;

import java.time.Instant;
import java.util.Locale;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserAccount;

public record AuthMeResponse(
    String provider,
    String sub,
    Long userId,
    String email,
    boolean emailVerified,
    String nickname,
    String name,
    String picture,
    String phoneNumber,
    Instant nicknameChangedAt,
    Instant nicknameChangeAvailableAt,
    String role,
    AccountTier accountTier,
    String status,
    long tokenBalance,
    boolean identityVerified
) {

    public static AuthMeResponse from(
        UserAccount userAccount, AccountTier accountTier, long tokenBalance, boolean identityVerified
    ) {
        return new AuthMeResponse(
            "google",
            userAccount.getGoogleSub(),
            userAccount.getId(),
            userAccount.getEmail(),
            userAccount.isEmailVerified(),
            userAccount.getNickname(),
            userAccount.getName(),
            userAccount.getPictureUrl(),
            userAccount.getContactPhoneE164(),
            userAccount.getNicknameChangedAt(),
            userAccount.getNicknameChangeAvailableAt(),
            userAccount.getRole().name().toLowerCase(Locale.ROOT),
            accountTier,
            userAccount.getStatus().name().toLowerCase(Locale.ROOT),
            tokenBalance,
            identityVerified
        );
    }
}
