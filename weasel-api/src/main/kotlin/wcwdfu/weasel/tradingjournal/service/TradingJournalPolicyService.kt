package wcwdfu.weasel.tradingjournal.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.function.Supplier

@Service
class TradingJournalPolicyService(private val repository: TradingJournalRepository, private val clock: Clock) {
    @Transactional(readOnly = true)
    fun resolve(userAccountId: Long): JournalPolicy { return resolve(userAccountId, clock.instant()) }

    fun resolve(userAccountId: Long, now: Instant): JournalPolicy {
        val role = repository.findUserRole(userAccountId).orElseThrow<TradingJournalApiException>(Supplier {
            TradingJournalApiException(
                HttpStatus.NOT_FOUND,
                "TRADING_JOURNAL_USER_NOT_FOUND",
                "User account was not found."
            )
        })
        val entitlement = repository.findJournalEntitlement(userAccountId).orElse(null)
        return policy(role, entitlement, now)
    }

    @Transactional(readOnly = true)
    fun resolveAll(roles: MutableMap<Long, UserRole>, asOf: Instant): MutableMap<Long, JournalPolicy> {
        if (roles.isEmpty()) return java.util.Map.of<Long, JournalPolicy>()
        val entitlements: MutableMap<Long, JournalEntitlementRecord> = HashMap<Long, JournalEntitlementRecord>()
        repository.findJournalEntitlements(roles.keys).forEach({ entitlement: JournalEntitlementRecord ->
            entitlements.put(
                entitlement.userAccountId,
                entitlement
            )
        }
        )
        val policies: MutableMap<Long, JournalPolicy> = HashMap<Long, JournalPolicy>()
        roles.forEach { (userId: Long?, role: UserRole?) ->
            policies.put(
                userId!!,
                policy(role!!.name, entitlements.get(userId), asOf)
            )
        }
        return policies
    }

    private fun policy(role: String?, entitlement: JournalEntitlementRecord?, now: Instant): JournalPolicy {
        val activePaidEntitlement = entitlement != null && "PAID" == entitlement.tier
                && !now.isBefore(entitlement.validFrom) && (entitlement.validUntil == null || now.isBefore(entitlement.validUntil))
        val paid = "ADMIN" == role || activePaidEntitlement
        return if (paid)
            JournalPolicy(JournalTier.PAID, 6, 150000, 300000)
        else
            JournalPolicy(JournalTier.FREE, 3, 50000, 100000)
    }

    fun cutoff(policy: JournalPolicy, now: Instant): Instant? {
        return now.atZone(ZoneOffset.UTC).minusYears(policy.historyYears.toLong()).toInstant()
    }

    enum class JournalTier {
        FREE,
        PAID
    }

    @kotlin.jvm.JvmRecord
    data class JournalPolicy(
        val tier: JournalTier?,
        val historyYears: Int,
        val maxFills: Int,
        val maxLedgerEvents: Int
    )
}
