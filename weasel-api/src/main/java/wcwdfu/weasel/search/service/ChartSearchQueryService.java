package wcwdfu.weasel.search.service;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class ChartSearchQueryService {

    private final UserAccountService userAccountService;
    private final ChartSearchRequestRepository searchRequestRepository;

    public ChartSearchQueryService(
        UserAccountService userAccountService,
        ChartSearchRequestRepository searchRequestRepository
    ) {
        this.userAccountService = userAccountService;
        this.searchRequestRepository = searchRequestRepository;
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

        return new ChartSearchStatusResponse(
            request.getId(),
            request.getThread().getId(),
            request.getUserMessage().getId(),
            request.getAssistantMessage() == null ? null : request.getAssistantMessage().getId(),
            request.getStatus().name(),
            request.getStage().name(),
            request.getSearchMode().name(),
            request.getAssistantMessage() == null ? null : request.getAssistantMessage().getContentJson(),
            request.getErrorCode(),
            request.getErrorMessage(),
            request.getCreatedAt().getEpochSecond(),
            request.getCompletedAt() == null ? null : request.getCompletedAt().getEpochSecond()
        );
    }
}
