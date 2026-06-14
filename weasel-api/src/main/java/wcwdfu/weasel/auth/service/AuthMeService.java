package wcwdfu.weasel.auth.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;

@Service
public class AuthMeService {

    private final UserAccountService userAccountService;
    private final UserCreditWalletRepository userCreditWalletRepository;
    private final UserIdentityVerificationRepository userIdentityVerificationRepository;

    public AuthMeService(
        UserAccountService userAccountService,
        UserCreditWalletRepository userCreditWalletRepository,
        UserIdentityVerificationRepository userIdentityVerificationRepository
    ) {
        this.userAccountService = userAccountService;
        this.userCreditWalletRepository = userCreditWalletRepository;
        this.userIdentityVerificationRepository = userIdentityVerificationRepository;
    }

    @Transactional(readOnly = true)
    public AuthMeResponse getMe(String googleSub) {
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
