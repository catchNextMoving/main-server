package wcwdfu.weasel.search.service;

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
import wcwdfu.weasel.search.domain.ChartSearchMarketScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Service
public class ChartSearchChatService {

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChatMessageRepository messageRepository;
    private final ChartSearchJobLauncher jobLauncher;
    private final ChartSearchStreamService streamService;

    public ChartSearchChatService(
        ChartSearchRequestRepository searchRequestRepository,
        ChatMessageRepository messageRepository,
        ChartSearchJobLauncher jobLauncher,
        ChartSearchStreamService streamService
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.messageRepository = messageRepository;
        this.jobLauncher = jobLauncher;
        this.streamService = streamService;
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

        ChartSearchSettings settings = ChartSearchSettings.from(userContentJson);
        ChartSearchRequest searchRequest = new ChartSearchRequest(
            user,
            thread,
            userMessage,
            attachments.get(0),
            searchMode(prompt),
            null,
            settings.assetScope(),
            settings.instrumentTypeScope(),
            settings.timeframeMode(),
            null,
            settings.symbolMode(),
            null,
            blankToNull(prompt),
            settings.resultLimit(),
            settings.resultOffset(),
            settings.toJson()
        );
        searchRequest.attachAnalysisImage(ChartSearchAnalysisImageReference.jsonFrom(storedAttachments));
        searchRequestRepository.saveAndFlush(searchRequest);
        searchRequest.markRunning();

        String message = "Searching similar historical chart windows.";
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
