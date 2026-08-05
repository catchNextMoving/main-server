package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;
import wcwdfu.weasel.user.account.domain.UserAccount;

class ChartSearchJobServiceTest {

    private final ChartSearchRequestRepository searchRequestRepository =
        org.mockito.Mockito.mock(ChartSearchRequestRepository.class);
    private final ChartSearchResultSetRepository resultSetRepository =
        org.mockito.Mockito.mock(ChartSearchResultSetRepository.class);
    private final ChatThreadRepository threadRepository = org.mockito.Mockito.mock(ChatThreadRepository.class);
    private final ChartSearchStreamService streamService = org.mockito.Mockito.mock(ChartSearchStreamService.class);
    private final ChatAttachmentStorage attachmentStorage = org.mockito.Mockito.mock(ChatAttachmentStorage.class);
    private final SearchEngineClient searchEngineClient = org.mockito.Mockito.mock(SearchEngineClient.class);
    private final ChartSearchExecutionIdentity executionIdentity = new ChartSearchExecutionIdentity();
    private final ChartSearchExecutionProperties executionProperties = new ChartSearchExecutionProperties(120, 100);

    private final ChartSearchJobService service = new ChartSearchJobService(
        searchRequestRepository,
        resultSetRepository,
        threadRepository,
        streamService,
        attachmentStorage,
        searchEngineClient,
        executionIdentity,
        executionProperties,
        new TestTransactionManager()
    );

