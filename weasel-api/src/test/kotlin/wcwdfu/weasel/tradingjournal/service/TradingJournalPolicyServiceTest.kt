package wcwdfu.weasel.tradingjournal.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.*

class TradingJournalPolicyServiceTest {
    private val repository: TradingJournalRepository =
        Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
    private val service = TradingJournalPolicyService(
        repository, Clock.fixed(NOW, ZoneOffset.UTC)
    )

    @Test
    fun ordinaryUserWithoutActivePaidEntitlementUsesFreePolicy() {
        org.mockito.kotlin.whenever(repository.findUserRole(7L)).thenReturn(Optional.of<String>("USER"))
        org.mockito.kotlin.whenever(repository.findJournalEntitlement(7L))
            .thenReturn(Optional.empty<JournalEntitlementRecord>())

        val policy = service.resolve(7L)

        Assertions.assertThat<JournalTier?>(policy.tier).isEqualTo(JournalTier.FREE)
        Assertions.assertThat(policy.historyYears).isEqualTo(3)
        Assertions.assertThat(policy.maxFills).isEqualTo(50000)
        Assertions.assertThat(policy.maxLedgerEvents).isEqualTo(100000)
        Assertions.assertThat(service.cutoff(policy, NOW)).isEqualTo(Instant.parse("2023-09-21T00:00:00Z"))
    }

    @Test
    fun administratorUsesPaidPolicyWithoutASeparateEntitlement() {
        org.mockito.kotlin.whenever(repository.findUserRole(7L)).thenReturn(Optional.of<String>("ADMIN"))
        org.mockito.kotlin.whenever(repository.findJournalEntitlement(7L))
            .thenReturn(Optional.empty<JournalEntitlementRecord>())

        val policy = service.resolve(7L)
        Assertions.assertThat<JournalTier?>(policy.tier).isEqualTo(JournalTier.PAID)
        Assertions.assertThat(policy.historyYears).isEqualTo(6)
        Assertions.assertThat(policy.maxFills).isEqualTo(150000)
        Assertions.assertThat(policy.maxLedgerEvents).isEqualTo(300000)
        Assertions.assertThat(service.cutoff(policy, NOW)).isEqualTo(Instant.parse("2020-09-21T00:00:00Z"))
    }

    @Test
    fun paidEntitlementIsActiveFromValidFromAndExpiresAtValidUntil() {
        org.mockito.kotlin.whenever(repository.findUserRole(7L)).thenReturn(Optional.of<String>("USER"))
        org.mockito.kotlin.whenever(repository.findJournalEntitlement(7L)).thenReturn(
            Optional.of<JournalEntitlementRecord>(
                entitlement(
                    NOW.plusSeconds(1), NOW.plusSeconds(2)
                )
            )
        )
        Assertions.assertThat<JournalTier?>(service.resolve(7L).tier).isEqualTo(JournalTier.FREE)

        org.mockito.kotlin.whenever(repository.findJournalEntitlement(7L)).thenReturn(
            Optional.of<JournalEntitlementRecord>(
                entitlement(
                    NOW, NOW.plusSeconds(1)
                )
            )
        )
        val paidPolicy = service.resolve(7L)
        Assertions.assertThat<JournalTier?>(paidPolicy.tier).isEqualTo(JournalTier.PAID)
        Assertions.assertThat(paidPolicy.historyYears).isEqualTo(6)
        Assertions.assertThat(paidPolicy.maxFills).isEqualTo(150000)
        Assertions.assertThat(paidPolicy.maxLedgerEvents).isEqualTo(300000)

        org.mockito.kotlin.whenever(repository.findJournalEntitlement(7L)).thenReturn(
            Optional.of<JournalEntitlementRecord>(
                entitlement(
                    NOW.minusSeconds(1), NOW
                )
            )
        )
        Assertions.assertThat<JournalTier?>(service.resolve(7L).tier).isEqualTo(JournalTier.FREE)
    }

    private fun entitlement(validFrom: Instant?, validUntil: Instant?): JournalEntitlementRecord {
        return JournalEntitlementRecord(
            7L, "PAID", validFrom, validUntil, "TEST", 1L, NOW.minusSeconds(10), NOW.minusSeconds(10)
        )
    }

    @Test
    fun batchKeepsAdministratorOverrideAndEntitlementBoundaries() {
        val roles = java.util.Map.of<Long, UserRole>(7L, UserRole.USER, 8L, UserRole.USER, 9L, UserRole.ADMIN)
        org.mockito.kotlin.whenever(repository.findJournalEntitlements(roles.keys))
            .thenReturn(
                java.util.List.of<JournalEntitlementRecord>(entitlement(NOW, NOW.plusSeconds(1)))
            )
        val policies = service.resolveAll(roles, NOW)
        Assertions.assertThat<JournalTier?>(policies.get(7L)!!.tier).isEqualTo(JournalTier.PAID)
        Assertions.assertThat<JournalTier?>(policies.get(8L)!!.tier).isEqualTo(JournalTier.FREE)
        Assertions.assertThat<JournalTier?>(policies.get(9L)!!.tier).isEqualTo(JournalTier.PAID)

        Assertions.assertThat<JournalTier?>(service.resolveAll(roles, NOW.plusSeconds(1)).get(7L)!!.tier)
            .isEqualTo(JournalTier.FREE)
        Assertions.assertThat<JournalTier?>(service.resolveAll(roles, NOW.minusSeconds(1)).get(7L)!!.tier)
            .isEqualTo(JournalTier.FREE)
    }

    @Test
    fun emptyBatchDoesNotQueryEntitlements() {
        Assertions.assertThat<Long?, JournalPolicy?>(service.resolveAll(java.util.Map.of<Long, UserRole>(), NOW)).isEmpty()
        Mockito.verifyNoInteractions(repository)
    }

    companion object { private val NOW: Instant = Instant.parse("2026-09-21T00:00:00Z") }
}
