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

    @Test
    void failedStatusReturnsTheSamePersistedPublicCodeInPolling() {
        UserAccount user = mock(UserAccount.class);
        ChartSearchRequest request = mock(ChartSearchRequest.class);
        ChatThread thread = mock(ChatThread.class);
        ChatMessage userMessage = mock(ChatMessage.class);
        ChatMessage assistantMessage = mock(ChatMessage.class);
        var content = new java.util.LinkedHashMap<String, Object>();
        content.put("status", "FAILED");
        content.put("message", null);
        content.put("errorCode", "SEARCH_ENGINE_UNAVAILABLE");

        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(user.getId()).thenReturn(1L);
        when(searchRequestRepository.findByIdAndUserAccountId(100L, 1L)).thenReturn(Optional.of(request));
        when(request.getId()).thenReturn(100L);
        when(request.getThread()).thenReturn(thread);
        when(thread.getId()).thenReturn(10L);
        when(request.getUserMessage()).thenReturn(userMessage);
        when(userMessage.getId()).thenReturn(20L);
        when(request.getAssistantMessage()).thenReturn(assistantMessage);
        when(assistantMessage.getId()).thenReturn(30L);
        when(assistantMessage.getContentJson()).thenReturn(content);
        when(request.getStatus()).thenReturn(ChartSearchRequestStatus.FAILED);
        when(request.getStage()).thenReturn(ChartSearchStage.FAILED);
        when(request.getSearchMode()).thenReturn(ChartSearchMode.IMAGE_ONLY);
        when(request.getErrorCode()).thenReturn("SEARCH_ENGINE_UNAVAILABLE");
        when(request.getErrorMessage()).thenReturn(
            "Search engine reported market_symbol_lookup_failed: internal database failure."
        );
        when(request.getCreatedAt()).thenReturn(Instant.parse("2026-09-17T20:57:32Z"));
        when(request.getCompletedAt()).thenReturn(Instant.parse("2026-09-17T20:57:33Z"));

        ChartSearchStatusResponse response = service.requestStatus("google-sub", 100L);

        assertThat(response.errorCode()).isEqualTo("SEARCH_ENGINE_UNAVAILABLE");
        assertThat(response.assistantContentJson())
            .containsEntry("errorCode", response.errorCode())
            .doesNotContainKey("errorMessage");
        assertThat(response.errorMessage()).isNull();
    }

    @Test
    void imageReplacementIsPreservedInPollingAndReconnectSnapshots() {
        UserAccount user = mock(UserAccount.class);
        ChartSearchRequest request = mock(ChartSearchRequest.class);
        ChatThread thread = mock(ChatThread.class);
        ChatMessage userMessage = mock(ChatMessage.class);
        ChatMessage assistantMessage = mock(ChatMessage.class);
        var content = java.util.Map.<String, Object>of(
            "status", "NEEDS_INPUT", "errorCode", "IMAGE_REPLACEMENT_REQUIRED",
            "missingFields", java.util.List.of("image"),
            "warnings", java.util.List.of(java.util.Map.of("code", "image_replacement_required"))
        );
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(user.getId()).thenReturn(1L);
        when(searchRequestRepository.findByIdAndUserAccountId(100L, 1L)).thenReturn(Optional.of(request));
        when(threadRepository.findByIdAndUserAccountIdAndStatusNot(
            10L, 1L, wcwdfu.weasel.chat.domain.ChatThreadStatus.DELETED
        )).thenReturn(Optional.of(thread));
        when(searchRequestRepository.findByThreadIdOrderByCreatedAtDescIdDesc(
            org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any()
        )).thenReturn(java.util.List.of(request));
        when(request.getId()).thenReturn(100L);
        when(request.getThread()).thenReturn(thread);
        when(thread.getId()).thenReturn(10L);
        when(request.getUserMessage()).thenReturn(userMessage);
        when(request.getAssistantMessage()).thenReturn(assistantMessage);
        when(assistantMessage.getContentJson()).thenReturn(content);
        when(request.getStatus()).thenReturn(ChartSearchRequestStatus.NEEDS_INPUT);
        when(request.getStage()).thenReturn(ChartSearchStage.ANALYZING_IMAGE);
        when(request.getSearchMode()).thenReturn(ChartSearchMode.IMAGE_ONLY);
        when(request.getErrorCode()).thenReturn("IMAGE_REPLACEMENT_REQUIRED");
        when(request.getErrorMessage()).thenReturn("Internal image replacement diagnostic.");
        when(request.getCreatedAt()).thenReturn(Instant.now());
        when(request.getCompletedAt()).thenReturn(Instant.now());

        ChartSearchStatusResponse response = service.requestStatus("google-sub", 100L);

        assertThat(response.status()).isEqualTo("NEEDS_INPUT");
        assertThat(response.errorCode()).isEqualTo("IMAGE_REPLACEMENT_REQUIRED");
        assertThat(response.errorMessage()).isNull();
        assertThat(response.assistantContentJson()).isEqualTo(content);
        assertThat(service.threadSnapshot("google-sub", 10L).requests()).containsExactly(response);
    }
}
