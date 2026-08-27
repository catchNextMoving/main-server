package wcwdfu.weasel.auth.api;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest;
import wcwdfu.weasel.auth.service.AuthMeService;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthMeService authMeService;

    public AuthController(AuthMeService authMeService) {
        this.authMeService = authMeService;
    }

    @GetMapping("/me")
    public AuthMeResponse me(@AuthenticationPrincipal OAuth2User principal) {
        String googleSub = principal.getAttribute("sub");
        return authMeService.getMe(googleSub);
    }

    @PatchMapping("/me")
    public AuthMeResponse updateMe(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestBody UpdateMyProfileRequest request
    ) {
        return authMeService.updateMe(principal.getAttribute("sub"), request);
    }
}
