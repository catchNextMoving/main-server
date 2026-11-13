package wcwdfu.weasel.admin.tradingjournal.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.security.oauth2.core.user.OAuth2User
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.UpdateEntitlementRequest
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.*

class AdminTradingJournalEntitlementServiceTest {
    private val userAccountService: UserAccountService =
        Mockito.mock<UserAccountService>(UserAccountService::class.java)
    private val repository: TradingJournalRepository =
        Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
    private val policyService: TradingJournalPolicyService =
        Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
    private val service = AdminTradingJournalEntitlementService(
        userAccountService, repository, policyService, Clock.fixed(NOW, ZoneOffset.UTC)
    )

    @Test
    fun missingPrincipalUsesTheAuthenticationErrorContract() {
        val controller = wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController(service)
        Assertions.assertThatThrownBy { controller.entitlement(null, 7L) }
            .isInstanceOfSatisfying(wcwdfu.weasel.tradingjournal.service.TradingJournalApiException::class.java) {
                Assertions.assertThat(it.status).isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED)
                Assertions.assertThat(it.code).isEqualTo("ADMIN_AUTHENTICATION_REQUIRED")
            }
        Assertions.assertThatThrownBy { controller.update(null, 7L, UpdateEntitlementRequest("FREE", null, null, null)) }
            .isInstanceOfSatisfying(wcwdfu.weasel.tradingjournal.service.TradingJournalApiException::class.java) {
                Assertions.assertThat(it.status).isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED)
                Assertions.assertThat(it.code).isEqualTo("ADMIN_AUTHENTICATION_REQUIRED")
            }
        Mockito.verifyNoInteractions(userAccountService, repository, policyService)
    }

    @Test
    fun missingConfigurationIsReturnedAsNullableFieldsWithEffectiveFreePolicy() {
        val principal = adminPrincipal()
        org.mockito.kotlin.whenever(repository.findUserRole(7L)).thenReturn(Optional.of<String>("USER"))
        org.mockito.kotlin.whenever(repository.findJournalEntitlement(7L))
            .thenReturn(Optional.empty<JournalEntitlementRecord>())
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.FREE, 3, 50000, 100000))

        val response = service.get(principal, 7L)

        Assertions.assertThat(response.configuredTier).isNull()
        Assertions.assertThat(response.updatedByUserId).isNull()
        Assertions.assertThat(response.effectiveJournalTier).isEqualTo("FREE")
    }

    @Test
    fun settingFreeExplicitlyResetsTheIndependentJournalEntitlement() {
        val principal = adminPrincipal()
        val actor = userAccountService.getByGoogleSubOrThrow("admin-sub")
        org.mockito.kotlin.whenever(repository.findUserRole(7L)).thenReturn(Optional.of<String>("USER"))
        val saved = JournalEntitlementRecord(
            7L, "FREE", NOW, null, "MANUAL_ADMIN", 99L, NOW, NOW
        )
        org.mockito.kotlin.whenever(
            repository.upsertJournalEntitlement(
                7L,
                "FREE",
                NOW,
                null,
                "MANUAL_ADMIN",
                99L
            )
        )
            .thenReturn(saved)
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.FREE, 3, 50000, 100000))

        val response = service.update(principal, 7L, UpdateEntitlementRequest("free", null, null, null))

        Assertions.assertThat(response.configuredTier).isEqualTo("FREE")
        Assertions.assertThat(response.effectiveJournalTier).isEqualTo("FREE")
        Mockito.verify<TradingJournalRepository>(repository)
            .upsertJournalEntitlement(7L, "FREE", NOW, null, "MANUAL_ADMIN", actor.id!!)
    }

    private fun adminPrincipal(): OAuth2User {
        val principal: OAuth2User = Mockito.mock<OAuth2User>(OAuth2User::class.java)
        val actor: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(principal.getAttribute<String>("sub")).thenReturn("admin-sub")
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("admin-sub")).thenReturn(actor)
        org.mockito.kotlin.whenever(actor.role).thenReturn(UserRole.ADMIN)
        org.mockito.kotlin.whenever(actor.id).thenReturn(99L)
        return principal
    }

    companion object { private val NOW: Instant = Instant.parse("2026-09-21T00:00:00Z") }
}
