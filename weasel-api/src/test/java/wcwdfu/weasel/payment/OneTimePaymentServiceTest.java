package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.domain.UserCreditLedger;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot;
import wcwdfu.weasel.user.credit.lot.infra.UserCreditLotRepository;
import wcwdfu.weasel.payment.api.request.ConfirmOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.request.PrepareOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.response.ConfirmOneTimePaymentResponse;
import wcwdfu.weasel.payment.api.response.PrepareOneTimePaymentResponse;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.PaymentAgreement;
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.infra.PaymentAgreementRepository;
import wcwdfu.weasel.payment.infra.PaymentProductRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.service.OneTimePaymentService;

@ExtendWith(MockitoExtension.class)
class OneTimePaymentServiceTest {

    @Mock
    private PortOnePaymentClient portOnePaymentClient;

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private PaymentProductRepository paymentProductRepository;

    @Mock
    private PaymentTransactionRepository paymentTransactionRepository;

    @Mock
    private PaymentAgreementRepository paymentAgreementRepository;

    @Mock
    private UserCreditWalletRepository walletRepository;

    @Mock
    private UserCreditLedgerRepository ledgerRepository;

    @Mock
    private UserCreditLotRepository creditLotRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void prepareCreatesReadyTransactionAfterAgreement() {
        UserAccount user = user(1L);
        PaymentProduct product = tokenProduct();
        OneTimePaymentService service = service();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(paymentProductRepository.findByCode("token_500")).thenReturn(Optional.of(product));
        when(paymentTransactionRepository.save(any(PaymentTransaction.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        PrepareOneTimePaymentResponse response = service.prepare(
            "google-sub",
            new PrepareOneTimePaymentRequest("token_500", true, true, true)
        );

        assertThat(response.storeId()).isEqualTo("store-id");
        assertThat(response.channelKey()).isEqualTo("one-time-channel-key");
        assertThat(response.paymentId()).startsWith("payment-");
        assertThat(response.amount()).isEqualTo(4900L);
        assertThat(response.currency()).isEqualTo("KRW");
        assertThat(response.tokenAmount()).isEqualTo(500L);
        assertThat(response.tokenExpiresInDays()).isEqualTo(365);
        assertThat(response.customer().fullName()).isEqualTo("User");
        assertThat(response.customer().phoneNumber()).isEqualTo("+821012345678");
        assertThat(response.customer().email()).isEqualTo("user@example.com");

        ArgumentCaptor<PaymentTransaction> transactionCaptor = ArgumentCaptor.forClass(PaymentTransaction.class);
        verify(paymentTransactionRepository).save(transactionCaptor.capture());
        assertThat(transactionCaptor.getValue().getStatus()).isEqualTo(PaymentTransactionStatus.READY);
        assertThat(transactionCaptor.getValue().belongsTo(user)).isTrue();
        verify(paymentAgreementRepository).save(any(PaymentAgreement.class));
    }

    @Test
    void prepareRejectsNullAgreementValues() {
        OneTimePaymentService service = service();

        assertThatThrownBy(() -> service.prepare(
            "google-sub",
            new PrepareOneTimePaymentRequest("token_500", null, true, true)
        ))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("agreements");
        verify(paymentTransactionRepository, never()).save(any(PaymentTransaction.class));
    }

    @Test
    void prepareRejectsUserWithoutPaymentContactPhone() {
        OneTimePaymentService service = service();
        UserAccount user = user(1L);
        user.updateContactPhone(null);
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);

        assertThatThrownBy(() -> service.prepare(
            "google-sub",
            new PrepareOneTimePaymentRequest("token_500", true, true, true)
        ))
            .isInstanceOf(PaymentPhoneRequiredException.class)
            .hasMessageContaining("contact phone number");
        verify(paymentTransactionRepository, never()).save(any(PaymentTransaction.class));
    }

    @Test
    void confirmGrantsTokenLotOnlyAfterPortOnePaidVerification() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(0L);
        PaymentTransaction transaction = transaction(user);
        Instant paidAt = Instant.parse("2026-06-04T00:00:00Z");
        OneTimePaymentService service = service();
        when(portOnePaymentClient.getPayment("payment-1"))
            .thenReturn(new PortOnePayment("payment-1", "PAID", 4900L, "KRW", paidAt, null, null));
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
        when(paymentTransactionRepository.findByPaymentId("payment-1")).thenReturn(Optional.of(transaction));
        executeTransactions();

        ConfirmOneTimePaymentResponse response = service.confirm(
            "google-sub",
            new ConfirmOneTimePaymentRequest("payment-1")
        );

        assertThat(response.paid()).isTrue();
        assertThat(response.tokenGranted()).isTrue();
        assertThat(response.tokenBalance()).isEqualTo(500L);
        assertThat(response.grantedTokenAmount()).isEqualTo(500L);
        assertThat(response.tokenExpiresAt()).isEqualTo(paidAt.plusSeconds(365L * 24L * 60L * 60L));
        assertThat(transaction.getStatus()).isEqualTo(PaymentTransactionStatus.PAID);
        assertThat(wallet.getTokenBalance()).isEqualTo(500L);
        verify(creditLotRepository).save(any(UserCreditLot.class));
        verify(ledgerRepository).save(any(UserCreditLedger.class));
    }

    @Test
    void confirmDoesNotGrantTokensAgainForAlreadyPaidTransaction() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(500L);
        PaymentTransaction transaction = transaction(user);
        Instant paidAt = Instant.parse("2026-06-04T00:00:00Z");
        transaction.markPaid(paidAt);
        UserCreditLot lot = new UserCreditLot(user, transaction, 500L, paidAt.plusSeconds(365L * 24L * 60L * 60L));
        OneTimePaymentService service = service();
        when(portOnePaymentClient.getPayment("payment-1"))
            .thenReturn(new PortOnePayment("payment-1", "PAID", 4900L, "KRW", paidAt, null, null));
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
        when(paymentTransactionRepository.findByPaymentId("payment-1")).thenReturn(Optional.of(transaction));
        when(creditLotRepository.findByPaymentTransactionPaymentId("payment-1")).thenReturn(Optional.of(lot));
        executeTransactions();

        ConfirmOneTimePaymentResponse response = service.confirm(
            "google-sub",
            new ConfirmOneTimePaymentRequest("payment-1")
        );

        assertThat(response.paid()).isTrue();
        assertThat(response.tokenGranted()).isFalse();
        assertThat(response.tokenBalance()).isEqualTo(500L);
        verify(creditLotRepository, never()).save(any(UserCreditLot.class));
        verify(ledgerRepository, never()).save(any(UserCreditLedger.class));
    }

