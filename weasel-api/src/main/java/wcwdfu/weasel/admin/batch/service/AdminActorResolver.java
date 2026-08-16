package wcwdfu.weasel.admin.batch.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Component
public class AdminActorResolver {

    private final UserAccountService userAccountService;

    public AdminActorResolver(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    public UserAccount requireAdmin(OAuth2User principal) {
        if (principal == null) {
            throw new AdminBatchApiException(
                HttpStatus.UNAUTHORIZED,
                "ADMIN_AUTHENTICATION_REQUIRED",
                "로그인이 필요합니다."
            );
        }
        String googleSub = principal.getAttribute("sub");
        if (googleSub == null || googleSub.isBlank()) {
            throw new AdminBatchApiException(
                HttpStatus.UNAUTHORIZED,
                "ADMIN_AUTHENTICATION_REQUIRED",
                "유효한 로그인 정보가 필요합니다."
            );
        }

        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        if (user.getRole() != UserRole.ADMIN) {
            throw new AdminBatchApiException(
                HttpStatus.FORBIDDEN,
                "ADMIN_PERMISSION_REQUIRED",
                "관리자 권한이 필요합니다."
            );
        }
        return user;
    }
}
