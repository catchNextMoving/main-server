package wcwdfu.weasel.user.identity

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.credit.domain.UserCreditLedger
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.identity.config.PortOneProperties
import wcwdfu.weasel.user.identity.domain.IdentityVerificationDetailKr
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus
import wcwdfu.weasel.user.identity.domain.IdentityVerificationType
import wcwdfu.weasel.user.identity.domain.UserIdentityVerification
import wcwdfu.weasel.user.identity.infra.IdentityVerificationDetailKrRepository
import wcwdfu.weasel.user.identity.infra.PortOneIdentityVerificationClient
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository
import wcwdfu.weasel.user.identity.service.IdentityHashService
import wcwdfu.weasel.user.identity.service.KrIdentityVerificationService
import java.time.Instant
import java.util.*

@ExtendWith(MockitoExtension::class)
class KrIdentityVerificationServiceTest {
    @Mock
    private lateinit var portOneClient: PortOneIdentityVerificationClient

    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var identityVerificationRepository: UserIdentityVerificationRepository

    @Mock
    private lateinit var detailKrRepository: IdentityVerificationDetailKrRepository

    @Mock
    private lateinit var walletRepository: UserCreditWalletRepository

    @Mock
    private lateinit var ledgerRepository: UserCreditLedgerRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun completeRejectsMissingReferenceThroughTheController() {
        val principal = org.mockito.kotlin.mock<org.springframework.security.oauth2.core.user.OAuth2User>()
        org.mockito.kotlin.whenever(principal.getAttribute<String>("sub")).thenReturn("google-sub")
        val controller = wcwdfu.weasel.user.identity.api.IdentityVerificationController(service())
        Assertions.assertThatThrownBy {
            controller.complete(principal, wcwdfu.weasel.user.identity.api.request.CompletePortOneIdentityVerificationRequest(null))
        }.isInstanceOf(IllegalArgumentException::class.java).hasMessage("identityVerificationId is required.")
        Mockito.verifyNoInteractions(portOneClient, userAccountService, identityVerificationRepository, walletRepository, transactionTemplate)
    }

    @Test
    fun prepareStoresPendingVerificationOwnedByCurrentUser() {
        val user = user(1L)
        val service = service()
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)

        val response = service.preparePortOneVerification("google-sub")

        Assertions.assertThat(response.storeId).isEqualTo("store-id")
        Assertions.assertThat(response.channelKey).isEqualTo("identity-channel-key")
        Assertions.assertThat(response.identityVerificationId).startsWith("identity-verification-")

