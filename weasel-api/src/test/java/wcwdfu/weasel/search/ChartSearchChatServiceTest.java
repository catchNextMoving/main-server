package wcwdfu.weasel.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.chat.storage.StoredImageVariant;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.service.ChartSearchAdmissionPolicy;
import wcwdfu.weasel.search.service.ChartSearchChatService;
import wcwdfu.weasel.search.service.ChartSearchJobLauncher;
import wcwdfu.weasel.search.service.ChartSearchStreamService;
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

class ChartSearchChatServiceTest {

    private final ChartSearchRequestRepository searchRequestRepository =
        org.mockito.Mockito.mock(ChartSearchRequestRepository.class);
    private final ChatMessageRepository messageRepository = org.mockito.Mockito.mock(ChatMessageRepository.class);
    private final ChartSearchJobLauncher jobLauncher = org.mockito.Mockito.mock(ChartSearchJobLauncher.class);
    private final ChartSearchStreamService streamService = org.mockito.Mockito.mock(ChartSearchStreamService.class);
    private final ChartSearchAdmissionPolicy admissionPolicy = org.mockito.Mockito.mock(ChartSearchAdmissionPolicy.class);
    private final UserAccountTierService accountTierService = org.mockito.Mockito.mock(UserAccountTierService.class);
    private final SearchEngineAvailabilityService engineAvailabilityService =
        org.mockito.Mockito.mock(SearchEngineAvailabilityService.class);
    private final ChartSearchExecutionIdentity executionIdentity = new ChartSearchExecutionIdentity();
    private final ChartSearchExecutionProperties executionProperties = new ChartSearchExecutionProperties(120, 100);

    {
        when(engineAvailabilityService.resolve(
            any(),
            org.mockito.ArgumentMatchers.nullable(String.class)
        )).thenReturn("v1");
    }

