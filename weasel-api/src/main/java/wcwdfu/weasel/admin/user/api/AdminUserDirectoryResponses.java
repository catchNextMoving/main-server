package wcwdfu.weasel.admin.user.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

public final class AdminUserDirectoryResponses {

    private AdminUserDirectoryResponses() {
    }

    public record UserPage(
        List<UserSummary> items,
        int page,
        int size,
        long totalItems,
        long totalPages,
        boolean hasPrevious,
        boolean hasNext
    ) {
    }

    public record UserSummary(
        long userId,
        String email,
        String nickname,
        String name,
        UserRole role,
        AccountTier searchAccountTier,
        JournalTier effectiveJournalTier,
        UserStatus status,
        Instant createdAt,
        Instant lastLoginAt,
        long searchRequestCount,
        long communityPostCount,
        long communityCommentCount
    ) {
    }

    public record UserStatistics(
        Instant asOf,
        long loginUserCountLast7Days,
        long loginUserCountLast30Days,
        long newUserCountLast7Days,
        long totalUserCount
    ) {
    }

    public record Error(String code, String message, Map<String, Object> details) {
    }
}
