package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.domain.ChartSearchStage;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

class ChartSearchQueryServiceTest {

    private final UserAccountService userAccountService = mock(UserAccountService.class);
    private final ChartSearchRequestRepository searchRequestRepository = mock(ChartSearchRequestRepository.class);
    private final ChatThreadRepository threadRepository = mock(ChatThreadRepository.class);
    private final ChartSearchQueryService service = new ChartSearchQueryService(
        userAccountService,
        searchRequestRepository,
        threadRepository
    );

    @Test
    void failedStatusDoesNotExposeTheInternalErrorMessage() {
        UserAccount user = mock(UserAccount.class);
        ChartSearchRequest request = mock(ChartSearchRequest.class);
        ChatThread thread = mock(ChatThread.class);
        ChatMessage userMessage = mock(ChatMessage.class);
        Instant createdAt = Instant.parse("2026-08-24T00:00:00Z");
        Instant completedAt = Instant.parse("2026-08-24T00:00:01Z");

        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(user.getId()).thenReturn(1L);
        when(searchRequestRepository.findByIdAndUserAccountId(100L, 1L)).thenReturn(Optional.of(request));
        when(request.getId()).thenReturn(100L);
        when(request.getThread()).thenReturn(thread);
        when(thread.getId()).thenReturn(10L);
        when(request.getUserMessage()).thenReturn(userMessage);
        when(userMessage.getId()).thenReturn(20L);
        when(request.getStatus()).thenReturn(ChartSearchRequestStatus.FAILED);
        when(request.getStage()).thenReturn(ChartSearchStage.FAILED);
        when(request.getSearchMode()).thenReturn(ChartSearchMode.IMAGE_ONLY);
        when(request.getErrorCode()).thenReturn("market_data_lookup_failed");
        when(request.getErrorMessage()).thenReturn("Required market candle data could not be loaded.");
        when(request.getCreatedAt()).thenReturn(createdAt);
        when(request.getCompletedAt()).thenReturn(completedAt);

        ChartSearchStatusResponse response = service.requestStatus("google-sub", 100L);

        assertThat(response.errorCode()).isEqualTo("UNKNOWN_SEARCH_ERROR");
        assertThat(response.errorMessage()).isNull();
    }
}
