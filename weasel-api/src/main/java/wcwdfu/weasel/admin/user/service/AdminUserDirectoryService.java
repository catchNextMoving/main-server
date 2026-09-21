package wcwdfu.weasel.admin.user.service;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository;
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.UserRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.user.account.service.UserAccountTierService;

@Service
public class AdminUserDirectoryService {

    private final AdminUserDirectoryRepository repository;
    private final UserAccountTierService accountTierService;
    private final TradingJournalPolicyService journalPolicyService;

    public AdminUserDirectoryService(
        AdminUserDirectoryRepository repository,
        UserAccountTierService accountTierService,
        TradingJournalPolicyService journalPolicyService
    ) {
        this.repository = repository;
        this.accountTierService = accountTierService;
        this.journalPolicyService = journalPolicyService;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserPage users(String query, int page, int size) {
        if (page < 1) invalid("page must be at least 1.");
        if (size < 1 || size > 100) invalid("size must be between 1 and 100.");
        String normalizedQuery = query == null || query.isBlank() ? null : query.trim();
        long totalItems = repository.count(normalizedQuery);
        long totalPages = totalItems / size + (totalItems % size == 0 ? 0 : 1);
        List<UserSummary> items = page > totalPages
            ? List.of()
            : repository.findPage(normalizedQuery, size, (long) (page - 1) * size).stream()
                .map(this::summary)
                .toList();
        return new UserPage(
            items, page, size, totalItems, totalPages,
            page > 1 && totalPages > 0, page < totalPages
        );
    }

    private UserSummary summary(UserRecord user) {
        return new UserSummary(
            user.id(), user.email(), user.nickname(), user.name(), user.role(),
            accountTierService.resolve(user.id()), journalPolicyService.resolve(user.id()).tier()
        );
    }

    private void invalid(String message) {
        throw new AdminUserDirectoryApiException(
            HttpStatus.BAD_REQUEST, "ADMIN_USER_INVALID_REQUEST", message
        );
    }
}
