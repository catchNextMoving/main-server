package wcwdfu.weasel.admin.user.api

import org.springframework.format.annotation.DateTimeFormat
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.admin.batch.service.AdminActorResolver
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserStatistics
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryService
import java.time.Instant

@RestController
@RequestMapping("/api/v1/admin/users")
class AdminUserDirectoryController(
    private val actorResolver: AdminActorResolver,
    private val service: AdminUserDirectoryService
) {
    @GetMapping
    fun users(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) lastLoginFrom: Instant?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) lastLoginTo: Instant?
    ): UserPage? {
        actorResolver.requireAdmin(principal)
        return service.users(query, page, size, lastLoginFrom, lastLoginTo)
    }

    @GetMapping("/statistics")
    fun statistics(@AuthenticationPrincipal principal: OAuth2User?): UserStatistics? {
        actorResolver.requireAdmin(principal)
        return service.statistics()
    }
}
