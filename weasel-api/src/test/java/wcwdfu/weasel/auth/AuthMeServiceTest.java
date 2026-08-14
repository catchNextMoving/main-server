package wcwdfu.weasel.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.auth.service.AuthMeService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;

class AuthMeServiceTest {

    @Test
    void getMeReturnsProfileBalanceAndIdentityVerificationState() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        UserCreditWalletRepository walletRepository = Mockito.mock(UserCreditWalletRepository.class);
        UserIdentityVerificationRepository verificationRepository = Mockito.mock(
            UserIdentityVerificationRepository.class
        );
        AuthMeService service = new AuthMeService(userAccountService, walletRepository, verificationRepository);
        UserAccount user = user(1L);
        when(userAccountService.getByGoogleSubOrThrow("google-sub-123")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(new UserCreditWallet(7L)));
        when(verificationRepository.existsByUserAccountIdAndStatus(1L, IdentityVerificationStatus.VERIFIED))
            .thenReturn(true);

        AuthMeResponse result = service.getMe("google-sub-123");

        assertThat(result.sub()).isEqualTo("google-sub-123");
        assertThat(result.userId()).isEqualTo(1L);
        assertThat(result.email()).isEqualTo("user@example.com");
        assertThat(result.tokenBalance()).isEqualTo(7L);
        assertThat(result.identityVerified()).isTrue();
    }

    private UserAccount user(Long id) {
        UserAccount user = new UserAccount(
            "google-sub-123",
            "user@example.com",
            true,
            "User",
            "User",
            "https://example.com/picture.png",
            Instant.parse("2026-05-08T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}
