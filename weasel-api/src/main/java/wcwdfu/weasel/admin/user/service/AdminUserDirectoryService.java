package wcwdfu.weasel.admin.user.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserStatistics;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.ActivityCounts;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.UserRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

@Service
public class AdminUserDirectoryService {

    private final AdminUserDirectoryRepository repository;
    private final UserAccountTierService accountTierService;
    private final TradingJournalPolicyService journalPolicyService;
    private final Clock clock;

    public AdminUserDirectoryService(
        AdminUserDirectoryRepository repository,
        UserAccountTierService accountTierService,
        TradingJournalPolicyService journalPolicyService,
        Clock clock
    ) {
        this.repository = repository;
        this.accountTierService = accountTierService;
        this.journalPolicyService = journalPolicyService;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserPage users(String query, int page, int size, Instant lastLoginFrom, Instant lastLoginTo) {
        if (page < 1) invalid("page must be at least 1.");
        if (size < 1 || size > 100) invalid("size must be between 1 and 100.");
        Instant asOf = clock.instant();
        Instant effectiveTo = lastLoginTo == null && lastLoginFrom != null ? asOf : lastLoginTo;
        if (lastLoginFrom != null && lastLoginFrom.isAfter(effectiveTo)) {
            invalid("lastLoginFrom must not be after lastLoginTo.");
        }
        String normalizedQuery = query == null || query.isBlank() ? null : query.trim();
        long totalItems = repository.count(normalizedQuery, lastLoginFrom, effectiveTo);
        long totalPages = totalItems / size + (totalItems % size == 0 ? 0 : 1);
        List<UserRecord> users = page > totalPages
            ? List.of()
            : repository.findPage(normalizedQuery, size, (long) (page - 1) * size, lastLoginFrom, effectiveTo);
        List<UserSummary> items = summaries(users, asOf);
        return new UserPage(
            items, page, size, totalItems, totalPages,
            page > 1 && totalPages > 0, page < totalPages
        );
    }

    @Transactional(readOnly = true)
    public UserStatistics statistics() {
        Instant asOf = clock.instant();
        var statistics = repository.statistics(asOf);
        return new UserStatistics(
            asOf, statistics.loginUserCountLast7Days(), statistics.loginUserCountLast30Days(),
            statistics.newUserCountLast7Days(), statistics.totalUserCount()
        );
    }

    private List<UserSummary> summaries(List<UserRecord> users, Instant asOf) {
        if (users.isEmpty()) return List.of();
        List<Long> userIds = users.stream().map(UserRecord::id).toList();
        Map<Long, UserRole> roles = users.stream().collect(Collectors.toMap(UserRecord::id, UserRecord::role));
        Map<Long, AccountTier> searchTiers = accountTierService.resolveAll(userIds, asOf);
        Map<Long, JournalPolicy> journalPolicies = journalPolicyService.resolveAll(roles, asOf);
        Map<Long, ActivityCounts> counts = repository.findActivityCounts(userIds);
        return users.stream().map(user -> {
            ActivityCounts activity = counts.getOrDefault(user.id(), ActivityCounts.ZERO);
            return new UserSummary(
                user.id(), user.email(), user.nickname(), user.name(), user.role(),
                searchTiers.get(user.id()), journalPolicies.get(user.id()).tier(),
                user.status(), user.createdAt(), user.lastLoginAt(),
                activity.searchRequestCount(), activity.communityPostCount(), activity.communityCommentCount()
            );
        }).toList();
    }

    private void invalid(String message) {
        throw new AdminUserDirectoryApiException(
            HttpStatus.BAD_REQUEST, "ADMIN_USER_INVALID_REQUEST", message
        );
    }
}