    @Test
    void startTransitionsAPendingRequestToRunning() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));

        boolean started = service.start(100L);

        assertThat(started).isTrue();
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.RUNNING);
        assertThat(request.getStartedAt()).isNotNull();
        assertThat(request.getLeaseExpiresAt()).isAfter(request.getStartedAt());
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("status", "RUNNING")
            .containsEntry("stage", "ANALYZING_IMAGE");
    }

    @Test
    void failIfActiveReleasesTheLeaseAndDeletesTheAnalysisImage() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));

        boolean failed = service.failIfActive(100L, "SEARCH_QUEUE_REJECTED", "queue full");

        assertThat(failed).isTrue();
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.FAILED);
        assertThat(request.getLeaseExpiresAt()).isNull();
        assertThat(request.getAnalysisImageJson()).containsKey("deletedAt");
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
    }

    @Test
    void needsInputDoesNotOccupyAnExecutionLease() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();

        request.markNeedsInput("SEARCH_NEEDS_INPUT", "Missing chart metadata.");

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT);
        assertThat(request.getLeaseExpiresAt()).isNull();
    }

    @Test
    void completeWithSearchEngineShouldUseAnalysisImageAndMarkItDeleted() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(inputPatternResponse());
        when(searchEngineClient.results(any())).thenReturn(resultsResponse());
        when(resultSetRepository.findBySearchRequestId(100L)).thenReturn(Optional.empty());

        service.completeWithSearchEngine(100L);

        verify(attachmentStorage).load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L);
        verify(attachmentStorage, never()).load(
            eq("LOCAL"),
            eq("chat-attachments/test/display.jpg"),
            eq("image/jpeg"),
            eq(111L)
        );
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.SUCCEEDED);
        assertThat(request.getAnalysisImageJson()).containsKey("deletedAt");
        assertThat(request.getInputPatternJson().extractionMethod())
            .isEqualTo("database_with_image_tail");
        assertThat(request.getSearchContextJson())
            .containsEntry("querySource", "db_ohlcv_with_image_tail");
        assertThat(request.getAssistantMessage().getContentJson())
            .extractingByKey("inputPattern")
            .isInstanceOfSatisfying(
                ChartSearchInputPattern.class,
                pattern -> assertThat(pattern.extractionMethod()).isEqualTo("database_with_image_tail")
            );

        ArgumentCaptor<SearchEngineResultsRequest> resultsRequestCaptor =
            ArgumentCaptor.forClass(SearchEngineResultsRequest.class);
        verify(searchEngineClient).results(resultsRequestCaptor.capture());
        assertThat(resultsRequestCaptor.getValue().inputPattern().extractionMethod())
            .isEqualTo("database_with_image_tail");
        assertThat(resultsRequestCaptor.getValue().searchContext())
            .containsEntry("querySource", "db_ohlcv_with_image_tail");

        ArgumentCaptor<ChartSearchStreamEvent> eventCaptor = ArgumentCaptor.forClass(ChartSearchStreamEvent.class);
        verify(streamService, atLeastOnce()).publish(eq(1L), eq(10L), eventCaptor.capture());
        assertThat(eventCaptor.getAllValues())
            .anySatisfy(event -> assertThat(event.assistantContentJson())
                .extractingByKey("inputPattern")
                .isInstanceOfSatisfying(
                    ChartSearchInputPattern.class,
                    pattern -> assertThat(pattern.extractionMethod()).isEqualTo("database_with_image_tail")
                ));
    }

    private ChartSearchRequest runningRequestWithAnalysisImage() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        Instant startedAt = Instant.parse("2026-01-01T00:03:00Z");
        request.markRunning(
            executionIdentity.ownerId(),
            startedAt,
            executionProperties.leaseExpiresAt(startedAt)
        );
        return request;
    }

    private ChartSearchRequest pendingRequestWithAnalysisImage() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "user",
            "User",
            null,
            Instant.parse("2026-01-01T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "id", 1L);

        ChatThread thread = new ChatThread(user, "Chart search");
        ReflectionTestUtils.setField(thread, "id", 10L);

        ChatMessage userMessage = new ChatMessage(
            thread,
            user,
            ChatMessageRole.USER,
            "find similar",
            Map.of()
        );
        ReflectionTestUtils.setField(userMessage, "id", 20L);
        ReflectionTestUtils.setField(userMessage, "createdAt", Instant.parse("2026-01-01T00:01:00Z"));

        ChatMessage assistantMessage = new ChatMessage(
            thread,
            null,
            ChatMessageRole.ASSISTANT,
            "Searching similar historical chart windows.",
            Map.of()
        );
        ReflectionTestUtils.setField(assistantMessage, "id", 21L);
        ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-01-01T00:02:00Z"));

        ChatAttachment attachment = new ChatAttachment(
            userMessage,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "display.jpg",
            "image/jpeg",
            111L,
            640,
            360,
            "display-sha256",
            Map.of()
        );
        ReflectionTestUtils.setField(attachment, "id", 30L);

        ChartSearchRequest request = new ChartSearchRequest(
            user,
            thread,
            userMessage,
            attachment,
            ChartSearchMode.IMAGE_ONLY,
            null,
            ChartSearchAssetScope.ANY_ASSET_CLASS,
            ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME,
            null,
            ChartSearchSymbolMode.ANY_SYMBOL,
            null,
            null,
            1500,
            0,
            Map.of("searchProfile", "fixed_window")
        );
        ReflectionTestUtils.setField(request, "id", 100L);
        request.attachAssistantMessage(assistantMessage);
        request.attachAnalysisImage(Map.of(
            "storageProvider", "LOCAL",
            "storageKey", "analysis-images/test/analysis.jpg",
            "filename", "analysis.jpg",
            "mimeType", "image/jpeg",
            "fileSizeBytes", 3L,
            "width", 640,
            "height", 360,
            "sha256", "analysis-sha256"
        ));
        Instant reservedAt = Instant.parse("2026-01-01T00:02:30Z");
        request.reserveExecution(executionIdentity.ownerId(), executionProperties.leaseExpiresAt(reservedAt));
        return request;
    }

    private SearchEngineSearchResponse inputPatternResponse() {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "db_ohlcv_with_image_tail",
            inputPattern(),
            null,
            Map.of(
                "featureVersion", "chart-window-v1",
                "querySource", "db_ohlcv_with_image_tail"
            ),
            null,
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private SearchEngineSearchResponse resultsResponse() {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            Map.of("status", "succeeded", "resultCount", 0, "results", List.of()),
            null,
            null,
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private ChartSearchInputPattern inputPattern() {
        return new ChartSearchInputPattern(
            "crypto",
            "BINANCE_USDT_FUTURES",
            "BTCUSDT",
            "BINANCE",
            "1h",
            "perpetual",
            "binance",
            1,
            1.0,
            "database_with_image_tail",
            List.of(Map.of("x", 0, "y", 0.22))
        );
    }

    private static final class TestTransactionManager implements PlatformTransactionManager {

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