    @Test
    void searchSettingsDefaultAssetScopeIsAnyAssetClass() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(100L, 200L);

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            null,
            List.of(attachment),
            List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        ChartSearchRequest request = captor.getValue();
        assertThat(request.getAccountTier()).isEqualTo(AccountTier.FREE);
        assertThat(request.getAssetScope()).isEqualTo(ChartSearchAssetScope.ANY_ASSET_CLASS);
        assertThat(request.getSearchSettingsJson()).containsEntry("assetScope", "ANY_ASSET_CLASS");
        assertThat(request.getSearchSettingsJson()).containsEntry("searchProfile", "fixed_window");
        assertThat(request.getSearchSettingsJson()).containsEntry("productFormScope", "ANY");
        assertThat(request.getAnalysisImageJson()).containsEntry("storageKey", "analysis-images/test/analysis.jpg");
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.PENDING);
        assertThat(request.getExecutionOwner()).isEqualTo(executionIdentity.ownerId());
        assertThat(request.getLeaseExpiresAt()).isNotNull();
        ArgumentCaptor<ChatMessage> messageCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageRepository).saveAndFlush(messageCaptor.capture());
        assertThat(messageCaptor.getValue().getContentJson())
            .containsEntry("status", "RUNNING")
            .containsEntry("stage", "REQUEST_ACCEPTED")
            .containsEntry("searchEngineVersion", "v1")
            .containsEntry("inputPattern", null)
            .containsEntry("resultSet", null);
        verify(admissionPolicy).assertCanStart(1L, 10L);
        verify(jobLauncher).launch(100L);
    }

    @Test
    void searchSettingsAcceptsFixedWindowSearchProfile() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(101L, 201L);

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            Map.of("searchPreferences", Map.of(
                "searchProfile", "fixed_window",
                "productFormScope", "SAME_PRODUCT_FORM"
            )),
            List.of(attachment),
            List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getSearchSettingsJson()).containsEntry("searchProfile", "fixed_window");
        assertThat(captor.getValue().getSearchSettingsJson())
            .containsEntry("instrumentTypeScope", "ANY")
            .containsEntry("productFormScope", "SAME_PRODUCT_FORM");
        verify(jobLauncher).launch(101L);
    }

    @Test
    void searchSettingsPreserveKnownSourceChartForInitialEngineRequest() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(103L, 203L);
        Map<String, Object> sourceChart = sourceChart();

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            Map.of("sourceChart", sourceChart),
            List.of(attachment),
            List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getSearchSettingsJson())
            .containsEntry("sourceChart", sourceChart);
        verify(jobLauncher).launch(103L);
    }

    @Test
    void searchSettingsRejectsUnsupportedSearchProfile() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(102L, 202L);

        assertThatThrownBy(() -> service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            Map.of("searchPreferences", Map.of("searchProfile", "multi_scale")),
            List.of(attachment),
            List.of(storedAttachment())
        ))
            .isInstanceOf(ChatApiException.class)
            .hasMessage("Unsupported searchProfile. Supported values: fixed_window.")
            .satisfies(exception -> {
                ChatApiException apiException = (ChatApiException) exception;
                assertThat(apiException.getCode()).isEqualTo("CHAT_SEARCH_INVALID_PREFERENCE");
                assertThat(apiException.getDetails()).containsEntry("field", "searchProfile");
                assertThat(apiException.getDetails()).containsEntry("value", "multi_scale");
            });
    }

    @ParameterizedTest
    @EnumSource(AccountTier.class)
    void capturesServerResolvedTierInsteadOfClientSuppliedTier(AccountTier tier) {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository, messageRepository, jobLauncher, streamService,
            admissionPolicy, accountTierService, executionIdentity, executionProperties, engineAvailabilityService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        stubSearchPersistence(100L, 200L);
        when(accountTierService.resolve(1L)).thenReturn(tier);
        String forgedTier = tier == AccountTier.FREE ? "PAID" : "FREE";

        service.createAssistantMessageIfSearch(
            user, thread, userMessage, "find similar patterns",
            Map.of("account_tier", forgedTier, "accountTier", forgedTier,
                "searchPreferences", Map.of("account_tier", forgedTier, "accountTier", forgedTier)),
            List.of(attachment(userMessage)), List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getAccountTier()).isEqualTo(tier);
        assertThat(captor.getValue().getSearchSettingsJson()).doesNotContainKeys("account_tier", "accountTier");
        verify(accountTierService).resolve(1L);
    }

    @Test
    void persistsServerAuthorizedEngineForTheWholeSearchLifecycle() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository, messageRepository, jobLauncher, streamService,
            admissionPolicy, accountTierService, executionIdentity, executionProperties, engineAvailabilityService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        stubSearchPersistence(104L, 204L);
        when(engineAvailabilityService.resolve(
            user,
            "candidate"
        )).thenReturn("candidate");

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "find similar patterns",
            Map.of("searchPreferences", Map.of("searchEngineVersion", "candidate")),
            List.of(attachment(userMessage)),
            List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getSearchEngineId()).isEqualTo("candidate");
        assertThat(captor.getValue().getSearchSettingsJson()).containsEntry("searchEngineVersion", "candidate");
    }

    private void stubSearchPersistence(long requestId, long assistantMessageId) {
        when(accountTierService.resolve(1L)).thenReturn(AccountTier.FREE);
        when(searchRequestRepository.saveAndFlush(any(ChartSearchRequest.class))).thenAnswer(invocation -> {
            ChartSearchRequest request = invocation.getArgument(0);
            ReflectionTestUtils.setField(request, "id", requestId);
            return request;
        });
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage assistantMessage = invocation.getArgument(0);
            ReflectionTestUtils.setField(assistantMessage, "id", assistantMessageId);
            ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
            return assistantMessage;
        });
    }

    private Map<String, Object> sourceChart() {
        Map<String, Object> sourceChart = new LinkedHashMap<>();
        sourceChart.put("sourceType", "image");
        sourceChart.put("assetClass", "stock");
        sourceChart.put("instrumentName", "온코닉테라퓨틱스");
        sourceChart.put("symbol", null);
        sourceChart.put("exchange", "KRX");
        sourceChart.put("interval", "1d");
        sourceChart.put("dateRange", Map.of(
            "start_time", "2025-08-07T00:00:00+09:00",
            "end_time", "2026-08-06T00:00:00+09:00"
        ));
        return sourceChart;
    }

    private UserAccount user() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", 1L);
        return user;
    }

    private ChatThread thread(UserAccount user) {
        ChatThread thread = new ChatThread(user, "thread");
        ReflectionTestUtils.setField(thread, "id", 10L);
        return thread;
    }

    private ChatMessage message(ChatThread thread, UserAccount user) {
        ChatMessage message = new ChatMessage(thread, user, ChatMessageRole.USER, "", null);
        ReflectionTestUtils.setField(message, "id", 20L);
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
        return message;
    }

    private ChatAttachment attachment(ChatMessage message) {
        ChatAttachment attachment = new ChatAttachment(
            message,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            null
        );
        ReflectionTestUtils.setField(attachment, "id", 30L);
        return attachment;
    }

    private StoredChatAttachment storedAttachment() {
        return new StoredChatAttachment(
            "IMAGE",
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            Map.of(),
            List.of(
                "chat-attachments/test/display.jpg",
                "chat-attachments/test/preview.jpg",
                "analysis-images/test/analysis.jpg"
            ),
            new StoredImageVariant(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "analysis.jpg",
                "image/jpeg",
                120L,
                200,
                200,
                "analysis-sha256"
            )
        );
    }
}
