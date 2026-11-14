package wcwdfu.weasel.user.identity.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.UUID

import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.credit.domain.UserCreditLedger
import wcwdfu.weasel.user.credit.domain.UserCreditLedgerType
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationPrepareResponse
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationResultResponse
import wcwdfu.weasel.user.identity.config.PortOneProperties
import wcwdfu.weasel.user.identity.domain.IdentityVerificationDetailKr
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus
import wcwdfu.weasel.user.identity.domain.IdentityVerificationType
import wcwdfu.weasel.user.identity.domain.UserIdentityVerification
import wcwdfu.weasel.user.identity.infra.IdentityVerificationDetailKrRepository
import wcwdfu.weasel.user.identity.infra.PortOneIdentityVerificationClient
import wcwdfu.weasel.user.identity.infra.PortOneIdentityVerificationJson
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.Supplier

@Service
class KrIdentityVerificationService(
    private val portOneProperties: PortOneProperties,
    private val portOneClient: PortOneIdentityVerificationClient,
    private val identityHashService: IdentityHashService,
    private val userAccountService: UserAccountService,
    private val identityVerificationRepository: UserIdentityVerificationRepository,
    private val detailKrRepository: IdentityVerificationDetailKrRepository,
    private val walletRepository: UserCreditWalletRepository,
    private val ledgerRepository: UserCreditLedgerRepository,
    private val transactionTemplate: TransactionTemplate
) {
    fun preparePortOneVerification(googleSub: String?): PortOneIdentityVerificationPrepareResponse {
        portOneProperties.validateReady()
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val identityVerificationId = "identity-verification-" + UUID.randomUUID()

        identityVerificationRepository.save<UserIdentityVerification>(
            UserIdentityVerification(
                user,
                JURISDICTION_KR,
                IdentityVerificationType.IDENTITY,
                IdentityVerificationStatus.PENDING,
                PROVIDER_PORTONE,
                identityVerificationId,
                null,
                Instant.now().plus(VERIFICATION_TTL)
            )
        )

        return PortOneIdentityVerificationPrepareResponse(
            portOneProperties.storeId(),
            portOneProperties.identityChannelKey(),
            identityVerificationId
        )
    }

    fun completePortOneVerification(
        googleSub: String?,
        identityVerificationId: String?
    ): PortOneIdentityVerificationResultResponse? {
        require(!(identityVerificationId == null || identityVerificationId.isJavaBlank())) { "identityVerificationId is required." }

        val verification = portOneClient.getIdentityVerification(identityVerificationId)
        return transactionTemplate.execute<PortOneIdentityVerificationResultResponse?>(TransactionCallback { status: TransactionStatus ->
            completeVerifiedIdentity(
                googleSub,
                identityVerificationId,
                verification
            )
        })
    }

    private fun completeVerifiedIdentity(
        googleSub: String?,
        identityVerificationId: String?,
        verification: JsonNode?
    ): PortOneIdentityVerificationResultResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val wallet = walletRepository.findByUserAccountId(user.id)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Credit wallet not found for user: " + user.id) })
        val pendingVerification = identityVerificationRepository
            .findByProviderAndProviderRef(PROVIDER_PORTONE, identityVerificationId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared identity verification not found.") })

        require(pendingVerification.belongsTo(user)) { "Identity verification does not belong to current user." }

        if (pendingVerification.status == IdentityVerificationStatus.VERIFIED) {
            return PortOneIdentityVerificationResultResponse(true, false, false, wallet.tokenBalance)
        }

        val now = Instant.now()
        if (pendingVerification.isExpired(now)) {
            pendingVerification.markExpired()
            return PortOneIdentityVerificationResultResponse(false, false, false, wallet.tokenBalance)
        }

        val portOneStatus = PortOneIdentityVerificationJson.textValue(verification, "status")
        if ("VERIFIED" != portOneStatus) {
            if ("FAILED" == portOneStatus) pendingVerification.markFailed()
            return PortOneIdentityVerificationResultResponse(false, false, false, wallet.tokenBalance)
        }

        val ciHash = identityHashService.hmacSha256(
            PortOneIdentityVerificationJson.requiredTextValue(verification, "ci")
        )
        if (detailKrRepository.findByCiHash(ciHash).isPresent()) {
            pendingVerification.markVerified(now)
            return PortOneIdentityVerificationResultResponse(true, false, true, wallet.tokenBalance)
        }
        val phoneE164 = KrPhoneNumbers.normalizeE164(
            PortOneIdentityVerificationJson.requiredTextValue(verification, "phoneNumber")
        )
        val phoneHash = identityHashService.hmacSha256(phoneE164)
        val di = PortOneIdentityVerificationJson.textValue(verification, "di")
        val diHash = if (di == null) null else identityHashService.hmacSha256(di)
        val carrier = PortOneIdentityVerificationJson.textValue(verification, "operator")

        pendingVerification.markVerified(now)
        detailKrRepository.save<IdentityVerificationDetailKr>(
            IdentityVerificationDetailKr(
                pendingVerification,
                phoneE164,
                phoneHash,
                ciHash,
                diHash,
                carrier
            )
        )

        wallet.addTokens(TRIAL_TOKEN_AMOUNT)
        ledgerRepository.save<UserCreditLedger>(
            UserCreditLedger(
                user,
                UserCreditLedgerType.TRIAL_GRANT,
                TRIAL_TOKEN_AMOUNT,
                wallet.tokenBalance,
                "IDENTITY_VERIFICATION",
                identityVerificationId,
                "KR_PORTONE_FIRST_CI"
            )
        )

        return PortOneIdentityVerificationResultResponse(true, true, false, wallet.tokenBalance)
    }

    companion object {
        private const val TRIAL_TOKEN_AMOUNT = 3L
        private val VERIFICATION_TTL: Duration = Duration.ofMinutes(30)
        private const val PROVIDER_PORTONE = "PORTONE"
        private const val JURISDICTION_KR = "KR"
    }
}
