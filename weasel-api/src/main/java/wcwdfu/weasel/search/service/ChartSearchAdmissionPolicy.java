package wcwdfu.weasel.search.service;

import java.util.EnumSet;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Component
public class ChartSearchAdmissionPolicy {

    static final int MAX_ACTIVE_SEARCHES_PER_USER = 2;
    private static final EnumSet<ChartSearchRequestStatus> ACTIVE_STATUSES = EnumSet.of(
        ChartSearchRequestStatus.PENDING,
        ChartSearchRequestStatus.RUNNING
    );

    private final UserAccountRepository userAccountRepository;
    private final ChartSearchRequestRepository searchRequestRepository;

    public ChartSearchAdmissionPolicy(
        UserAccountRepository userAccountRepository,
        ChartSearchRequestRepository searchRequestRepository
    ) {
        this.userAccountRepository = userAccountRepository;
        this.searchRequestRepository = searchRequestRepository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanStart(Long userId, Long threadId) {
        userAccountRepository.findByIdForUpdate(userId)
            .orElseThrow(() -> new IllegalStateException("User was not found while reserving a chart search."));

        if (searchRequestRepository.existsByThreadIdAndStatusIn(threadId, ACTIVE_STATUSES)) {
            throw new ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_THREAD_SEARCH_ALREADY_RUNNING",
                "A search is already running in this chat thread.",
                Map.of("threadId", threadId)
            );
        }

        long activeSearchCount = searchRequestRepository.countByUserAccountIdAndStatusIn(userId, ACTIVE_STATUSES);
        if (activeSearchCount >= MAX_ACTIVE_SEARCHES_PER_USER) {
            throw new ChatApiException(
                HttpStatus.CONFLICT,
                "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED",
                "Concurrent search limit exceeded.",
                Map.of("maxConcurrentSearches", MAX_ACTIVE_SEARCHES_PER_USER)
            );
        }
    }
}
