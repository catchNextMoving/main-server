package wcwdfu.weasel.admin.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.UserRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

class AdminUserDirectoryServiceTest {

    private final AdminUserDirectoryRepository repository = mock(AdminUserDirectoryRepository.class);
    private final UserAccountTierService accountTierService = mock(UserAccountTierService.class);
    private final TradingJournalPolicyService journalPolicyService = mock(TradingJournalPolicyService.class);
    private final AdminUserDirectoryService service = new AdminUserDirectoryService(
        repository, accountTierService, journalPolicyService
    );

    @Test
    void trimsQueryAndResolvesSearchAndJournalTiersIndependently() {
        UserRecord user = new UserRecord(7L, "user@example.com", "nick", "Name", UserRole.USER);
        when(repository.count("user")).thenReturn(1L);
        when(repository.findPage("user", 20, 0L)).thenReturn(List.of(user));
        when(accountTierService.resolve(7L)).thenReturn(AccountTier.PAID);
        when(journalPolicyService.resolve(7L)).thenReturn(
            new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000)
        );

        var result = service.users("  user  ", 1, 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.searchAccountTier()).isEqualTo(AccountTier.PAID);
            assertThat(item.effectiveJournalTier()).isEqualTo(JournalTier.FREE);
        });
        verify(accountTierService).resolve(7L);
        verify(journalPolicyService).resolve(7L);
    }

    @Test
    void blankQueryListsAllAndPageBeyondTheEndIsEmpty() {
        when(repository.count(null)).thenReturn(3L);

        var result = service.users("  ", 3, 2);

        assertThat(result.items()).isEmpty();
        assertThat(result.totalItems()).isEqualTo(3);
        assertThat(result.totalPages()).isEqualTo(2);
        assertThat(result.hasPrevious()).isTrue();
        assertThat(result.hasNext()).isFalse();
    }

    @Test
    void validatesPageAndSizeBeforeRepositoryAccess() {
        assertInvalid(() -> service.users(null, 0, 20), "page must be at least 1.");
        assertInvalid(() -> service.users(null, 1, 0), "size must be between 1 and 100.");
        assertInvalid(() -> service.users(null, 1, 101), "size must be between 1 and 100.");
    }

    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String message) {
        assertThatThrownBy(callable)
            .isInstanceOfSatisfying(AdminUserDirectoryApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("ADMIN_USER_INVALID_REQUEST");
                assertThat(exception.getMessage()).isEqualTo(message);
            });
    }
}
