package wcwdfu.weasel.auth.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException;
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber;
import wcwdfu.weasel.user.account.domain.InvalidNicknameException;
import wcwdfu.weasel.user.account.domain.NicknamePolicy;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.NicknameChangeCooldownException;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.account.service.UserAccountTierService;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;

@Service
public class AuthMeService {

    private final UserAccountService userAccountService;
    private final UserAccountTierService accountTierService;
    private final UserCreditWalletRepository userCreditWalletRepository;
    private final UserIdentityVerificationRepository userIdentityVerificationRepository;
    private final Clock clock;

    public AuthMeService(
        UserAccountService userAccountService,
        UserCreditWalletRepository userCreditWalletRepository,
        UserIdentityVerificationRepository userIdentityVerificationRepository,
        UserAccountTierService accountTierService,
        Clock clock
    ) {
        this.userAccountService = userAccountService;
        this.accountTierService = accountTierService;
        this.userCreditWalletRepository = userCreditWalletRepository;
        this.userIdentityVerificationRepository = userIdentityVerificationRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AuthMeResponse getMe(String googleSub) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return response(user);
    }

    @Transactional
    public AuthMeResponse updateMe(String googleSub, UpdateMyProfileRequest request) {
        if (request == null || (request.nickname() == null && request.phoneNumber() == null)) {
            throw invalidProfile("nickname or phoneNumber is required.", Map.of());
        }
        UserAccount user = userAccountService.getByGoogleSubForUpdateOrThrow(googleSub);
        if (request.nickname() != null) updateNickname(user, request.nickname());
        if (request.phoneNumber() != null) updatePhoneNumber(user, request.phoneNumber());
        return response(user);
    }

    private AuthMeResponse response(UserAccount user) {
        long tokenBalance = userCreditWalletRepository.findByUserAccountId(user.getId())
            .map(wallet -> wallet.getTokenBalance())
            .orElse(0L);
        boolean identityVerified = userIdentityVerificationRepository.existsByUserAccountIdAndStatus(
            user.getId(),
            IdentityVerificationStatus.VERIFIED
        );
        return AuthMeResponse.from(user, accountTierService.resolve(user.getId()), tokenBalance, identityVerified);
    }

    private void updateNickname(UserAccount user, String requestedNickname) {
        Instant now = clock.instant();
        try {
            userAccountService.changeNickname(user, requestedNickname, now);
        } catch (InvalidNicknameException exception) {
            Map<String, Object> details = "too_long".equals(exception.getReason())
                ? Map.of("parameter", "nickname", "maxLength", NicknamePolicy.MAX_LENGTH)
                : Map.of("parameter", "nickname");
            throw invalidProfile(exception.getMessage(), details);
        } catch (DuplicateNicknameException exception) {
            throw new AuthApiException(
                HttpStatus.CONFLICT,
                "NICKNAME_ALREADY_EXISTS",
                "Nickname is already in use.",
                Map.of("parameter", "nickname")
            );
        } catch (NicknameChangeCooldownException exception) {
            throw new AuthApiException(
                HttpStatus.CONFLICT,
                "NICKNAME_CHANGE_COOLDOWN",
                "Nickname can only be changed once every seven days.",
                Map.of("availableAt", exception.getAvailableAt())
            );
        }
    }

    private void updatePhoneNumber(UserAccount user, String requestedPhoneNumber) {
        try {
            user.updateContactPhone(InternationalPhoneNumber.parse(requestedPhoneNumber));
        } catch (IllegalArgumentException exception) {
            throw invalidProfile(
                "A valid international phone number with country code is required.",
                Map.of("parameter", "phoneNumber")
            );
        }
    }

    private AuthApiException invalidProfile(String message, Map<String, Object> details) {
        return new AuthApiException(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_REQUEST", message, details);
    }
}
