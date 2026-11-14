package wcwdfu.weasel.auth

import java.util.Optional
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException
import wcwdfu.weasel.user.account.domain.NicknameChangeCooldownException
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.AccountTier

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.http.HttpStatus
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest
import wcwdfu.weasel.auth.service.AuthApiException
import wcwdfu.weasel.auth.service.AuthMeService
import wcwdfu.weasel.user.account.domain.*
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.account.service.UserAccountTierService
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.*
import java.util.function.Consumer

class AuthMeServiceTest {
    private val accountTierService: UserAccountTierService = Mockito.mock<UserAccountTierService>(
        UserAccountTierService::class.java
    )

    @Test
    fun getMeReturnsProfileBalanceAndIdentityVerificationState() {
        val userAccountService: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val walletRepository: UserCreditWalletRepository = Mockito.mock<UserCreditWalletRepository>(
            UserCreditWalletRepository::class.java
        )
        val verificationRepository: UserIdentityVerificationRepository =
            Mockito.mock<UserIdentityVerificationRepository>(
                UserIdentityVerificationRepository::class.java
            )
        val service = AuthMeService(
            userAccountService,
            walletRepository,
            verificationRepository,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        )
        val user = user(1L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub-123")).thenReturn(user)
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L)).thenReturn(
            Optional.of<UserCreditWallet>(
                UserCreditWallet(7L)
            )
        )
        org.mockito.kotlin.whenever(
            verificationRepository.existsByUserAccountIdAndStatus(
                1L,
                IdentityVerificationStatus.VERIFIED
            )
        )
            .thenReturn(true)

        org.mockito.kotlin.whenever(accountTierService.resolve(1L)).thenReturn(AccountTier.PAID)

        val result = service.getMe("google-sub-123")

