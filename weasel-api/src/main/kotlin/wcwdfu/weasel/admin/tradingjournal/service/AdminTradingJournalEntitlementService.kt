package wcwdfu.weasel.admin.tradingjournal.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.Limits

import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.EntitlementResponse
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.UpdateEntitlementRequest
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Clock

@Service
class AdminTradingJournalEntitlementService(
    private val userAccountService: UserAccountService,
    private val repository: TradingJournalRepository,
    private val policyService: TradingJournalPolicyService,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun get(principal: OAuth2User?, userId: Long): EntitlementResponse {
        requireAdmin(principal)
        requireTarget(userId)
        return response(userId, repository.findJournalEntitlement(userId).orElse(null))
    }

    @Transactional
    fun update(principal: OAuth2User?, userId: Long, request: UpdateEntitlementRequest?): EntitlementResponse {
        val actor = requireAdmin(principal)
        requireTarget(userId)
        if (request == null || request.tier == null) invalid("tier is required.")
        val tier: String = request!!.tier!!.trim { it <= ' ' }.uppercase()
        if ("FREE" != tier && "PAID" != tier) invalid("tier must be FREE or PAID.")
        val validFrom = if (request.validFrom == null) clock.instant() else request.validFrom
        if (request.validUntil != null && !validFrom.isBefore(request.validUntil)) {
            invalid("validUntil must be after validFrom.")
        }
        val source = if (request.source == null || request.source.isJavaBlank())
            "MANUAL_ADMIN"
        else
            request.source.trim { it <= ' ' }.uppercase()
        if (source.length > 40) invalid("source must be at most 40 characters.")
        val entitlement = repository.upsertJournalEntitlement(
            userId, tier, validFrom, request.validUntil, source, actor.id!!
        )
        return response(userId, entitlement)
    }

    private fun response(userId: Long, entitlement: JournalEntitlementRecord?): EntitlementResponse {
        val policy = policyService.resolve(userId)
        return EntitlementResponse(
            userId,
            if (entitlement == null) null else entitlement.tier,
            if (entitlement == null) null else entitlement.validFrom,
            if (entitlement == null) null else entitlement.validUntil,
            if (entitlement == null) null else entitlement.source,
            if (entitlement == null) null else entitlement.updatedByUserAccountId,
            if (entitlement == null) null else entitlement.updatedAt,
            policy.tier!!.name,
            AdminTradingJournalEntitlementController.Limits(
                policy.historyYears,
                policy.maxFills,
                policy.maxLedgerEvents
            )
        )
    }

    private fun requireAdmin(principal: OAuth2User?): UserAccount {
        if (principal == null || principal.getAttribute<Any>("sub") == null) {
            throw TradingJournalApiException(
                HttpStatus.UNAUTHORIZED, "ADMIN_AUTHENTICATION_REQUIRED", "Authentication is required."
            )
        }
        val actor = userAccountService.getByGoogleSubOrThrow(principal.getAttribute<String>("sub"))
        if (actor.role != UserRole.ADMIN) {
            throw TradingJournalApiException(
                HttpStatus.FORBIDDEN, "ADMIN_PERMISSION_REQUIRED", "Administrator permission is required."
            )
        }
        return actor
    }

    private fun requireTarget(userId: Long) {
        if (repository.findUserRole(userId).isEmpty()) {
            throw TradingJournalApiException(
                HttpStatus.NOT_FOUND,
                "TRADING_JOURNAL_USER_NOT_FOUND",
                "User account was not found.",
                java.util.Map.of<String, Any?>("userId", userId),
                null
            )
        }
    }

    private fun invalid(message: String?) {
        throw TradingJournalApiException(
            HttpStatus.BAD_REQUEST, "TRADING_JOURNAL_ENTITLEMENT_INVALID", message
        )
    }
}
