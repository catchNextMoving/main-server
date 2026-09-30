package wcwdfu.weasel.admin.user.api;

import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserStatistics;
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryService;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserDirectoryController {

    private final AdminActorResolver actorResolver;
    private final AdminUserDirectoryService service;

    public AdminUserDirectoryController(AdminActorResolver actorResolver, AdminUserDirectoryService service) {
        this.actorResolver = actorResolver;
        this.service = service;
    }

    @GetMapping
    public UserPage users(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) String query,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant lastLoginFrom,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant lastLoginTo
    ) {
        actorResolver.requireAdmin(principal);
        return service.users(query, page, size, lastLoginFrom, lastLoginTo);
    }

    @GetMapping("/statistics")
    public UserStatistics statistics(@AuthenticationPrincipal OAuth2User principal) {
        actorResolver.requireAdmin(principal);
        return service.statistics();
    }
}
