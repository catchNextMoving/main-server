package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

@Service
public class ChartSearchChatService {

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChatMessageRepository messageRepository;
    private final ChartSearchJobLauncher jobLauncher;
    private final ChartSearchStreamService streamService;
    private final ChartSearchAdmissionPolicy admissionPolicy;
    private final UserAccountTierService accountTierService;
    private final ChartSearchExecutionIdentity executionIdentity;
    private final ChartSearchExecutionProperties executionProperties;
    private final SearchEngineAvailabilityService engineAvailabilityService;

    public ChartSearchChatService(
        ChartSearchRequestRepository searchRequestRepository,
        ChatMessageRepository messageRepository,
        ChartSearchJobLauncher jobLauncher,
        ChartSearchStreamService streamService,
        ChartSearchAdmissionPolicy admissionPolicy,
        UserAccountTierService accountTierService,
        ChartSearchExecutionIdentity executionIdentity,
        ChartSearchExecutionProperties executionProperties,
        SearchEngineAvailabilityService engineAvailabilityService
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.messageRepository = messageRepository;
        this.jobLauncher = jobLauncher;
        this.streamService = streamService;
        this.admissionPolicy = admissionPolicy;
        this.accountTierService = accountTierService;
        this.executionIdentity = executionIdentity;
        this.executionProperties = executionProperties;
        this.engineAvailabilityService = engineAvailabilityService;
    }

    public ChatMessage createAssistantMessageIfSearch(
        UserAccount user,
        ChatThread thread,
        ChatMessage userMessage,
        String prompt,
        Map<String, Object> userContentJson,
        List<ChatAttachment> attachments,
        List<StoredChatAttachment> storedAttachments
    ) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }

        ChartSearchSettings requestedSettings = ChartSearchSettings.from(userContentJson);
        String searchEngineId = engineAvailabilityService.resolve(
            user,
            requestedSettings.searchEngineVersion()
        );
        ChartSearchSettings settings = requestedSettings.withSearchEngineVersion(searchEngineId);
        admissionPolicy.assertCanStart(user.getId(), thread.getId());
        ChartSearchRequest searchRequest = new ChartSearchRequest(
            user,
            accountTierService.resolve(user.getId()),
            searchEngineId,
            thread,
            userMessage,
            attachments.get(0),
            searchMode(prompt),
            null,
            settings.assetScope(),
            settings.instrumentTypeScope(),
            settings.productFormScope(),
            settings.timeframeMode(),
            null,
            settings.symbolMode(),
            null,
            blankToNull(prompt),
            settings.resultLimit(),
            settings.resultOffset(),
            settings.toJson()
        );
        Instant now = Instant.now();
        searchRequest.reserveExecution(
            executionIdentity.ownerId(),
            executionProperties.leaseExpiresAt(now)
        );
        searchRequest.attachAnalysisImage(ChartSearchAnalysisImageReference.jsonFrom(storedAttachments));
        searchRequestRepository.saveAndFlush(searchRequest);

        String message = "Search request accepted and waiting to start.";
        Map<String, Object> assistantContentJson = ChartSearchAssistantContent.running(searchRequest, message);

        ChatMessage assistantMessage = messageRepository.saveAndFlush(new ChatMessage(
            thread,
            null,
            ChatMessageRole.ASSISTANT,
            message,
            assistantContentJson
        ));
        searchRequest.attachAssistantMessage(assistantMessage);
        searchRequestRepository.flush();
        ChartSearchStreamEvent event = streamEvent(searchRequest, assistantMessage, assistantContentJson, null);
        afterCommit(() -> {
            streamService.publish(user.getId(), thread.getId(), event);
            jobLauncher.launch(searchRequest.getId());
        });
        return assistantMessage;
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private ChartSearchStreamEvent streamEvent(
        ChartSearchRequest searchRequest,
        ChatMessage assistantMessage,
        Map<String, Object> assistantContentJson,
        Long completedAt
    ) {
        return new ChartSearchStreamEvent(
            searchRequest.getId(),
            searchRequest.getThread().getId(),
            searchRequest.getUserMessage().getId(),
            assistantMessage.getId(),
            searchRequest.getStatus().name(),
            searchRequest.getStage().name(),
            assistantContentJson,
            completedAt
        );
    }

    private ChartSearchMode searchMode(String prompt) {
        return blankToNull(prompt) == null ? ChartSearchMode.IMAGE_ONLY : ChartSearchMode.IMAGE_WITH_PROMPT;
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

}
