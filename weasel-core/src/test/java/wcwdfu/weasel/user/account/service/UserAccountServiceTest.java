package wcwdfu.weasel.user.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

class UserAccountServiceTest {

    private final UserAccountRepository repository = mock(UserAccountRepository.class);
    private final UserAccountService service = new UserAccountService(repository);

    @Test
    void createsGoogleUserWithEmailLocalPartAsDefaultNickname() {
        when(repository.findByGoogleSub("google-sub")).thenReturn(Optional.empty());
        when(repository.save(any(UserAccount.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserAccount user = service.upsertGoogleUser(
            "google-sub",
            "chart.trader@example.com",
            true,
            "Google Name",
            null
        );

        assertThat(user.getNickname()).isEqualTo("chart.trader");
        assertThat(user.getName()).isEqualTo("Google Name");
        assertThat(user.getCreditWallet()).isNotNull();
    }

    @Test
    void preservesServiceNicknameWhenGoogleProfileIsRefreshed() {
        UserAccount existing = new UserAccount(
            "google-sub",
            "old@example.com",
            true,
            "custom-nickname",
            "Old Name",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        );
        when(repository.findByGoogleSub("google-sub")).thenReturn(Optional.of(existing));

        UserAccount user = service.upsertGoogleUser(
            "google-sub",
            "new@example.com",
            true,
            "New Google Name",
            "https://example.com/new.png"
        );

        assertThat(user.getNickname()).isEqualTo("custom-nickname");
        assertThat(user.getEmail()).isEqualTo("new@example.com");
        assertThat(user.getName()).isEqualTo("New Google Name");
    }

    @Test
    void truncatesLongEmailLocalPartToFifteenCharacters() {
        when(repository.findByGoogleSub("google-sub")).thenReturn(Optional.empty());
        when(repository.save(any(UserAccount.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserAccount user = service.upsertGoogleUser(
            "google-sub",
            "12345678901234567890@example.com",
            true,
            "Google Name",
            null
        );

        assertThat(user.getNickname()).isEqualTo("123456789012345");
    }

    @Test
    void appendsSuffixWithinFifteenCharactersWhenDefaultNicknameAlreadyExists() {
        when(repository.findByGoogleSub("google-sub")).thenReturn(Optional.empty());
        when(repository.existsByNicknameIgnoreCase("123456789012345")).thenReturn(true);
        when(repository.existsByNicknameIgnoreCase("1234567890123-2")).thenReturn(false);
        when(repository.save(any(UserAccount.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserAccount user = service.upsertGoogleUser(
            "google-sub",
            "12345678901234567890@example.com",
            true,
            "Google Name",
            null
        );

        assertThat(user.getNickname()).isEqualTo("1234567890123-2");
    }

    @Test
    void rejectsCaseInsensitiveDuplicateNickname() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "Current",
            "Google Name",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "id", 1L);
        when(repository.existsByNicknameIgnoreCaseAndIdNot("Chart Master", 1L)).thenReturn(true);

        assertThatThrownBy(() -> service.changeNickname(
            user,
            "Chart Master",
            Instant.parse("2026-08-26T00:00:00Z")
        )).isInstanceOf(DuplicateNicknameException.class);

        assertThat(user.getNickname()).isEqualTo("Current");
    }

    @Test
    void changesAvailableNicknameAndFlushesUniqueConstraint() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "Current",
            "Google Name",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "id", 1L);

        service.changeNickname(user, "Available", Instant.parse("2026-08-26T00:00:00Z"));

        assertThat(user.getNickname()).isEqualTo("Available");
        verify(repository).flush();
    }
}
