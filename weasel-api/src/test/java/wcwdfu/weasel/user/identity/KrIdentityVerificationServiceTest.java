package wcwdfu.weasel.user.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.domain.UserCreditLedger;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationPrepareResponse;
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationResultResponse;
import wcwdfu.weasel.user.identity.config.PortOneProperties;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationDetailKr;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationType;
import wcwdfu.weasel.user.identity.domain.UserIdentityVerification;
import wcwdfu.weasel.user.identity.infra.IdentityVerificationDetailKrRepository;
import wcwdfu.weasel.user.identity.infra.PortOneIdentityVerificationClient;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;
import wcwdfu.weasel.user.identity.service.IdentityHashService;
import wcwdfu.weasel.user.identity.service.KrIdentityVerificationService;

@ExtendWith(MockitoExtension.class)
class KrIdentityVerificationServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Mock
    private PortOneIdentityVerificationClient portOneClient;

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private UserIdentityVerificationRepository identityVerificationRepository;

    @Mock
    private IdentityVerificationDetailKrRepository detailKrRepository;

    @Mock
    private UserCreditWalletRepository walletRepository;

    @Mock
    private UserCreditLedgerRepository ledgerRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void prepareStoresPendingVerificationOwnedByCurrentUser() {
        UserAccount user = user(1L);
        KrIdentityVerificationService service = service();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);

        PortOneIdentityVerificationPrepareResponse response = service.preparePortOneVerification("google-sub");

        assertThat(response.storeId()).isEqualTo("store-id");
        assertThat(response.channelKey()).isEqualTo("identity-channel-key");
        assertThat(response.identityVerificationId()).startsWith("identity-verification-");

        ArgumentCaptor<UserIdentityVerification> captor = ArgumentCaptor.forClass(UserIdentityVerification.class);
        verify(identityVerificationRepository).save(captor.capture());
        UserIdentityVerification saved = captor.getValue();
        assertThat(saved.belongsTo(user)).isTrue();
        assertThat(saved.getStatus()).isEqualTo(IdentityVerificationStatus.PENDING);
        assertThat(saved.getProviderRef()).isEqualTo(response.identityVerificationId());
    }

    @Test
    void completeGrantsTrialTokensOnlyForFirstCi() throws Exception {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(0L);
        UserIdentityVerification pending = pendingVerification(user, "identity-verification-1");
        KrIdentityVerificationService service = service();
        JsonNode verification = verifiedResponse("ci-1", "01012345678");
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
        when(portOneClient.getIdentityVerification("identity-verification-1")).thenReturn(verification);
        when(identityVerificationRepository.findByProviderAndProviderRef("PORTONE", "identity-verification-1"))
            .thenReturn(Optional.of(pending));
        when(detailKrRepository.findByCiHash(any())).thenReturn(Optional.empty());
        executeTransactions();

        PortOneIdentityVerificationResultResponse result = service.completePortOneVerification(
            "google-sub",
            "identity-verification-1"
        );

        assertThat(result.verified()).isTrue();
        assertThat(result.trialGranted()).isTrue();
        assertThat(result.duplicateIdentity()).isFalse();
        assertThat(result.tokenBalance()).isEqualTo(3L);
        assertThat(wallet.getTokenBalance()).isEqualTo(3L);
        assertThat(pending.getStatus()).isEqualTo(IdentityVerificationStatus.VERIFIED);
        verify(detailKrRepository).save(any(IdentityVerificationDetailKr.class));
        verify(ledgerRepository).save(any(UserCreditLedger.class));
    }

    @Test
    void completeMarksDuplicateCiVerifiedWithoutGrantingTrialTokens() throws Exception {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(0L);
        UserIdentityVerification pending = pendingVerification(user, "identity-verification-1");
        KrIdentityVerificationService service = service();
        JsonNode verification = verifiedResponse("ci-1", "01012345678");
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
        when(portOneClient.getIdentityVerification("identity-verification-1")).thenReturn(verification);
        when(identityVerificationRepository.findByProviderAndProviderRef("PORTONE", "identity-verification-1"))
            .thenReturn(Optional.of(pending));
        when(detailKrRepository.findByCiHash(any())).thenReturn(Optional.of(mock(IdentityVerificationDetailKr.class)));
        executeTransactions();

        PortOneIdentityVerificationResultResponse result = service.completePortOneVerification(
            "google-sub",
            "identity-verification-1"
        );

        assertThat(result.verified()).isTrue();
        assertThat(result.trialGranted()).isFalse();
        assertThat(result.duplicateIdentity()).isTrue();
        assertThat(result.tokenBalance()).isZero();
        assertThat(wallet.getTokenBalance()).isZero();
        assertThat(pending.getStatus()).isEqualTo(IdentityVerificationStatus.VERIFIED);
        verify(detailKrRepository, never()).save(any(IdentityVerificationDetailKr.class));
        verify(ledgerRepository, never()).save(any(UserCreditLedger.class));
    }

    private KrIdentityVerificationService service() {
        return new KrIdentityVerificationService(
            new PortOneProperties("api-secret", "store-id", "identity-channel-key"),
            portOneClient,
            new IdentityHashService("identity-hash-secret"),
            userAccountService,
            identityVerificationRepository,
            detailKrRepository,
            walletRepository,
            ledgerRepository,
            transactionTemplate
        );
    }

    private UserAccount user(Long id) {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private UserIdentityVerification pendingVerification(UserAccount user, String identityVerificationId) {
        return new UserIdentityVerification(
            user,
            "KR",
            IdentityVerificationType.IDENTITY,
            IdentityVerificationStatus.PENDING,
            "PORTONE",
            identityVerificationId,
            null,
            Instant.now().plusSeconds(600)
        );
    }

    private JsonNode verifiedResponse(String ci, String phoneNumber) throws Exception {
        return OBJECT_MAPPER.readTree("""
            {
              "status": "VERIFIED",
              "verifiedCustomer": {
                "ci": "%s",
                "phoneNumber": "%s",
                "di": "di-1",
                "operator": "SKT"
              }
            }
            """.formatted(ci, phoneNumber));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void executeTransactions() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
    }
}
