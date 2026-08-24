package wcwdfu.weasel.search.service;

import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class ChartSearchQueryService {
    private static final int STREAM_SNAPSHOT_LIMIT = 50;

    private final UserAccountService userAccountService;
    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChatThreadRepository threadRepository;

    public ChartSearchQueryService(
        UserAccountService userAccountService,
        ChartSearchRequestRepository searchRequestRepository,
        ChatThreadRepository threadRepository
    ) {
        this.userAccountService = userAccountService;
        this.searchRequestRepository = searchRequestRepository;
        this.threadRepository = threadRepository;
    }

    @Transactional(readOnly = true)
    public ChartSearchStatusResponse requestStatus(String googleSub, Long requestId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChartSearchRequest request = searchRequestRepository.findByIdAndUserAccountId(requestId, user.getId())
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHART_SEARCH_REQUEST_NOT_FOUND",
                "Chart search request was not found.",
                Map.of("requestId", requestId)
            ));

        return statusResponse(request);
    }

    @Transactional(readOnly = true)
    public Long threadOwnerId(String googleSub, Long threadId) {
        return requireThreadOwner(googleSub, threadId).getId();
    }

    @Transactional(readOnly = true)
    public ChartSearchThreadSnapshot threadSnapshot(String googleSub, Long threadId) {
        UserAccount user = requireThreadOwner(googleSub, threadId);
        List<ChartSearchStatusResponse> requests = searchRequestRepository.findByThreadIdOrderByCreatedAtDescIdDesc(
                threadId,
                PageRequest.of(0, STREAM_SNAPSHOT_LIMIT)
            ).stream()
            .map(this::statusResponse)
            .toList();
        return new ChartSearchThreadSnapshot(user.getId(), requests);
    }

    private UserAccount requireThreadOwner(String googleSub, Long threadId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        threadRepository.findByIdAndUserAccountIdAndStatusNot(threadId, user.getId(), ChatThreadStatus.DELETED)
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_THREAD_NOT_FOUND",
                "Chat thread was not found.",
                Map.of("threadId", threadId)
            ));
        return user;
    }

    private ChartSearchStatusResponse statusResponse(ChartSearchRequest request) {
        return new ChartSearchStatusResponse(
            request.getId(),
            request.getThread().getId(),
            request.getUserMessage().getId(),
            request.getAssistantMessage() == null ? null : request.getAssistantMessage().getId(),
            request.getStatus().name(),
            request.getStage().name(),
            request.getSearchMode().name(),
            request.getAssistantMessage() == null ? null : request.getAssistantMessage().getContentJson(),
            publicErrorCode(request),
            ChartSearchAssistantContent.publicErrorMessage(request),
            request.getCreatedAt().getEpochSecond(),
            request.getCompletedAt() == null ? null : request.getCompletedAt().getEpochSecond()
        );
    }

    private String publicErrorCode(ChartSearchRequest request) {
        return request.getStatus() == ChartSearchRequestStatus.FAILED
            ? ChartSearchErrorCode.from(request.getErrorCode()).name()
            : request.getErrorCode();
    }
}
