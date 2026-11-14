package wcwdfu.weasel.tradingjournal

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.user.OAuth2User
import wcwdfu.weasel.tradingjournal.api.TradingJournalController
import wcwdfu.weasel.tradingjournal.api.TradingJournalRequests.Connect
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceWalletUserDataClient
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher
import wcwdfu.weasel.tradingjournal.service.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Duration

class TradingJournalInputContractTest {
    @Test
    fun missingCredentialsKeepTheBadRequestContractThroughTheController() {
        val repository = mock<TradingJournalRepository>()
        val cipher = mock<TradingCredentialCipher>()
        val client = mock<BinanceUsdmUserDataClient>()
        val walletClient = mock<BinanceWalletUserDataClient>()
        val query = mock<TradingJournalQueryService>()
        val accounts = mock<UserAccountService>()
        val user = mock<UserAccount>()
        val principal = mock<OAuth2User>()
        whenever(principal.getAttribute<String>("sub")).thenReturn("subject")
        whenever(accounts.getByGoogleSubOrThrow("subject")).thenReturn(user)
        whenever(user.id).thenReturn(7L)
        val service = TradingJournalSyncService(
            repository, cipher, client, walletClient, mock(), mock(), mock(), 1, Duration.ofSeconds(1), mock()
        )
        val controller = TradingJournalController(accounts, repository, service, query)
        for (request in listOf(Connect(null, "secret"), Connect("key", null), Connect(null, null))) {
            assertThatThrownBy { controller.connect(principal, request) }
                .isInstanceOfSatisfying(TradingJournalApiException::class.java) {
                    assertThat(it.status).isEqualTo(HttpStatus.BAD_REQUEST)
                    assertThat(it.code).isEqualTo("TRADING_INVALID_CREDENTIALS")
                }
        }
        verifyNoInteractions(repository, cipher, client, walletClient, query)
    }
}