        val captor = org.mockito.kotlin.argumentCaptor<UserIdentityVerification>()
        Mockito.verify<UserIdentityVerificationRepository>(identityVerificationRepository)
            .save<UserIdentityVerification>(captor.capture())
        val saved = captor.lastValue
        Assertions.assertThat(saved.belongsTo(user)).isTrue()
        Assertions.assertThat<IdentityVerificationStatus?>(saved.status)
            .isEqualTo(IdentityVerificationStatus.PENDING)
        Assertions.assertThat(saved.providerRef).isEqualTo(response.identityVerificationId)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun completeGrantsTrialTokensOnlyForFirstCi() {
        val user = user(1L)
        val wallet = UserCreditWallet(0L)
        val pending = pendingVerification(user, "identity-verification-1")
        val service = service()
        val verification = verifiedResponse("ci-1", "01012345678")
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L))
            .thenReturn(Optional.of<UserCreditWallet>(wallet))
        org.mockito.kotlin.whenever(portOneClient.getIdentityVerification("identity-verification-1"))
            .thenReturn(verification)
        org.mockito.kotlin.whenever(
            identityVerificationRepository.findByProviderAndProviderRef(
                "PORTONE",
                "identity-verification-1"
            )
        )
            .thenReturn(Optional.of<UserIdentityVerification>(pending))
        org.mockito.kotlin.whenever(detailKrRepository.findByCiHash(org.mockito.kotlin.anyOrNull<String>()))
            .thenReturn(
                Optional.empty<IdentityVerificationDetailKr>()
            )
        executeTransactions()

        val result = service.completePortOneVerification(
            "google-sub",
            "identity-verification-1"
        )

        Assertions.assertThat(result!!.verified).isTrue()
        Assertions.assertThat(result.trialGranted).isTrue()
        Assertions.assertThat(result.duplicateIdentity).isFalse()
        Assertions.assertThat(result.tokenBalance).isEqualTo(3L)
        Assertions.assertThat(wallet.tokenBalance).isEqualTo(3L)
        Assertions.assertThat<IdentityVerificationStatus?>(pending.status)
            .isEqualTo(IdentityVerificationStatus.VERIFIED)
        Mockito.verify<IdentityVerificationDetailKrRepository>(detailKrRepository).save<IdentityVerificationDetailKr>(
            org.mockito.kotlin.any<IdentityVerificationDetailKr>()
        )
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun completeMarksDuplicateCiVerifiedWithoutGrantingTrialTokens() {
        val user = user(1L)
        val wallet = UserCreditWallet(0L)
        val pending = pendingVerification(user, "identity-verification-1")
        val service = service()
        val verification = verifiedResponse("ci-1", "01012345678")
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L))
            .thenReturn(Optional.of<UserCreditWallet>(wallet))
        org.mockito.kotlin.whenever(portOneClient.getIdentityVerification("identity-verification-1"))
            .thenReturn(verification)
        org.mockito.kotlin.whenever(
            identityVerificationRepository.findByProviderAndProviderRef(
                "PORTONE",
                "identity-verification-1"
            )
        )
            .thenReturn(Optional.of<UserIdentityVerification>(pending))
        org.mockito.kotlin.whenever(detailKrRepository.findByCiHash(org.mockito.kotlin.anyOrNull<String>()))
            .thenReturn(
                Optional.of<IdentityVerificationDetailKr>(
                    Mockito.mock<IdentityVerificationDetailKr>(
                        IdentityVerificationDetailKr::class.java
                    )
                )
            )
        executeTransactions()

        val result = service.completePortOneVerification(
            "google-sub",
            "identity-verification-1"
        )

        Assertions.assertThat(result!!.verified).isTrue()
        Assertions.assertThat(result.trialGranted).isFalse()
        Assertions.assertThat(result.duplicateIdentity).isTrue()
        Assertions.assertThat(result.tokenBalance).isZero()
        Assertions.assertThat(wallet.tokenBalance).isZero()
        Assertions.assertThat<IdentityVerificationStatus?>(pending.status)
            .isEqualTo(IdentityVerificationStatus.VERIFIED)
        Mockito.verify<IdentityVerificationDetailKrRepository>(detailKrRepository, Mockito.never())
            .save<IdentityVerificationDetailKr>(
                org.mockito.kotlin.any<IdentityVerificationDetailKr>()
            )
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository, Mockito.never()).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    private fun service(): KrIdentityVerificationService {
        return KrIdentityVerificationService(
            PortOneProperties("api-secret", "store-id", "identity-channel-key"),
            portOneClient,
            IdentityHashService("identity-hash-secret"),
            userAccountService,
            identityVerificationRepository,
            detailKrRepository,
            walletRepository,
            ledgerRepository,
            transactionTemplate
        )
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }

    private fun pendingVerification(user: UserAccount?, identityVerificationId: String?): UserIdentityVerification {
        return UserIdentityVerification(
            user!!,
            "KR",
            IdentityVerificationType.IDENTITY,
            IdentityVerificationStatus.PENDING,
            "PORTONE",
            identityVerificationId,
            null,
            Instant.now().plusSeconds(600)
        )
    }

    @kotlin.Throws(Exception::class)
    private fun verifiedResponse(ci: String?, phoneNumber: String?): JsonNode? {
        return OBJECT_MAPPER.readTree(
            """{
  "status": "VERIFIED",
  "verifiedCustomer": {
    "ci": "%s",
    "phoneNumber": "%s",
    "di": "di-1",
    "operator": "SKT"
  }
}""".format(ci, phoneNumber)
        )
    }

    private fun executeTransactions() {
        org.mockito.kotlin.whenever(transactionTemplate.execute<Any?>(org.mockito.kotlin.anyOrNull<TransactionCallback<Any?>>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val callback = invocation.getArgument<TransactionCallback<*>?>(0)
                callback.doInTransaction(SimpleTransactionStatus())
            })
    }

    companion object { private val OBJECT_MAPPER = ObjectMapper() }
}
