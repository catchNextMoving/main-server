package wcwdfu.weasel.user.identity.api

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.user.identity.api.request.CompletePortOneIdentityVerificationRequest
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationPrepareResponse
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationResultResponse
import wcwdfu.weasel.user.identity.service.KrIdentityVerificationService

@RestController
@RequestMapping("/api/v1/identity-verifications/kr/portone")
class IdentityVerificationController(private val krIdentityVerificationService: KrIdentityVerificationService) {
    @PostMapping("/prepare")
    fun prepare(@AuthenticationPrincipal user: OAuth2User): PortOneIdentityVerificationPrepareResponse? {
        return krIdentityVerificationService.preparePortOneVerification(user.getAttribute<String>("sub"))
    }

    @PostMapping("/complete")
    fun complete(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: CompletePortOneIdentityVerificationRequest
    ): PortOneIdentityVerificationResultResponse? {
        return krIdentityVerificationService.completePortOneVerification(
            user.getAttribute<String>("sub"),
            request.identityVerificationId
        )
    }
}
