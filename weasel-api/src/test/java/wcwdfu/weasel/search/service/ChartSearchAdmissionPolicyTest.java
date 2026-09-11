package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.ChartSearchRateLimitProperties;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

class ChartSearchAdmissionPolicyTest {

    private static final Instant NOW = Instant.parse("2026-09-05T04:30:00Z");
    private final UserAccountRepository userAccountRepository = mock(UserAccountRepository.class);
    private final ChartSearchRequestRepository searchRequestRepository = mock(ChartSearchRequestRepository.class);
    private final UserAccount user = mock(UserAccount.class);
    private final ChartSearchAdmissionPolicy policy = policy(20, 3600);

    @BeforeEach
    void setUp() {
        when(userAccountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(user));
        when(user.getRole()).thenReturn(UserRole.USER);
    }

    @Test
    void rejectsAnotherActiveSearchInTheSameThread() {
        when(searchRequestRepository.existsByThreadIdAndStatusIn(eq(10L), anyCollection())).thenReturn(true);

        assertThatThrownBy(() -> policy.assertCanStart(1L, 10L))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("CHAT_THREAD_SEARCH_ALREADY_RUNNING");
                assertThat(exception.getStatus().value()).isEqualTo(409);
            });

        verify(searchRequestRepository, never()).countByUserAccountIdAndStatusIn(eq(1L), anyCollection());
        verifyQuotaNotChecked();
    }

    @Test
    void rejectsTheThirdActiveThreadForTheSameUserIncludingAdmins() {
        when(user.getRole()).thenReturn(UserRole.ADMIN);
        when(searchRequestRepository.countByUserAccountIdAndStatusIn(eq(1L), anyCollection())).thenReturn(2L);

        assertThatThrownBy(() -> policy.assertCanStart(1L, 30L))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED");
                assertThat(exception.getDetails()).containsEntry("maxConcurrentSearches", 2);
            });
        verifyQuotaNotChecked();
    }

    @Test
    void allowsTheTwentiethSearchAndASecondActiveSearch() {
        when(searchRequestRepository.countByUserAccountIdAndStatusIn(eq(1L), anyCollection())).thenReturn(1L);
        recentStarts(Collections.nCopies(19, NOW.minusSeconds(60)));

        policy.assertCanStart(1L, 20L);

        verify(searchRequestRepository).findRecentCreatedAtByUserId(
            1L, NOW.minusSeconds(3600), PageRequest.of(0, 20)
        );
    }

    @Test
    void rejectsTheTwentyFirstSearchWithRoundedUpWaitTime() {
        recentStarts(Collections.nCopies(20, NOW.minusSeconds(3590).plusNanos(1)));

        assertThatThrownBy(() -> policy.assertCanStart(1L, 20L))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus().value()).isEqualTo(429);
                assertThat(exception.getCode()).isEqualTo("ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED");
                assertThat(exception.getDetails())
                    .containsEntry("maxRequests", 20)
                    .containsEntry("windowSeconds", 3600L)
                    .containsEntry("retryAfterSeconds", 11L);
            });
    }

    @Test
    void usesTheLimitThNewestRequestWhenTheConfiguredLimitWasLowered() {
        ChartSearchAdmissionPolicy loweredLimit = policy(2, 60);
        when(searchRequestRepository.findRecentCreatedAtByUserId(1L, NOW.minusSeconds(60), PageRequest.of(0, 2)))
            .thenReturn(List.of(NOW.minusSeconds(5), NOW.minusSeconds(10)));

        assertThatThrownBy(() -> loweredLimit.assertCanStart(1L, 20L))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> assertThat(exception.getDetails())
                .containsEntry("maxRequests", 2)
                .containsEntry("windowSeconds", 60L)
                .containsEntry("retryAfterSeconds", 50L));
    }

    @Test
    void adminsDoNotQueryTheHourlyQuota() {
        when(user.getRole()).thenReturn(UserRole.ADMIN);

        policy.assertCanStart(1L, 20L);

        verifyQuotaNotChecked();
    }

    private void recentStarts(List<Instant> starts) {
        when(searchRequestRepository.findRecentCreatedAtByUserId(
            1L, NOW.minusSeconds(3600), PageRequest.of(0, 20)
        )).thenReturn(starts);
    }

    private void verifyQuotaNotChecked() {
        verify(searchRequestRepository, never()).findRecentCreatedAtByUserId(
            org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    private ChartSearchAdmissionPolicy policy(int limit, long windowSeconds) {
        return new ChartSearchAdmissionPolicy(
            userAccountRepository, searchRequestRepository,
            new ChartSearchRateLimitProperties(limit, windowSeconds), Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }
}
