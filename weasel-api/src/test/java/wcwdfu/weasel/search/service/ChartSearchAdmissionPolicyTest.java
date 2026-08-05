package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

class ChartSearchAdmissionPolicyTest {

    private final UserAccountRepository userAccountRepository =
        org.mockito.Mockito.mock(UserAccountRepository.class);
    private final ChartSearchRequestRepository searchRequestRepository =
        org.mockito.Mockito.mock(ChartSearchRequestRepository.class);
    private final ChartSearchAdmissionPolicy policy = new ChartSearchAdmissionPolicy(
        userAccountRepository,
        searchRequestRepository
    );

    @Test
    void rejectsAnotherActiveSearchInTheSameThread() {
        when(userAccountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(org.mockito.Mockito.mock(UserAccount.class)));
        when(searchRequestRepository.existsByThreadIdAndStatusIn(org.mockito.ArgumentMatchers.eq(10L), anyCollection()))
            .thenReturn(true);

        assertThatThrownBy(() -> policy.assertCanStart(1L, 10L))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                org.assertj.core.api.Assertions.assertThat(exception.getCode())
                    .isEqualTo("CHAT_THREAD_SEARCH_ALREADY_RUNNING");
                org.assertj.core.api.Assertions.assertThat(exception.getStatus().value()).isEqualTo(409);
            });

        verify(searchRequestRepository, never()).countByUserAccountIdAndStatusIn(
            org.mockito.ArgumentMatchers.anyLong(),
            anyCollection()
        );
    }

    @Test
    void rejectsTheThirdActiveThreadForTheSameUser() {
        when(userAccountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(org.mockito.Mockito.mock(UserAccount.class)));
        when(searchRequestRepository.existsByThreadIdAndStatusIn(org.mockito.ArgumentMatchers.eq(30L), anyCollection()))
            .thenReturn(false);
        when(searchRequestRepository.countByUserAccountIdAndStatusIn(org.mockito.ArgumentMatchers.eq(1L), anyCollection()))
            .thenReturn(2L);

        assertThatThrownBy(() -> policy.assertCanStart(1L, 30L))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                org.assertj.core.api.Assertions.assertThat(exception.getCode())
                    .isEqualTo("ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED");
                org.assertj.core.api.Assertions.assertThat(exception.getDetails())
                    .containsEntry("maxConcurrentSearches", 2);
            });
    }

    @Test
    void allowsASecondActiveSearchInAnotherThread() {
        when(userAccountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(org.mockito.Mockito.mock(UserAccount.class)));
        when(searchRequestRepository.existsByThreadIdAndStatusIn(org.mockito.ArgumentMatchers.eq(20L), anyCollection()))
            .thenReturn(false);
        when(searchRequestRepository.countByUserAccountIdAndStatusIn(org.mockito.ArgumentMatchers.eq(1L), anyCollection()))
            .thenReturn(1L);

        policy.assertCanStart(1L, 20L);

        verify(searchRequestRepository).countByUserAccountIdAndStatusIn(
            org.mockito.ArgumentMatchers.eq(1L),
            anyCollection()
        );
    }
}
