package wcwdfu.weasel.admin.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.ActivityCounts;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.StatisticsRecord;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.UserRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

class AdminUserDirectoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-28T03:00:00Z");

    private final AdminUserDirectoryRepository repository = mock(AdminUserDirectoryRepository.class);
    private final UserAccountTierService accountTierService = mock(UserAccountTierService.class);
    private final TradingJournalPolicyService journalPolicyService = mock(TradingJournalPolicyService.class);
    private final AdminUserDirectoryService service = new AdminUserDirectoryService(
        repository, accountTierService, journalPolicyService, Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void batchesOnlyPageUsersAndResolvesIndependentTiersAndZeroActivity() {
        UserRecord user = user(7L);
        UserRecord inactive = user(8L);
        when(repository.count("user", null, null)).thenReturn(2L);
        when(repository.findPage("user", 20, 0L, null, null)).thenReturn(List.of(user, inactive));
        when(accountTierService.resolveAll(List.of(7L, 8L), NOW)).thenReturn(
            Map.of(7L, AccountTier.PAID, 8L, AccountTier.FREE)
        );
        when(journalPolicyService.resolveAll(Map.of(7L, UserRole.USER, 8L, UserRole.USER), NOW)).thenReturn(
            Map.of(7L, freePolicy(), 8L, freePolicy())
        );
        when(repository.findActivityCounts(List.of(7L, 8L))).thenReturn(
            Map.of(7L, new ActivityCounts(9, 2, 3))
        );

        var result = service.users("  user  ", 1, 20, null, null);

        assertThat(result.items()).extracting(item -> item.userId()).containsExactly(7L, 8L);
        var first = result.items().getFirst();
        assertThat(first.searchAccountTier()).isEqualTo(AccountTier.PAID);
        assertThat(first.effectiveJournalTier()).isEqualTo(JournalTier.FREE);
        assertThat(first.createdAt()).isEqualTo(NOW.minusSeconds(3600));
        assertThat(first.lastLoginAt()).isEqualTo(NOW);
        assertThat(first.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(first.searchRequestCount()).isEqualTo(9);
        assertThat(first.communityPostCount()).isEqualTo(2);
        assertThat(first.communityCommentCount()).isEqualTo(3);
        var second = result.items().getLast();
        assertThat(second.searchRequestCount()).isZero();
        assertThat(second.communityPostCount()).isZero();
        assertThat(second.communityCommentCount()).isZero();
        verify(accountTierService).resolveAll(List.of(7L, 8L), NOW);
        verify(journalPolicyService).resolveAll(Map.of(7L, UserRole.USER, 8L, UserRole.USER), NOW);
        verify(repository).findActivityCounts(List.of(7L, 8L));
    }

    @Test
    void blankQueryListsAllAndPageBeyondTheEndIsEmpty() {
        when(repository.count(null, null, null)).thenReturn(3L);

        var result = service.users("  ", 3, 2, null, null);

        assertThat(result.items()).isEmpty();
        assertThat(result.totalItems()).isEqualTo(3);
        assertThat(result.totalPages()).isEqualTo(2);
        assertThat(result.hasPrevious()).isTrue();
        assertThat(result.hasNext()).isFalse();
        verifyNoInteractions(accountTierService, journalPolicyService);
    }

    @Test
    void statisticsUsesOneClockInstantAndPreservesLongCounts() {
        when(repository.statistics(NOW)).thenReturn(new StatisticsRecord(3_000_000_000L, 10, 20, 4));

        var result = service.statistics();

        assertThat(result.asOf()).isEqualTo(NOW);
        assertThat(result.totalUserCount()).isEqualTo(3_000_000_000L);
        assertThat(result.loginUserCountLast7Days()).isEqualTo(10);
        assertThat(result.loginUserCountLast30Days()).isEqualTo(20);
        assertThat(result.newUserCountLast7Days()).isEqualTo(4);
        verifyNoInteractions(accountTierService, journalPolicyService);
    }

    @Test
    void loginPeriodAppliesToFilteredTotalAndPageBeforeActivityQueries() {
        Instant from = NOW.minusSeconds(7 * 24 * 3600);
        when(repository.count("user", from, NOW)).thenReturn(23L);
        when(repository.findPage("user", 20, 20L, from, NOW)).thenReturn(List.of(user(7L)));
        when(accountTierService.resolveAll(List.of(7L), NOW)).thenReturn(Map.of(7L, AccountTier.FREE));
        when(journalPolicyService.resolveAll(Map.of(7L, UserRole.USER), NOW)).thenReturn(Map.of(7L, freePolicy()));

        var result = service.users(" user ", 2, 20, from, NOW);

        assertThat(result.totalItems()).isEqualTo(23);
        assertThat(result.totalPages()).isEqualTo(2);
        assertThat(result.hasPrevious()).isTrue();
        assertThat(result.hasNext()).isFalse();
        assertThat(result.items()).extracting(item -> item.userId()).containsExactly(7L);
        verify(repository).findPage("user", 20, 20L, from, NOW);
        verify(repository).findActivityCounts(List.of(7L));
    }

    @Test
    void loginFromWithoutToUsesServerNowAsUpperBound() {
        Instant from = NOW.minusSeconds(7 * 24 * 3600);

        assertThat(service.users(null, 1, 20, from, null).items()).isEmpty();

        verify(repository).count(null, from, NOW);
        verifyNoInteractions(accountTierService, journalPolicyService);
    }

    @Test
    void loginToWithoutFromDoesNotAddALowerBound() {
        assertThat(service.users(null, 1, 20, null, NOW.minusSeconds(1)).items()).isEmpty();

        verify(repository).count(null, null, NOW.minusSeconds(1));
        verifyNoInteractions(accountTierService, journalPolicyService);
    }

    @Test
    void reversedLoginPeriodIsRejectedBeforeRepositoryAccess() {
        assertInvalid(() -> service.users(null, 1, 20, NOW, NOW.minusSeconds(1)),
            "lastLoginFrom must not be after lastLoginTo.");
        assertInvalid(() -> service.users(null, 1, 20, NOW.plusSeconds(1), null),
            "lastLoginFrom must not be after lastLoginTo.");
        verifyNoInteractions(repository, accountTierService, journalPolicyService);
    }

    @Test
    void validatesPageAndSizeBeforeRepositoryAccess() {
        assertInvalid(() -> service.users(null, 0, 20, null, null), "page must be at least 1.");
        assertInvalid(() -> service.users(null, 1, 0, null, null), "size must be between 1 and 100.");
        assertInvalid(() -> service.users(null, 1, 101, null, null), "size must be between 1 and 100.");
    }

    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String message) {
        assertThatThrownBy(callable)
            .isInstanceOfSatisfying(AdminUserDirectoryApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("ADMIN_USER_INVALID_REQUEST");
                assertThat(exception.getMessage()).isEqualTo(message);
            });
    }

    private UserRecord user(long id) {
        return new UserRecord(
            id, "user" + id + "@example.com", "nick" + id, "Name", UserRole.USER,
            UserStatus.ACTIVE, NOW.minusSeconds(3600), NOW
        );
    }

    private JournalPolicy freePolicy() {
        return new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000);
    }
}
