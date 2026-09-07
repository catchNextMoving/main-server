package wcwdfu.weasel.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.http.HttpStatus;
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.auth.service.AuthApiException;
import wcwdfu.weasel.auth.service.AuthMeService;
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException;
import wcwdfu.weasel.user.account.domain.NicknameChangeCooldownException;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.account.service.UserAccountTierService;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;

class AuthMeServiceTest {

    private final UserAccountTierService accountTierService = Mockito.mock(UserAccountTierService.class);

    private static final Instant NOW = Instant.parse("2026-08-26T00:00:00Z");

    @Test
    void getMeReturnsProfileBalanceAndIdentityVerificationState() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        UserCreditWalletRepository walletRepository = Mockito.mock(UserCreditWalletRepository.class);
        UserIdentityVerificationRepository verificationRepository = Mockito.mock(
            UserIdentityVerificationRepository.class
        );
        AuthMeService service = new AuthMeService(
            userAccountService,
            walletRepository,
            verificationRepository,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        UserAccount user = user(1L);
        when(userAccountService.getByGoogleSubOrThrow("google-sub-123")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(new UserCreditWallet(7L)));
        when(verificationRepository.existsByUserAccountIdAndStatus(1L, IdentityVerificationStatus.VERIFIED))
            .thenReturn(true);

        when(accountTierService.resolve(1L)).thenReturn(AccountTier.PAID);

        AuthMeResponse result = service.getMe("google-sub-123");

        assertThat(result.accountTier()).isEqualTo(AccountTier.PAID);
        assertThat(result.role()).isEqualTo("user");
        assertThat(result.sub()).isEqualTo("google-sub-123");
        assertThat(result.userId()).isEqualTo(1L);
        assertThat(result.email()).isEqualTo("user@example.com");
        assertThat(result.tokenBalance()).isEqualTo(7L);
        assertThat(result.identityVerified()).isTrue();
    }

    @Test
    void updatesNicknameAndPaymentContactPhone() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        UserCreditWalletRepository walletRepository = Mockito.mock(UserCreditWalletRepository.class);
        UserIdentityVerificationRepository verificationRepository = Mockito.mock(
            UserIdentityVerificationRepository.class
        );
        AuthMeService service = new AuthMeService(
            userAccountService,
            walletRepository,
            verificationRepository,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        UserAccount user = user(1L);
        when(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123")).thenReturn(user);
        Mockito.doAnswer(invocation -> {
            user.changeNickname("chart master", invocation.getArgument(2));
            return null;
        }).when(userAccountService).changeNickname(user, "  chart   master  ", NOW);

        when(accountTierService.resolve(1L)).thenReturn(AccountTier.FREE);

        AuthMeResponse result = service.updateMe(
            "google-sub-123",
            new UpdateMyProfileRequest("  chart   master  ", "+1 (415) 555-2671")
        );

        assertThat(result.accountTier()).isEqualTo(AccountTier.FREE);
        assertThat(result.nickname()).isEqualTo("chart master");
        assertThat(result.phoneNumber()).isEqualTo("+14155552671");
        assertThat(result.nicknameChangedAt()).isEqualTo(NOW);
        assertThat(result.nicknameChangeAvailableAt()).isEqualTo(Instant.parse("2026-09-02T00:00:00Z"));
    }

    @Test
    void returnsConflictWithNextAvailableTimeDuringNicknameCooldown() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        UserCreditWalletRepository walletRepository = Mockito.mock(UserCreditWalletRepository.class);
        UserIdentityVerificationRepository verificationRepository = Mockito.mock(
            UserIdentityVerificationRepository.class
        );
        AuthMeService service = new AuthMeService(
            userAccountService,
            walletRepository,
            verificationRepository,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        UserAccount user = user(1L);
        when(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123")).thenReturn(user);
        Instant availableAt = Instant.parse("2026-09-01T00:00:00Z");
        Mockito.doThrow(new NicknameChangeCooldownException(availableAt))
            .when(userAccountService).changeNickname(user, "second", NOW);

        assertThatThrownBy(() -> service.updateMe(
            "google-sub-123",
            new UpdateMyProfileRequest("second", null)
        )).isInstanceOfSatisfying(AuthApiException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(exception.getCode()).isEqualTo("NICKNAME_CHANGE_COOLDOWN");
            assertThat(exception.getDetails())
                .containsEntry("availableAt", Instant.parse("2026-09-01T00:00:00Z"));
        });
    }

    @Test
    void returnsConflictWhenNicknameAlreadyExists() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        UserCreditWalletRepository walletRepository = Mockito.mock(UserCreditWalletRepository.class);
        UserIdentityVerificationRepository verificationRepository = Mockito.mock(
            UserIdentityVerificationRepository.class
        );
        AuthMeService service = new AuthMeService(
            userAccountService,
            walletRepository,
            verificationRepository,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        UserAccount user = user(1L);
        when(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123")).thenReturn(user);
        Mockito.doThrow(new DuplicateNicknameException())
            .when(userAccountService).changeNickname(user, "Chart Master", NOW);

        assertThatThrownBy(() -> service.updateMe(
            "google-sub-123",
            new UpdateMyProfileRequest("Chart Master", null)
        )).isInstanceOfSatisfying(AuthApiException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(exception.getCode()).isEqualTo("NICKNAME_ALREADY_EXISTS");
            assertThat(exception.getDetails()).containsEntry("parameter", "nickname");
        });
    }

    @Test
    void rejectsNicknameLongerThanFifteenCharacters() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        UserCreditWalletRepository walletRepository = Mockito.mock(UserCreditWalletRepository.class);
        UserIdentityVerificationRepository verificationRepository = Mockito.mock(
            UserIdentityVerificationRepository.class
        );
        AuthMeService service = new AuthMeService(
            userAccountService,
            walletRepository,
            verificationRepository,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        when(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123")).thenReturn(user(1L));
        Mockito.doThrow(new wcwdfu.weasel.user.account.domain.InvalidNicknameException(
            "too_long", "Nickname must not exceed 15 characters."
        )).when(userAccountService).changeNickname(
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.eq("1234567890123456"),
            org.mockito.ArgumentMatchers.eq(NOW)
        );

        assertThatThrownBy(() -> service.updateMe(
            "google-sub-123",
            new UpdateMyProfileRequest("1234567890123456", null)
        )).isInstanceOfSatisfying(AuthApiException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(exception.getDetails()).containsEntry("maxLength", 15);
        });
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
