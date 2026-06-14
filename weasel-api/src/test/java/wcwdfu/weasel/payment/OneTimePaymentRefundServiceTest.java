package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot;
import wcwdfu.weasel.user.credit.lot.infra.UserCreditLotRepository;
import wcwdfu.weasel.payment.api.request.RefundOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.response.RefundOneTimePaymentResponse;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentProductType;
import wcwdfu.weasel.payment.domain.PaymentRefund;
import wcwdfu.weasel.payment.domain.PaymentRefundStatus;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.infra.PaymentRefundRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePaymentCancellation;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.service.OneTimePaymentRefundService;

@ExtendWith(MockitoExtension.class)
class OneTimePaymentRefundServiceTest {

    @Mock
    private PortOnePaymentClient portOnePaymentClient;

    @Mock
    private UserAccountService userAccountService;

    @Mock
    private PaymentTransactionRepository paymentTransactionRepository;

    @Mock
    private PaymentRefundRepository paymentRefundRepository;

    @Mock
    private UserCreditWalletRepository walletRepository;

    @Mock
    private UserCreditLedgerRepository ledgerRepository;

    @Mock
    private UserCreditLotRepository creditLotRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void refundSubtractsUnusedTokenLotAfterPortOneCancelSucceeds() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(500L);
        PaymentTransaction transaction = paidTransaction(user, Instant.now());
        UserCreditLot lot = new UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L));
        OneTimePaymentRefundService service = service();
        mockRefundableState(user, transaction, lot, wallet);
        when(portOnePaymentClient.cancelPayment("payment-1", "refund reason", 4900L))
            .thenReturn(new PortOnePaymentCancellation(
                "cancel-1",
                "SUCCEEDED",
                Instant.parse("2026-06-09T00:00:00Z"),
                null
            ));
        when(paymentRefundRepository.save(any(PaymentRefund.class))).thenAnswer(invocation -> invocation.getArgument(0));
        executeTransactions();

        RefundOneTimePaymentResponse response = service.refund(
            "google-sub",
            new RefundOneTimePaymentRequest("payment-1", "refund reason")
        );

        assertThat(response.refundRequested()).isTrue();
        assertThat(response.refundSucceeded()).isTrue();
        assertThat(response.cancellationId()).isEqualTo("cancel-1");
        assertThat(response.refundedAmount()).isEqualTo(4900L);
        assertThat(response.tokenBalance()).isZero();
        assertThat(wallet.getTokenBalance()).isZero();
        assertThat(lot.getRemainingAmount()).isZero();
        assertThat(transaction.getStatus()).isEqualTo(PaymentTransactionStatus.REFUNDED);
        verify(ledgerRepository).save(any(UserCreditLedger.class));
    }

    @Test
    void refundRejectsUsedTokenLotBeforeCallingPortOne() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(200L);
        PaymentTransaction transaction = paidTransaction(user, Instant.now());
        UserCreditLot lot = new UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L));
        ReflectionTestUtils.setField(lot, "remainingAmount", 200L);
        OneTimePaymentRefundService service = service();
        mockRefundableState(user, transaction, lot, wallet);
        executeTransactions();

        assertThatThrownBy(() -> service.refund(
            "google-sub",
            new RefundOneTimePaymentRequest("payment-1", "refund reason")
        ))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Used token lot");
        verify(portOnePaymentClient, never()).cancelPayment(any(), any(), anyLong());
        verify(ledgerRepository, never()).save(any(UserCreditLedger.class));
    }

    @Test
    void refundRequestedDoesNotSubtractTokensUntilCancelSucceeds() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(500L);
        PaymentTransaction transaction = paidTransaction(user, Instant.now());
        UserCreditLot lot = new UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L));
        OneTimePaymentRefundService service = service();
        mockRefundableState(user, transaction, lot, wallet);
        when(portOnePaymentClient.cancelPayment("payment-1", "refund reason", 4900L))
            .thenReturn(new PortOnePaymentCancellation("cancel-1", "REQUESTED", null, null));
        when(paymentRefundRepository.save(any(PaymentRefund.class))).thenAnswer(invocation -> invocation.getArgument(0));
        executeTransactions();

        RefundOneTimePaymentResponse response = service.refund(
            "google-sub",
            new RefundOneTimePaymentRequest("payment-1", "refund reason")
        );

        assertThat(response.refundRequested()).isTrue();
        assertThat(response.refundSucceeded()).isFalse();
        assertThat(response.tokenBalance()).isEqualTo(500L);
        assertThat(wallet.getTokenBalance()).isEqualTo(500L);
        assertThat(lot.getRemainingAmount()).isEqualTo(500L);
        assertThat(transaction.getStatus()).isEqualTo(PaymentTransactionStatus.PAID);
        verify(ledgerRepository, never()).save(any(UserCreditLedger.class));
    }

    @Test
    void completeRequestedRefundSubtractsTokensAfterCancelWebhook() {
        UserAccount user = user(1L);
        UserCreditWallet wallet = new UserCreditWallet(500L);
        PaymentTransaction transaction = paidTransaction(user, Instant.now());
        UserCreditLot lot = new UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L));
        PaymentRefund refund = new PaymentRefund(transaction, "refund reason");
        OneTimePaymentRefundService service = service();
        when(paymentRefundRepository.findByPaymentTransactionPaymentId("payment-1")).thenReturn(Optional.of(refund));
        when(paymentTransactionRepository.findByPaymentId("payment-1")).thenReturn(Optional.of(transaction));
        when(creditLotRepository.findByPaymentTransactionPaymentId("payment-1")).thenReturn(Optional.of(lot));
        when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
        executeTransactions();

        boolean completed = service.completeRequestedRefund(
            "payment-1",
            new PortOnePayment(
                "payment-1",
                "CANCELED",
                4900L,
                "KRW",
                transaction.getPaidAt(),
                "cancel-1",
                Instant.parse("2026-06-09T00:00:00Z")
            )
        );

        assertThat(completed).isTrue();
        assertThat(refund.getStatus()).isEqualTo(PaymentRefundStatus.SUCCEEDED);
        assertThat(refund.getCancellationId()).isEqualTo("cancel-1");
        assertThat(wallet.getTokenBalance()).isZero();
        assertThat(lot.getRemainingAmount()).isZero();
        assertThat(transaction.getStatus()).isEqualTo(PaymentTransactionStatus.REFUNDED);
        verify(ledgerRepository).save(any(UserCreditLedger.class));
    }

    private void mockRefundableState(
        UserAccount user,
        PaymentTransaction transaction,
        UserCreditLot lot,
        UserCreditWallet wallet
    ) {
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(paymentTransactionRepository.findByPaymentId("payment-1")).thenReturn(Optional.of(transaction));
        when(paymentRefundRepository.existsByPaymentTransactionPaymentId("payment-1")).thenReturn(false);
        when(creditLotRepository.findByPaymentTransactionPaymentId("payment-1")).thenReturn(Optional.of(lot));
        lenient().when(walletRepository.findByUserAccountId(1L)).thenReturn(Optional.of(wallet));
    }

    private OneTimePaymentRefundService service() {
        return new OneTimePaymentRefundService(
            portOnePaymentClient,
            userAccountService,
            paymentTransactionRepository,
            paymentRefundRepository,
            walletRepository,
            ledgerRepository,
            creditLotRepository,
            transactionTemplate
        );
    }

    private PaymentTransaction paidTransaction(UserAccount user, Instant paidAt) {
        PaymentTransaction transaction = new PaymentTransaction(
            user,
            tokenProduct(),
            "payment-1",
            PaymentTransactionType.ONE_TIME,
            "PORTONE",
            "one-time-channel-key",
            "500 tokens"
        );
        transaction.markPaid(paidAt);
        return transaction;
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

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void executeTransactions() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
    }
}
