package wcwdfu.weasel.auth.api;

import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.auth.service.UserAccountService;
import wcwdfu.weasel.user.domain.UserAccount;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final UserAccountService userAccountService;

    public AuthController(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal OAuth2User principal) {
        String googleSub = principal.getAttribute("sub");
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return Map.of(
            "provider", "google",
            "sub", user.getGoogleSub(),
            "email", user.getEmail(),
            "emailVerified", user.isEmailVerified(),
            "nickname", user.getNickname(),
            "name", user.getName(),
            "picture", user.getPictureUrl()
        );
    }
}
