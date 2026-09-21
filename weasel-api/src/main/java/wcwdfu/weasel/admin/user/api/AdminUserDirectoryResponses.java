package wcwdfu.weasel.admin.user.api;

import java.util.List;
import java.util.Map;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserRole;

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
        JournalTier effectiveJournalTier
    ) {
    }

    public record Error(String code, String message, Map<String, Object> details) {
    }
}
