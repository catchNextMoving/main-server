package wcwdfu.weasel.auth.api

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest
import wcwdfu.weasel.auth.api.response.AuthMeResponse
import wcwdfu.weasel.auth.service.AuthMeService

@RestController
@RequestMapping("/api/v1/auth")
class AuthController(private val authMeService: AuthMeService) {
    @GetMapping("/me")
    fun me(@AuthenticationPrincipal principal: OAuth2User?): ResponseEntity<AuthMeResponse> {
        if (principal == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
        val googleSub = principal.getAttribute<String>("sub")
        return ResponseEntity.ok(authMeService.getMe(googleSub))
    }

    @PatchMapping("/me")
    fun updateMe(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestBody request: UpdateMyProfileRequest
    ): AuthMeResponse? { return authMeService.updateMe(principal.getAttribute<String>("sub"), request) }
}
