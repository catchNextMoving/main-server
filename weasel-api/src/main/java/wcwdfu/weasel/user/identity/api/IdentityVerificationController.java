package wcwdfu.weasel.user.identity.api;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.user.identity.api.request.CompletePortOneIdentityVerificationRequest;
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationPrepareResponse;
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationResultResponse;
import wcwdfu.weasel.user.identity.service.KrIdentityVerificationService;

@RestController
@RequestMapping("/api/v1/identity-verifications/kr/portone")
public class IdentityVerificationController {

    private final KrIdentityVerificationService krIdentityVerificationService;

    public IdentityVerificationController(KrIdentityVerificationService krIdentityVerificationService) {
        this.krIdentityVerificationService = krIdentityVerificationService;
    }

    @PostMapping("/prepare")
    public PortOneIdentityVerificationPrepareResponse prepare(@AuthenticationPrincipal OAuth2User user) {
        return krIdentityVerificationService.preparePortOneVerification(user.getAttribute("sub"));
    }

    @PostMapping("/complete")
    public PortOneIdentityVerificationResultResponse complete(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody CompletePortOneIdentityVerificationRequest request
    ) {
        return krIdentityVerificationService.completePortOneVerification(
            user.getAttribute("sub"),
            request.identityVerificationId()
        );
    }
}
