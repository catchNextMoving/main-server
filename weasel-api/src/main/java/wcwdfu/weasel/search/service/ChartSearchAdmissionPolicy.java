package wcwdfu.weasel.search.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.ChartSearchRateLimitProperties;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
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
    private final ChartSearchRateLimitProperties rateLimit;
    private final Clock clock;

    public ChartSearchAdmissionPolicy(
        UserAccountRepository userAccountRepository,
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchRateLimitProperties rateLimit,
        Clock clock
    ) {
        this.userAccountRepository = userAccountRepository;
        this.searchRequestRepository = searchRequestRepository;
        this.rateLimit = rateLimit;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanStart(Long userId, Long threadId) {
        UserAccount user = userAccountRepository.findByIdForUpdate(userId)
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

        if (user.getRole() == UserRole.USER) assertWithinRateLimit(userId);
    }

    private void assertWithinRateLimit(Long userId) {
        Instant now = clock.instant();
        List<Instant> recentStarts = searchRequestRepository.findRecentCreatedAtByUserId(
            userId,
            now.minus(rateLimit.window()),
            PageRequest.of(0, rateLimit.maxRequests())
        );
        if (recentStarts.size() < rateLimit.maxRequests()) return;

        // The limit-th newest request must expire, even when a lowered limit is already exceeded.
        Instant availableAt = recentStarts.getLast().plus(rateLimit.window());
        Duration wait = Duration.between(now, availableAt);
        long retryAfterSeconds = Math.max(1, wait.getSeconds() + (wait.getNano() == 0 ? 0 : 1));
        throw new ChatApiException(
            HttpStatus.TOO_MANY_REQUESTS,
            "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED",
            "Search request limit exceeded. Please try again later.",
            Map.of(
                "maxRequests", rateLimit.maxRequests(),
                "windowSeconds", rateLimit.window().toSeconds(),
                "retryAfterSeconds", retryAfterSeconds
            )
        );
    }
}