    @Test
    void confirmRejectsDifferentAmount() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(0L);
        PaymentTransaction transaction = transaction(user);
        OneTimePaymentService service = service();
        when(portOnePaymentClient.getPayment("payment-1"))
            .thenReturn(new PortOnePayment("payment-1", "PAID", 1000L, "KRW", Instant.now(), null, null));
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
        when(paymentTransactionRepository.findByPaymentId("payment-1")).thenReturn(Optional.of(transaction));
        executeTransactions();

        assertThatThrownBy(() -> service.confirm("google-sub", new ConfirmOneTimePaymentRequest("payment-1")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("amount");
        verify(creditLotRepository, never()).save(any(UserCreditLot.class));
        verify(ledgerRepository, never()).save(any(UserCreditLedger.class));
    }

    private OneTimePaymentService service() {
        return new OneTimePaymentService(
            new PortOnePaymentProperties("api-secret", "store-id", "one-time-channel-key", "billing-channel-key"),
            portOnePaymentClient,
            userAccountService,
            paymentProductRepository,
            paymentTransactionRepository,
            paymentAgreementRepository,
            walletRepository,
            ledgerRepository,
            creditLotRepository,
            transactionTemplate
        );
    }

    private PaymentProduct tokenProduct() {
        return new PaymentProduct(
            "token_500",
            "500 tokens",
            PaymentProductType.ONE_TIME_TOKEN,
            4900L,
            "KRW",
            500L,
            null,
            null,
            null,
            true
        );
    }

    private PaymentTransaction transaction(UserAccount user) {
        return new PaymentTransaction(
            user,
            tokenProduct(),
            "payment-1",
            PaymentTransactionType.ONE_TIME,
            "PORTONE",
            "one-time-channel-key",
            "500 tokens"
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
        user.updateContactPhone(InternationalPhoneNumber.parse("+821012345678"));
        return user;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void executeTransactions() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
    }
}
