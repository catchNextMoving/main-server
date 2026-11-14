package wcwdfu.weasel.admin.tradingjournal.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import wcwdfu.weasel.admin.tradingjournal.service.AdminTradingJournalEntitlementService
import java.time.Instant

@RestController
@RequestMapping("/api/v1/admin/trading-journal/users/{userId}/entitlement")
@ConditionalOnProperty(name = ["app.trading-journal.enabled"], havingValue = "true", matchIfMissing = true)
class AdminTradingJournalEntitlementController(private val service: AdminTradingJournalEntitlementService) {
    @GetMapping
    fun entitlement(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable userId: Long
    ): EntitlementResponse? { return service.get(principal, userId) }

    @PutMapping
    fun update(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable userId: Long,
        @RequestBody request: UpdateEntitlementRequest
    ): EntitlementResponse? { return service.update(principal, userId, request) }

    @kotlin.jvm.JvmRecord
    data class UpdateEntitlementRequest(
        val tier: String?,
        val validFrom: Instant?,
        val validUntil: Instant?,
        val source: String?
    )

    @kotlin.jvm.JvmRecord
    data class EntitlementResponse(
        val userId: Long,
        val configuredTier: String?,
        val validFrom: Instant?,
        val validUntil: Instant?,
        val source: String?,
        val updatedByUserId: Long?,
        val updatedAt: Instant?,
        val effectiveJournalTier: String?,
        val limits: Limits?
    )

    @kotlin.jvm.JvmRecord
    data class Limits(val historyYears: Int, val maxFills: Int, val maxLedgerEvents: Int)
}
