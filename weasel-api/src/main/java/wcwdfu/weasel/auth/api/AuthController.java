package wcwdfu.weasel.auth.api;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final UserAccountService userAccountService;
    private final UserCreditWalletRepository userCreditWalletRepository;
    private final UserIdentityVerificationRepository userIdentityVerificationRepository;

    public AuthController(
        UserAccountService userAccountService,
        UserCreditWalletRepository userCreditWalletRepository,
        UserIdentityVerificationRepository userIdentityVerificationRepository
    ) {
        this.userAccountService = userAccountService;
        this.userCreditWalletRepository = userCreditWalletRepository;
        this.userIdentityVerificationRepository = userIdentityVerificationRepository;
    }

    @GetMapping("/me")
    public AuthMeResponse me(@AuthenticationPrincipal OAuth2User principal) {
        String googleSub = principal.getAttribute("sub");
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        long tokenBalance = userCreditWalletRepository.findByUserAccountId(user.getId())
            .map(wallet -> wallet.getTokenBalance())
            .orElse(0L);
        boolean identityVerified = userIdentityVerificationRepository.existsByUserAccountIdAndStatus(
            user.getId(),
            IdentityVerificationStatus.VERIFIED
        );
        return AuthMeResponse.from(user, tokenBalance, identityVerified);
    }
}
