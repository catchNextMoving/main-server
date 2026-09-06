package wcwdfu.weasel.auth.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.auth.service.AuthMeService;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthMeService authMeService;

    public AuthController(AuthMeService authMeService) {
        this.authMeService = authMeService;
    }

    @GetMapping("/me")
    public ResponseEntity<AuthMeResponse> me(@AuthenticationPrincipal OAuth2User principal) {
        if (principal == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

        String googleSub = principal.getAttribute("sub");
        return ResponseEntity.ok(authMeService.getMe(googleSub));
    }

    @PatchMapping("/me")
    public AuthMeResponse updateMe(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestBody UpdateMyProfileRequest request
    ) {
        return authMeService.updateMe(principal.getAttribute("sub"), request);
    }
}
