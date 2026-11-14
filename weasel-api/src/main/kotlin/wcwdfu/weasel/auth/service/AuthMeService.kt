package wcwdfu.weasel.auth.service

import wcwdfu.weasel.user.account.domain.DuplicateNicknameException
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber
import wcwdfu.weasel.user.account.domain.InvalidNicknameException
import wcwdfu.weasel.user.account.domain.NicknamePolicy
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.NicknameChangeCooldownException

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest
import wcwdfu.weasel.auth.api.response.AuthMeResponse
import wcwdfu.weasel.user.account.domain.*
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.account.service.UserAccountTierService
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository
import java.time.Clock
import java.util.function.Function

@Service
class AuthMeService(
    private val userAccountService: UserAccountService,
    private val userCreditWalletRepository: UserCreditWalletRepository,
    private val userIdentityVerificationRepository: UserIdentityVerificationRepository,
    private val accountTierService: UserAccountTierService,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun getMe(googleSub: String?): AuthMeResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        return response(user)
    }

    @Transactional
    fun updateMe(googleSub: String?, request: UpdateMyProfileRequest?): AuthMeResponse {
        if (request == null || (request.nickname == null && request.phoneNumber == null)) {
            throw invalidProfile("nickname or phoneNumber is required.", java.util.Map.of<String, Any?>())
        }
        val user = userAccountService.getByGoogleSubForUpdateOrThrow(googleSub)
        if (request.nickname != null) updateNickname(user, request.nickname)
        if (request.phoneNumber != null) updatePhoneNumber(user, request.phoneNumber)
        return response(user)
    }

    private fun response(user: UserAccount): AuthMeResponse {
        val tokenBalance = userCreditWalletRepository.findByUserAccountId(user.id)
            .map<Long>(Function { wallet: UserCreditWallet -> wallet.tokenBalance })
            .orElse(0L)
        val identityVerified = userIdentityVerificationRepository.existsByUserAccountIdAndStatus(
            user.id,
            IdentityVerificationStatus.VERIFIED
        )
        return AuthMeResponse.Companion.from(
            user,
            accountTierService.resolve(user.id),
            tokenBalance,
            identityVerified
        )
    }

    private fun updateNickname(user: UserAccount, requestedNickname: String?) {
        val now = clock.instant()
        try { userAccountService.changeNickname(user, requestedNickname, now) } catch (exception: InvalidNicknameException) {
            val details = if ("too_long" == exception.reason)
                java.util.Map.of<String, Any?>("parameter", "nickname", "maxLength", NicknamePolicy.MAX_LENGTH)
            else
                java.util.Map.of<String, Any?>("parameter", "nickname")
            throw invalidProfile(exception.message, details)
        } catch (exception: DuplicateNicknameException) {
            throw AuthApiException(
                HttpStatus.CONFLICT,
                "NICKNAME_ALREADY_EXISTS",
                "Nickname is already in use.",
                java.util.Map.of<String, Any?>("parameter", "nickname")
            )
        } catch (exception: NicknameChangeCooldownException) {
            throw AuthApiException(
                HttpStatus.CONFLICT,
                "NICKNAME_CHANGE_COOLDOWN",
                "Nickname can only be changed once every seven days.",
                java.util.Map.of<String, Any?>("availableAt", exception.availableAt)
            )
        }
    }

    private fun updatePhoneNumber(user: UserAccount, requestedPhoneNumber: String?) {
        try { user.updateContactPhone(InternationalPhoneNumber.parse(requestedPhoneNumber!!)) } catch (exception: IllegalArgumentException) {
            throw invalidProfile(
                "A valid international phone number with country code is required.",
                java.util.Map.of<String, Any?>("parameter", "phoneNumber")
            )
        }
    }

    private fun invalidProfile(message: String?, details: MutableMap<String, Any?>?): AuthApiException {
        return AuthApiException(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_REQUEST", message, details)
    }
}