        Assertions.assertThat<AccountTier?>(result.accountTier).isEqualTo(AccountTier.PAID)
        Assertions.assertThat(result.role).isEqualTo("user")
        Assertions.assertThat(result.sub).isEqualTo("google-sub-123")
        Assertions.assertThat(result.userId).isEqualTo(1L)
        Assertions.assertThat(result.email).isEqualTo("user@example.com")
        Assertions.assertThat(result.tokenBalance).isEqualTo(7L)
        Assertions.assertThat(result.identityVerified).isTrue()
    }

    @Test
    fun updatesNicknameAndPaymentContactPhone() {
        val userAccountService: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val walletRepository: UserCreditWalletRepository? = Mockito.mock<UserCreditWalletRepository>(
            UserCreditWalletRepository::class.java
        )
        val verificationRepository: UserIdentityVerificationRepository? =
            Mockito.mock<UserIdentityVerificationRepository>(
                UserIdentityVerificationRepository::class.java
            )
        val service = AuthMeService(
            userAccountService,
            walletRepository!!,
            verificationRepository!!,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        )
        val user = user(1L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123"))
            .thenReturn(user)
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            user.changeNickname("chart master", invocation.getArgument<Instant?>(2))
            null
        }).`when`<UserAccountService?>(userAccountService).changeNickname(user, "  chart   master  ", NOW)

        org.mockito.kotlin.whenever(accountTierService.resolve(1L)).thenReturn(AccountTier.FREE)

        val result = service.updateMe(
            "google-sub-123",
            UpdateMyProfileRequest("  chart   master  ", "+1 (415) 555-2671")
        )

        Assertions.assertThat<AccountTier?>(result.accountTier).isEqualTo(AccountTier.FREE)
        Assertions.assertThat(result.nickname).isEqualTo("chart master")
        Assertions.assertThat(result.phoneNumber).isEqualTo("+14155552671")
        Assertions.assertThat(result.nicknameChangedAt).isEqualTo(NOW)
        Assertions.assertThat(result.nicknameChangeAvailableAt).isEqualTo(Instant.parse("2026-09-02T00:00:00Z"))
    }

    @Test
    fun returnsConflictWithNextAvailableTimeDuringNicknameCooldown() {
        val userAccountService: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val walletRepository: UserCreditWalletRepository? = Mockito.mock<UserCreditWalletRepository>(
            UserCreditWalletRepository::class.java
        )
        val verificationRepository: UserIdentityVerificationRepository? =
            Mockito.mock<UserIdentityVerificationRepository>(
                UserIdentityVerificationRepository::class.java
            )
        val service = AuthMeService(
            userAccountService,
            walletRepository!!,
            verificationRepository!!,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        )
        val user = user(1L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123"))
            .thenReturn(user)
        val availableAt = Instant.parse("2026-09-01T00:00:00Z")
        Mockito.doThrow(NicknameChangeCooldownException(availableAt))
            .`when`<UserAccountService?>(userAccountService).changeNickname(user, "second", NOW)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.updateMe(
                "google-sub-123",
                UpdateMyProfileRequest("second", null)
            )
        }).isInstanceOfSatisfying<AuthApiException?>(
            AuthApiException::class.java,
            Consumer { exception: AuthApiException ->
                Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.CONFLICT)
                Assertions.assertThat(exception.code).isEqualTo("NICKNAME_CHANGE_COOLDOWN")
                Assertions.assertThat<String?, Any?>(exception.details)
                    .containsEntry("availableAt", Instant.parse("2026-09-01T00:00:00Z"))
            })
    }

    @Test
    fun returnsConflictWhenNicknameAlreadyExists() {
        val userAccountService: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val walletRepository: UserCreditWalletRepository? = Mockito.mock<UserCreditWalletRepository>(
            UserCreditWalletRepository::class.java
        )
        val verificationRepository: UserIdentityVerificationRepository? =
            Mockito.mock<UserIdentityVerificationRepository>(
                UserIdentityVerificationRepository::class.java
            )
        val service = AuthMeService(
            userAccountService,
            walletRepository!!,
            verificationRepository!!,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        )
        val user = user(1L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123"))
            .thenReturn(user)
        Mockito.doThrow(DuplicateNicknameException())
            .`when`<UserAccountService?>(userAccountService).changeNickname(user, "Chart Master", NOW)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.updateMe(
                "google-sub-123",
                UpdateMyProfileRequest("Chart Master", null)
            )
        }).isInstanceOfSatisfying<AuthApiException?>(
            AuthApiException::class.java,
            Consumer { exception: AuthApiException ->
                Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.CONFLICT)
                Assertions.assertThat(exception.code).isEqualTo("NICKNAME_ALREADY_EXISTS")
                Assertions.assertThat<String?, Any?>(exception.details).containsEntry("parameter", "nickname")
            })
    }

    @Test
    fun rejectsNicknameLongerThanFifteenCharacters() {
        val userAccountService: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val walletRepository: UserCreditWalletRepository? = Mockito.mock<UserCreditWalletRepository>(
            UserCreditWalletRepository::class.java
        )
        val verificationRepository: UserIdentityVerificationRepository? =
            Mockito.mock<UserIdentityVerificationRepository>(
                UserIdentityVerificationRepository::class.java
            )
        val service = AuthMeService(
            userAccountService,
            walletRepository!!,
            verificationRepository!!,
            accountTierService,
            Clock.fixed(NOW, ZoneOffset.UTC)
        )
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubForUpdateOrThrow("google-sub-123"))
            .thenReturn(user(1L))
        Mockito.doThrow(
            InvalidNicknameException(
                "too_long", "Nickname must not exceed 15 characters."
            )
        ).`when`<UserAccountService?>(userAccountService).changeNickname(
            org.mockito.kotlin.anyOrNull<UserAccount>(),
            org.mockito.kotlin.eq("1234567890123456"),
            org.mockito.kotlin.eq(NOW)
        )

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.updateMe(
                "google-sub-123",
                UpdateMyProfileRequest("1234567890123456", null)
            )
        }).isInstanceOfSatisfying<AuthApiException?>(
            AuthApiException::class.java,
            Consumer { exception: AuthApiException ->
                Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.BAD_REQUEST)
                Assertions.assertThat<String?, Any?>(exception.details).containsEntry("maxLength", 15)
            })
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "google-sub-123",
            "user@example.com",
            true,
            "User",
            "User",
            "https://example.com/picture.png",
            Instant.parse("2026-05-08T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }

    companion object { private val NOW: Instant = Instant.parse("2026-08-26T00:00:00Z") }
}
