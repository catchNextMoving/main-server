package wcwdfu.weasel.tradingjournal.service

import java.util.Base64
import java.util.Optional
import java.util.UUID
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionCoverageRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindowRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.UnidentifiedConnectionRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceJournalClientException
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUnsafeApiKeyPermissionsException
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.InstantRange
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceWalletUserDataClient
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.web.client.ResourceAccessException
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.infra.binance.*
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.ArchiveStatus
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer
import java.util.function.Supplier

class TradingJournalSyncServiceTest {
    @Test
    fun refusesUnsafeKeyBeforeSavingConnectionAndReportsEnabledPermissions() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val walletClient: BinanceWalletUserDataClient? =
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java)
        val service = service(
            repository,
            testCipher(),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            walletClient,
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            AtomicReference<Runnable?>()
        )
        Mockito.doThrow(BinanceUnsafeApiKeyPermissionsException(mutableListOf<String>("enableWithdrawals")))
            .`when`<BinanceWalletUserDataClient?>(walletClient)
            .validateReadOnlyPermission(org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>())

        Assertions.assertThatThrownBy(ThrowingCallable { service.connect(7L, "key", "secret") })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("BINANCE_API_KEY_UNSAFE_PERMISSIONS")
                    Assertions.assertThat<String?, Any?>(exception.details)
                        .containsEntry("enabledPermissions", mutableListOf<String>("enableWithdrawals"))
                })
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).upsertConnection(
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyString()
        )
    }

    @Test
    fun refusesSyncStartWhenPermissionsChangedWithoutCreatingAJob() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val walletClient: BinanceWalletUserDataClient? =
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        connection(repository, null)
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key", "secret")
        Mockito.doThrow(BinanceUnsafeApiKeyPermissionsException(mutableListOf<String>("enableFutures")))
            .`when`<BinanceWalletUserDataClient?>(walletClient)
            .validateReadOnlyPermission(org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>())
        val service = service(
            repository,
            cipher,
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            walletClient,
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            AtomicReference<Runnable?>()
        )

        Assertions.assertThatThrownBy(ThrowingCallable { service.start(7L, Instant.now()) })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("BINANCE_API_KEY_UNSAFE_PERMISSIONS")
                    Assertions.assertThat<String?, Any?>(exception.details)
                        .containsEntry("enabledPermissions", mutableListOf<String>("enableFutures"))
                })
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).createQueuedJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
    }

    @Test
    fun stopsRunningSyncWhenPermissionsChangeBeforeImport() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val walletClient: BinanceWalletUserDataClient? =
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val connected = connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionById(connected.id))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(connected.id))
            .thenReturn(ConnectionCoverageRecord(null, null, null))
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.FREE, 3, 50000, 100000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(
            now.minus(
                Duration.ofDays(365)
            )
        )
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key", "secret")
        Mockito.doNothing().doNothing()
            .doThrow(BinanceUnsafeApiKeyPermissionsException(mutableListOf<String>("enableWithdrawals")))
            .`when`<BinanceWalletUserDataClient?>(walletClient)
            .validateReadOnlyPermission(org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>())
        val service = service(
            repository, cipher, client, walletClient, policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java), submitted
        )

        val jobId = service.start(7L, now)
        submitted.get()!!.run()

        Mockito.verify<TradingJournalRepository>(repository)
            .failJob(jobId, "BINANCE_API_KEY_UNSAFE_PERMISSIONS", mutableListOf<String>("enableWithdrawals"))
        Mockito.verify<BinanceUsdmUserDataClient>(client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<BinanceWalletUserDataClient>(walletClient, Mockito.never()).deposits(
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
    }

    @Test
    fun anotherUserCannotConnectTheSameBinanceAccountWithADifferentApiKey() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val service = service(
            repository,
            testCipher(),
            client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            AtomicReference<Runnable?>()
        )
        org.mockito.kotlin.whenever(client.accountAlias(org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()))
            .thenReturn("SgsR")
        org.mockito.kotlin.whenever(
            repository.upsertConnection(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString()
            )
        )
            .thenThrow(DuplicateKeyException("duplicate account alias"))

        Assertions.assertThatThrownBy(ThrowingCallable { service.connect(7L, "another-api-key", "secret") })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(
                        HttpStatus.CONFLICT
                    )
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED")
                    Assertions.assertThat<String?, Any?>(exception.details).isEmpty()
                    Assertions.assertThat(exception.message).doesNotContain("SgsR", "another-api-key")
                })
    }

    @Test
    fun resolvesAnExistingUnidentifiedConnectionBeforeRegisteringAnotherUser() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val cipher = testCipher()
        val oldKey = cipher.encrypt("old-api-key")
        val oldSecret = cipher.encrypt("old-secret")
        org.mockito.kotlin.whenever(repository.findUnidentifiedActiveConnections(7L))
            .thenReturn(
                java.util.List.of<UnidentifiedConnectionRecord>(
                    UnidentifiedConnectionRecord(
                        9L, "old-fingerprint", oldKey.ciphertext, oldKey.iv,
                        oldSecret.ciphertext, oldSecret.iv
                    )
                )
            )
        org.mockito.kotlin.whenever(client.accountAlias(org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()))
            .thenReturn("SgsR")
        org.mockito.kotlin.whenever(
            repository.upsertConnection(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                org.mockito.kotlin.anyOrNull<ByteArray>(),
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString()
            )
        )
            .thenReturn(10L)
        val service = service(
            repository,
            cipher,
            client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            AtomicReference<Runnable?>()
        )

        Assertions.assertThat(service.connect(7L, "new-api-key", "new-secret")).isEqualTo(10L)

        Mockito.verify<TradingJournalRepository>(repository).identifyActiveConnection(9L, "old-fingerprint", "SgsR")
        Mockito.verify<TradingJournalRepository>(repository).upsertConnection(
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.eq("SgsR")
        )
    }

    @Test
    fun unknownExistingAccountIdentityFailsClosed() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        org.mockito.kotlin.whenever(client.accountAlias(org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()))
            .thenReturn("SgsR")
        org.mockito.kotlin.whenever(repository.findUnidentifiedActiveConnections(7L))
            .thenReturn(
                java.util.List.of<UnidentifiedConnectionRecord>(
                    UnidentifiedConnectionRecord(9L, "old-fingerprint", null, null, null, null)
                )
            )
        val service = service(
            repository,
            testCipher(),
            client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            AtomicReference<Runnable?>()
        )

        Assertions.assertThatThrownBy(ThrowingCallable { service.connect(7L, "new-api-key", "new-secret") })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(
                        HttpStatus.SERVICE_UNAVAILABLE
                    )
                    Assertions.assertThat(exception.code)
                        .isEqualTo("TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE")
                })
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).upsertConnection(
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            org.mockito.kotlin.anyOrNull<ByteArray>(),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyString()
        )
    }

    @Test
    fun initialThreeYearsUseYearlyArchivesAndEightyNineDayWalletWindows() {
        val service = TradingJournalSyncService(
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            execution(),
            1,
            Duration.ZERO, checkpoints()!!
        )
        val from = Instant.parse("2023-09-20T02:00:00Z")
        val to = Instant.parse("2026-09-20T02:00:00Z")

        val windows = service.windows(from, to, true)

        Assertions.assertThat<DownloadWindow?>(
            windows.stream().filter { window: DownloadWindow -> "TRADE" == window.kind })
            .hasSize(3)
        Assertions.assertThat<DownloadWindow?>(
            windows.stream().filter { window: DownloadWindow -> "INCOME" == window.kind })
            .hasSize(3)
        Assertions.assertThat<DownloadWindow?>(
            windows.stream().filter { window: DownloadWindow -> "DEPOSIT" == window.kind })
            .hasSize(13)
        Assertions.assertThat<DownloadWindow?>(
            windows.stream().filter { window: DownloadWindow -> "WITHDRAWAL" == window.kind })
            .hasSize(13)
        Assertions.assertThat<DownloadWindow?>(windows).isSortedAccordingTo(
            compareByDescending<DownloadWindow> { it.to }.thenBy { it.kind }
        )
        val trade = windows.stream().filter { window: DownloadWindow -> "TRADE" == window.kind }.toList()
        Assertions.assertThat(trade.first().to).isEqualTo(to)
        Assertions.assertThat(trade.get(1)!!.to).isEqualTo(trade.first().from!!.minusMillis(1))
        Assertions.assertThat(trade.get(2)!!.to).isEqualTo(trade.get(1)!!.from!!.minusMillis(1))
        Assertions.assertThat(trade.last().from).isEqualTo(from)
        val deposits = windows.stream()
            .filter { window: DownloadWindow -> "DEPOSIT" == window.kind }
            .toList()
        Assertions.assertThat(deposits.first().to).isEqualTo(to)
        Assertions.assertThat(deposits.get(1)!!.to).isEqualTo(deposits.first().from!!.minusMillis(1))
        Assertions.assertThat(deposits.last().from).isEqualTo(from)
        Assertions.assertThat(deposits.last().to).isEqualTo(from.plus(Duration.ofDays(89)).minusMillis(1))
    }

    @Test
    fun paidSixYearsCreateSixArchivesPerKind() {
        val service = service(
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java),
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            AtomicReference<Runnable?>()
        )
        val from = Instant.parse("2020-09-21T00:00:00Z")
        val to = Instant.parse("2026-09-21T00:00:00Z")

        val windows = service.windows(from, to, true)

        val trade = windows.stream()
            .filter { window: DownloadWindow -> "TRADE" == window.kind }.toList()
        Assertions.assertThat<DownloadWindow?>(trade).hasSize(6)
        Assertions.assertThat<DownloadWindow?>(
            windows.stream().filter { window: DownloadWindow -> "INCOME" == window.kind }).hasSize(6)
        Assertions.assertThat(trade.first().to).isEqualTo(to)
        Assertions.assertThat(trade.subList(0, 5).last().from)
            .isEqualTo(Instant.parse("2021-09-21T00:00:00Z"))
        Assertions.assertThat(trade.last().from).isEqualTo(from)
    }

    @Test
    fun failedInitialSyncResumesExistingWindowsWithoutRequestingDuplicateArchives() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = TradingJournalSyncService(
            repository,
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            execution(),
            1,
            Duration.ZERO, checkpoints()!!
        )
        val userId = 7L
        val connectionId = 9L
        val failedJobId = UUID.randomUUID()
        val now = Instant.parse("2026-09-20T02:00:00Z")
        org.mockito.kotlin.whenever(repository.findConnection(userId)).thenReturn(
            Optional.of<ConnectionRecord>(
                ConnectionRecord(
                    connectionId, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
                    "fingerprint", "ACTIVE", null, now.minusSeconds(10)
                )
            )
        )
        org.mockito.kotlin.whenever(repository.findActiveJobId(connectionId)).thenReturn(Optional.empty<UUID>())
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(connectionId)).thenReturn(
            ConnectionCoverageRecord(null, null, null)
        )
        val paid = JournalPolicy(JournalTier.PAID, 3, 50000, 100000)
        val cutoff = Instant.parse("2023-09-20T02:00:00Z")
        org.mockito.kotlin.whenever(policyService.resolve(userId)).thenReturn(paid)
        org.mockito.kotlin.whenever(policyService.cutoff(paid, now)).thenReturn(cutoff)
        org.mockito.kotlin.whenever(repository.findLatestFailedFullJobId(connectionId, "INITIAL"))
            .thenReturn(Optional.of<UUID>(failedJobId))
        org.mockito.kotlin.whenever(repository.resumeJob(failedJobId, now)).thenReturn(true)
        val existing = java.util.List.of<DownloadWindowRecord>(
            DownloadWindowRecord(
                "TRADE", cutoff, now, "download-id", "POLLING", 2, null
            )
        )
        org.mockito.kotlin.whenever(repository.findDownloadWindows(failedJobId))
            .thenReturn(existing)

        val result = service.start(userId, now)

        Assertions.assertThat<UUID?>(result).isEqualTo(failedJobId)
        Assertions.assertThat<Runnable?>(submitted.get()).isNull()
        Mockito.verify<TradingJournalRepository>(repository).resumeJob(failedJobId, now)
    }

    @Test
    fun freeToPaidUpgradeBackfillsOnlyTheMissingSixYearRange() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository,
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val cutoff = Instant.parse("2020-09-21T00:00:00Z")
        val existingFrom = Instant.parse("2025-09-20T00:00:00Z")
        connection(repository, now.minusSeconds(60))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L)).thenReturn(
            ConnectionCoverageRecord(
                "FREE", existingFrom, now.minusSeconds(60), 3
            )
        )
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.PAID, 6, 150000, 300000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(cutoff)
        org.mockito.kotlin.whenever(repository.findLatestFailedFullJobId(9L, "BACKFILL"))
            .thenReturn(Optional.empty<UUID>())

        service.start(7L, now)

        val from = org.mockito.kotlin.argumentCaptor<Instant>()
        val to = org.mockito.kotlin.argumentCaptor<Instant>()
        Mockito.verify<TradingJournalRepository>(repository).createQueuedJob(
            org.mockito.kotlin.any<UUID>(),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("BACKFILL"),
            from.capture(),
            to.capture(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        Assertions.assertThat(from.lastValue).isEqualTo(cutoff)
        Assertions.assertThat(to.lastValue).isEqualTo(existingFrom.minusMillis(1))
        Assertions.assertThat<Runnable?>(submitted.get()).isNotNull()
    }

    @Test
    fun existingPaidThreeYearConnectionBackfillsWhenRetentionExpands() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository,
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val cutoff = Instant.parse("2020-09-21T00:00:00Z")
        val existingFrom = Instant.parse("2023-09-21T00:00:00Z")
        connection(repository, now.minusSeconds(60))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L)).thenReturn(
            ConnectionCoverageRecord(
                "PAID", existingFrom, now.minusSeconds(60), 3
            )
        )
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.PAID, 6, 150000, 300000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(cutoff)

        service.start(7L, now)

        Mockito.verify<TradingJournalRepository>(repository).createQueuedJob(
            org.mockito.kotlin.any<UUID>(),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("BACKFILL"),
            org.mockito.kotlin.eq(cutoff),
            org.mockito.kotlin.eq(existingFrom.minusMillis(1)),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        Assertions.assertThat<Runnable?>(submitted.get()).isNotNull()
    }

    @Test
    fun completedPaidSixYearCoverageUsesIncrementalSync() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository,
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        connection(repository, now.minusSeconds(60))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L)).thenReturn(
            ConnectionCoverageRecord(
                "PAID", Instant.parse("2020-09-21T00:00:00Z"), now.minusSeconds(60), 6
            )
        )
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.PAID, 6, 150000, 300000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(Instant.parse("2020-09-21T00:00:00Z"))

        service.start(7L, now)

        Mockito.verify<TradingJournalRepository>(repository).createQueuedJob(
            org.mockito.kotlin.any<UUID>(),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("INCREMENTAL"),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.eq(now),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        Assertions.assertThat<Runnable?>(submitted.get()).isNotNull()
    }

    @Test
    fun exhaustedArchiveQuotaWaitsWithoutSendingAnotherRequest() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository, cipher, client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java), policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java), submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val connected = connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L))
            .thenReturn(ConnectionCoverageRecord(null, null, null))
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.PAID, 6, 150000, 300000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(Instant.parse("2020-09-21T00:00:00Z"))
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key", "secret")

        val jobId = service.start(7L, now)
        submitted.get()!!.run()

        Mockito.verify<TradingJournalRepository>(repository).completePartiallyAndDeferHistory(
            org.mockito.kotlin.eq(jobId),
            org.mockito.kotlin.eq(9L), ArgumentMatchers.isNull<Instant?>(),
            org.mockito.kotlin.eq(now), org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).failJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
    }

    @Test
    fun partialInitialSyncFinishesAndHistoryResumesSeparatelyWithoutRefreshingRecentData() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val retentionService: TradingJournalRetentionService? =
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository,
            cipher,
            client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policyService,
            retentionService,
            submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val oldest = Instant.parse("2020-09-21T00:00:00Z")
        val recentFrom = Instant.parse("2021-09-21T00:00:00Z")
        val jobId = UUID.randomUUID()
        val connected = connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L))
            .thenReturn(ConnectionCoverageRecord(null, null, null))
        org.mockito.kotlin.whenever(repository.findLatestFailedFullJobId(9L, "INITIAL"))
            .thenReturn(Optional.of<UUID>(jobId))
        org.mockito.kotlin.whenever(repository.resumeJob(jobId, now)).thenReturn(true)
        org.mockito.kotlin.whenever(repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.PAID, 6, 150000, 300000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(oldest)
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key", "secret")
        val windows: MutableList<DownloadWindowRecord> = ArrayList<DownloadWindowRecord>()
        for (year in 2025 downTo 2021) {
            val from = Instant.parse(year.toString() + "-09-21T00:00:00Z")
            val to = if (year == 2025)
                now
            else
                from.atZone(ZoneOffset.UTC).plusYears(1).toInstant().minusMillis(1)
            windows.add(DownloadWindowRecord("INCOME", from, to, "id", "IMPORTED", 1, null))
            windows.add(DownloadWindowRecord("TRADE", from, to, "id", "IMPORTED", 1, null))
        }
        val olderTo = recentFrom.minusMillis(1)
        windows.add(DownloadWindowRecord("INCOME", oldest, olderTo, null, "REQUESTED", 0, null))
        windows.add(DownloadWindowRecord("TRADE", oldest, olderTo, null, "REQUESTED", 0, null))
        org.mockito.kotlin.whenever(repository.findDownloadWindows(jobId)).thenReturn(windows)
        org.mockito.kotlin.whenever(repository.findCoverageDownloadWindows(jobId))
            .thenReturn(windows)

        Assertions.assertThat<UUID?>(service.start(7L, now)).isEqualTo(jobId)
        service.run(claim(jobId, "INITIAL", now))

        Mockito.verify<TradingJournalRetentionService>(retentionService)
            .applyAndRebuild(9L, JournalPolicy(JournalTier.PAID, 6, 150000, 300000), now)
        val retryAt = org.mockito.kotlin.argumentCaptor<Instant>()
        Mockito.verify<TradingJournalRepository>(repository).completePartiallyAndDeferHistory(
            org.mockito.kotlin.eq(jobId),
            org.mockito.kotlin.eq(9L), org.mockito.kotlin.eq(recentFrom),
            org.mockito.kotlin.eq(now), retryAt.capture()
        )
        Assertions.assertThat(retryAt.lastValue.atZone(ZoneOffset.UTC).getDayOfMonth()).isEqualTo(1)
        Assertions.assertThat(retryAt.lastValue.atZone(ZoneOffset.UTC).toLocalTime()).isEqualTo(LocalTime.MIDNIGHT)
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).failJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>()
        )
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).createQueuedJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )

        org.mockito.kotlin.whenever(
            repository.reserveArchiveRequest(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(true)
        org.mockito.kotlin.whenever(
            client.requestArchive(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn("download")
        org.mockito.kotlin.whenever(
            client.archiveStatus(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(
            ArchiveStatus("COMPLETED", "https://download.binance.com/archive.csv")
        )
        org.mockito.kotlin.whenever(client.downloadArchive(ArgumentMatchers.anyString())).thenReturn(ByteArray(0))

        val historyId = UUID.randomUUID()
        org.mockito.kotlin.whenever(repository.isHistoryBackfill(historyId)).thenReturn(true)
        org.mockito.kotlin.whenever(repository.findDownloadWindows(historyId))
            .thenReturn(windows.subList(10, 12))
        service.run(claim(historyId, "BACKFILL", now))

        Mockito.verify<BinanceUsdmUserDataClient>(client).requestArchive(
            org.mockito.kotlin.eq("INCOME"),
            org.mockito.kotlin.eq(oldest.toEpochMilli()),
            org.mockito.kotlin.eq(olderTo.toEpochMilli()), org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(client).requestArchive(
            org.mockito.kotlin.eq("TRADE"),
            org.mockito.kotlin.eq(oldest.toEpochMilli()),
            org.mockito.kotlin.eq(olderTo.toEpochMilli()), org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(client, Mockito.never()).income(
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<TradingJournalRepository>(repository).completeJob(historyId, 9L, "PAID", 6, oldest, olderTo)
    }

    @Test
    fun pendingHistoryDoesNotHijackLatestSyncEvenBeforeTheMonthlyReset() {
        val fixture = rateLimitFixture()
        val lastSync = fixture.now!!.minusSeconds(3600)
        val connected = connection(fixture.repository!!, lastSync)
        org.mockito.kotlin.whenever(fixture.repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        val historyId = UUID.randomUUID()
        org.mockito.kotlin.whenever(fixture.repository.findHistoryBackfill(9L)).thenReturn(
            Optional.of<HistoryBackfillRecord>(
                HistoryBackfillRecord(
                    historyId, "WAITING_QUOTA", 10,
                    Instant.parse("2026-10-01T00:00:00Z")
                )
            )
        )

        val recentId = fixture.service!!.start(7L, fixture.now)
        fixture.submitted!!.get()!!.run()

        Assertions.assertThat<UUID?>(recentId).isNotEqualTo(historyId)
        Mockito.verify<TradingJournalRepository>(fixture.repository).createQueuedJob(
            org.mockito.kotlin.eq(recentId),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("INCREMENTAL"),
            org.mockito.kotlin.eq(lastSync.minusSeconds(300)),
            org.mockito.kotlin.eq(fixture.now),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).resumeJob(historyId, fixture.now)
        Mockito.verify<BinanceUsdmUserDataClient>(fixture.client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(fixture.client).income(
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository).completeJob(
            org.mockito.kotlin.eq(recentId),
            org.mockito.kotlin.eq(9L),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyInt(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.eq(fixture.now)
        )
    }

    @Test
    fun monthlyHistoryRetryUsesTheQuotaAttemptMonthAtUtcBoundaries() {
        Assertions.assertThat(TradingJournalSyncService.nextArchiveMonth(Instant.parse("2026-09-30T23:59:59.999Z")))
            .isEqualTo(Instant.parse("2026-10-01T00:00:00Z"))
        Assertions.assertThat(TradingJournalSyncService.nextArchiveMonth(Instant.parse("2026-12-31T23:59:59.999Z")))
            .isEqualTo(Instant.parse("2027-01-01T00:00:00Z"))
    }

    @Test
    fun pendingHistoryWithNoImportedCoverageStillAllowsRecentRestSync() {
        val fixture = rateLimitFixture()
        org.mockito.kotlin.whenever(fixture.repository!!.findHistoryBackfill(9L)).thenReturn(
            Optional.of<HistoryBackfillRecord>(
                HistoryBackfillRecord(
                    UUID.randomUUID(), "WAITING_QUOTA", 62,
                    fixture.now!!.plusSeconds(3600)
                )
            )
        )

        val recentId = fixture.service!!.start(7L, fixture.now)
        fixture.submitted!!.get()!!.run()

        Mockito.verify<TradingJournalRepository>(fixture.repository).createQueuedJob(
            org.mockito.kotlin.eq(recentId),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("INCREMENTAL"),
            org.mockito.kotlin.eq(
                fixture.now.minus(
                    Duration.ofDays(89)
                )
            ),
            org.mockito.kotlin.eq(fixture.now),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(fixture.client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(fixture.client).income(
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository).completeJob(
            org.mockito.kotlin.eq(recentId),
            org.mockito.kotlin.eq(9L),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyInt(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.eq(fixture.now)
        )
    }

    @Test
    fun manualHistoryResumeBeforeNextMonthReportsRetryAtWithoutSendingRequests() {
        val fixture = rateLimitFixture()
        val retryAt = fixture.now!!.plus(Duration.ofDays(10))
        org.mockito.kotlin.whenever(fixture.repository!!.findHistoryBackfill(9L)).thenReturn(
            Optional.of<HistoryBackfillRecord>(
                HistoryBackfillRecord(UUID.randomUUID(), "WAITING_QUOTA", 10, retryAt)
            )
        )

        Assertions.assertThatThrownBy(ThrowingCallable { fixture.service!!.retryHistory(7L, fixture.now) })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_HISTORY_NOT_DUE")
                    Assertions.assertThat<String?, Any?>(exception.details)
                        .containsEntry("retryAt", retryAt.toString())
                })
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).claimHistoryJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            ArgumentMatchers.anyBoolean()
        )
        Mockito.verify<BinanceUsdmUserDataClient>(fixture.client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
    }

    @Test
    fun paidToFreeDowngradeUsesSharedCutoffAndRetentionDuringTheNextSync() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val walletClient: BinanceWalletUserDataClient =
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val retentionService: TradingJournalRetentionService? =
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository, cipher, client, walletClient, policyService, retentionService, submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val cutoff = Instant.parse("2023-09-21T00:00:00Z")
        val connection = connection(repository, now.minus(Duration.ofHours(1)))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L)).thenReturn(
            ConnectionCoverageRecord(
                "PAID", Instant.parse("2023-09-21T00:00:00Z"), now.minusSeconds(60)
            )
        )
        val free = JournalPolicy(JournalTier.FREE, 3, 50000, 100000)
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(free)
        org.mockito.kotlin.whenever(policyService.cutoff(free, now)).thenReturn(cutoff)
        org.mockito.kotlin.whenever(repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connection))
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key", "secret")
        org.mockito.kotlin.whenever(
            client.requestArchive(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn("download")
        org.mockito.kotlin.whenever(
            client.archiveStatus(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(
            ArchiveStatus(
                "COMPLETED", "https://download.binance.com/archive.csv"
            )
        )
        org.mockito.kotlin.whenever(client.downloadArchive(ArgumentMatchers.anyString())).thenReturn(ByteArray(0))
        org.mockito.kotlin.whenever(client.parseTradeArchive(org.mockito.kotlin.anyOrNull<ByteArray>()))
            .thenReturn(mutableListOf<ImportedFill>())
        org.mockito.kotlin.whenever(client.parseIncomeArchive(org.mockito.kotlin.anyOrNull<ByteArray>()))
            .thenReturn(mutableListOf<ImportedLedgerEvent>())
        org.mockito.kotlin.whenever(
            client.income(
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(mutableListOf<ImportedLedgerEvent>())
        org.mockito.kotlin.whenever(
            client.tradedSymbols(
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(mutableSetOf<String>("ARBUSDT"))
        org.mockito.kotlin.whenever(
            client.trades(
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(
            java.util.List.of<ImportedFill>(
                ImportedFill(
                    42, 99, "ARBUSDT", "BUY", "SHORT", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                    BigDecimal.ZERO, "USDT", BigDecimal.ZERO, now.minus(Duration.ofHours(8)).toEpochMilli(), false
                )
            )
        )
        org.mockito.kotlin.whenever(
            repository.saveFills(
                org.mockito.kotlin.eq(9L),
                org.mockito.kotlin.anyOrNull<MutableList<ImportedFill>>()
            )
        ).thenReturn(1)
        org.mockito.kotlin.whenever(repository.findTradedSymbols(9L)).thenReturn(mutableListOf<String>())
        org.mockito.kotlin.whenever(
            walletClient.deposits(
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(mutableListOf<ImportedWalletTransaction>())
        org.mockito.kotlin.whenever(
            walletClient.withdrawals(
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(mutableListOf<ImportedWalletTransaction>())

        service.start(7L, now)
        submitted.get()!!.run()

        Mockito.verify<TradingJournalRepository>(repository).createQueuedJob(
            org.mockito.kotlin.any<UUID>(),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("INCREMENTAL"),
            org.mockito.kotlin.eq(connection.lastSyncedAt!!.minusSeconds(300)),
            org.mockito.kotlin.eq(now),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        Mockito.verify<TradingJournalRetentionService>(retentionService).applyAndRebuild(9L, free, now)
        Mockito.verify<BinanceUsdmUserDataClient>(client).trades(
            org.mockito.kotlin.eq("ARBUSDT"),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.InstantRange>(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        val range =
            org.mockito.kotlin.argumentCaptor<BinanceUsdmUserDataClient.InstantRange>()
        Mockito.verify<BinanceUsdmUserDataClient>(client)
            .tradedSymbols(range.capture(), org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>())
        Assertions.assertThat(range.lastValue.from).isBefore(now.minus(Duration.ofHours(8)))
        Mockito.verify<TradingJournalRepository>(repository).addImportedCounts(
            org.mockito.kotlin.any<UUID>(), org.mockito.kotlin.eq(1),
            org.mockito.kotlin.eq(0), org.mockito.kotlin.eq(0),
            org.mockito.kotlin.eq(0)
        )
        Mockito.verify<BinanceUsdmUserDataClient>(client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
        )
        Mockito.verify<TradingJournalRepository>(repository).completeJob(
            org.mockito.kotlin.any<UUID>(), org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("FREE"), org.mockito.kotlin.eq(3),
            org.mockito.kotlin.eq(connection.lastSyncedAt.minusSeconds(300)),
            org.mockito.kotlin.eq(now)
        )
    }

    @Test
    fun paidInitialSyncDoesNotResumeAOneYearFailedInitialJob() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val service = service(
            repository,
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java),
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java),
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policyService,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            submitted
        )
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val paidCutoff = Instant.parse("2023-09-21T00:00:00Z")
        connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L))
            .thenReturn(ConnectionCoverageRecord(null, null, null))
        org.mockito.kotlin.whenever(policyService.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.PAID, 3, 50000, 100000))
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(paidCutoff)
        val failed = UUID.randomUUID()
        org.mockito.kotlin.whenever(repository.findLatestFailedFullJobId(9L, "INITIAL"))
            .thenReturn(Optional.of<UUID>(failed))
        org.mockito.kotlin.whenever(repository.findDownloadWindows(failed)).thenReturn(
            java.util.List.of<DownloadWindowRecord>(
                DownloadWindowRecord(
                    "TRADE", Instant.parse("2025-09-21T00:00:00Z"), now, null, "REQUESTED", 0, null
                )
            )
        )

        val result = service.start(7L, now)

        Assertions.assertThat<UUID?>(result).isNotEqualTo(failed)
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).resumeJob(failed, now)
        Mockito.verify<TradingJournalRepository>(repository).createQueuedJob(
            org.mockito.kotlin.eq(result),
            org.mockito.kotlin.eq(9L),
            org.mockito.kotlin.eq("INITIAL"),
            org.mockito.kotlin.eq(paidCutoff),
            org.mockito.kotlin.eq(now),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
    }

    private fun service(
        repository: TradingJournalRepository,
        cipher: TradingCredentialCipher?,
        client: BinanceUsdmUserDataClient,
        walletClient: BinanceWalletUserDataClient?,
        policyService: TradingJournalPolicyService?,
        retentionService: TradingJournalRetentionService?,
        submitted: AtomicReference<Runnable?>
    ): TradingJournalSyncService {
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            invocation.getArgument<Runnable?>(4, Runnable::class.java).run()
            client.requestArchive(
                invocation.getArgument<String?>(0), invocation.getArgument<Long?>(1),
                invocation.getArgument<Long?>(2), invocation.getArgument<BinanceUsdmUserDataClient.Credentials?>(3)
            )
        }).`when`<BinanceUsdmUserDataClient?>(client).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>(),
            org.mockito.kotlin.any<Runnable>()
        )
        val service = TradingJournalSyncService(
            repository, cipher!!, client, walletClient!!, policyService!!, retentionService!!,
            execution(), 1, Duration.ZERO, checkpoints()!!
        )
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            val id = invocation.getArgument<UUID?>(0)
            val type = invocation.getArgument<String?>(2)
            val asOf = invocation.getArgument<Instant?>(5)
            val windows = invocation.getArgument<MutableList<DownloadWindow>?>(6)
            org.mockito.kotlin.whenever(repository.findDownloadWindows(id)).thenReturn(
                windows.stream().map<DownloadWindowRecord> { w: DownloadWindow ->
                    DownloadWindowRecord(
                        w.kind,
                        w.from,
                        w.to,
                        null,
                        "REQUESTED",
                        0,
                        null
                    )
                }.toList()
            )
            submitted.set(Runnable { service.run(claim(id, type, asOf)) })
            null
        }).`when`<TradingJournalRepository?>(repository).createQueuedJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
        return service
    }

    @Test
    fun admissionWaitKeepsJobActiveWithoutMonthlyUsageOrUncertainArchive() {
        val fixture = rateLimitFixture()
        val retryAt = fixture.now!!.plusSeconds(60)
        Mockito.doThrow(BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", retryAt))
            .`when`<BinanceUsdmUserDataClient?>(fixture.client).requestArchive(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>(),
                org.mockito.kotlin.any<Runnable>()
            )
        val jobId = fixture.service!!.start(7L, fixture.now)
        fixture.submitted!!.get()!!.run()
        Mockito.verify<TradingJournalRepository>(fixture.repository)
            .waitForRateLimit(jobId, "BINANCE_RATE_LIMIT_WAIT", retryAt, fixture.now)
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).reserveArchiveRequest(
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).failJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).updateDownload(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.eq("REQUEST_UNCERTAIN")
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["TRADE", "INCOME"])
    fun invalidArchivesCannotMarkTheWindowImportedOrCompleteTheSync(kind: String?) {
        val fixture = rateLimitFixture()
        val from = fixture.now!!.minus(Duration.ofDays(365))
        val jobId = UUID.randomUUID()
        org.mockito.kotlin.whenever(fixture.repository!!.findLatestFailedFullJobId(9L, "INITIAL")).thenReturn(
            Optional.of<UUID>(jobId)
        )
        org.mockito.kotlin.whenever(fixture.repository.resumeJob(jobId, fixture.now)).thenReturn(true)
        org.mockito.kotlin.whenever(fixture.repository.findDownloadWindows(jobId)).thenReturn(
            java.util.List.of<DownloadWindowRecord>(
                DownloadWindowRecord(kind, from, fixture.now, "download", "POLLING", 1, null)
            )
        )
        org.mockito.kotlin.whenever(
            fixture.client!!.archiveStatus(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        ).thenReturn(
            ArchiveStatus("completed", "https://download.binance.com/archive.csv")
        )
        org.mockito.kotlin.whenever(fixture.client.downloadArchive(ArgumentMatchers.anyString()))
            .thenReturn(ByteArray(0))
        if ("TRADE" == kind) {
            org.mockito.kotlin.whenever(fixture.client.parseTradeArchive(org.mockito.kotlin.anyOrNull<ByteArray>()))
                .thenThrow(
                    BinanceJournalClientException("BINANCE_ARCHIVE_INVALID")
                )
        } else {
            org.mockito.kotlin.whenever(fixture.client.parseIncomeArchive(org.mockito.kotlin.anyOrNull<ByteArray>()))
                .thenThrow(
                    BinanceJournalClientException("BINANCE_ARCHIVE_INVALID")
                )
        }

        Assertions.assertThat<UUID?>(fixture.service!!.start(7L, fixture.now)).isEqualTo(jobId)
        fixture.service.run(claim(jobId, "INITIAL", fixture.now))

        Mockito.verify<TradingJournalRepository>(fixture.repository)
            .failJob(jobId, "BINANCE_ARCHIVE_INVALID", mutableListOf<String>())
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never())
            .updateDownload(jobId, kind, from, "download", "IMPORTED")
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never())
            .saveFills(ArgumentMatchers.anyLong(), org.mockito.kotlin.anyOrNull<MutableList<ImportedFill>>())
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never())
            .saveLedgerEvents(ArgumentMatchers.anyLong(), org.mockito.kotlin.anyOrNull<MutableList<ImportedLedgerEvent>>())
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).completeJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyInt(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
    }

    @Test
    fun explicitThrottleReleasesOnlyTheRejectedMonthlyReservation() {
        val fixture = rateLimitFixture()
        val retryAt = fixture.now!!.plusSeconds(60)
        org.mockito.kotlin.whenever(
            fixture.repository!!.reserveArchiveRequest(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(true)
        org.mockito.kotlin.whenever(
            fixture.client!!.requestArchive(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        )
            .thenThrow(BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", retryAt))
        val jobId = fixture.service!!.start(7L, fixture.now)
        fixture.submitted!!.get()!!.run()
        Mockito.verify<TradingJournalRepository>(fixture.repository).releaseRejectedArchiveRequest(
            org.mockito.kotlin.eq(9L),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository)
            .waitForRateLimit(jobId, "BINANCE_RATE_LIMIT_WAIT", retryAt, fixture.now)
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).failJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>()
        )
    }

    @Test
    fun lostCoordinationAfterArchiveSendIsNotAutomaticallyResubmitted() {
        val fixture = rateLimitFixture()
        org.mockito.kotlin.whenever(
            fixture.repository!!.reserveArchiveRequest(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(true)
        org.mockito.kotlin.whenever(
            fixture.client!!.requestArchive(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        )
            .thenThrow(
                BinanceRateLimitException(
                    "BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE",
                    fixture.now!!.plusSeconds(10), false
                )
            )
        val jobId = fixture.service!!.start(7L, fixture.now)
        fixture.submitted!!.get()!!.run()
        Mockito.verify<TradingJournalRepository>(fixture.repository)
            .failJob(jobId, "BINANCE_ARCHIVE_REQUEST_UNCERTAIN", mutableListOf<String>())
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).releaseRejectedArchiveRequest(
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).waitForRateLimit(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
    }

    @Test
    fun dueJobIsClaimedAtExecutionAndContinuesTheSameSyncAndTimeRange() {
        val fixture = rateLimitFixture()
        val jobId = UUID.randomUUID()
        org.mockito.kotlin.whenever(fixture.repository!!.findDownloadWindows(jobId)).thenReturn(
            java.util.List.of<DownloadWindowRecord>(
                DownloadWindowRecord(
                    "TRADE", fixture.now!!.minus(Duration.ofDays(365)), fixture.now,
                    "download", "IMPORTED", 1, null
                )
            )
        )
        fixture.service!!.run(claim(jobId, "INITIAL", fixture.now))
        Mockito.verify<TradingJournalRepository>(fixture.repository).completeJob(
            jobId, 9L, "FREE", 3,
            fixture.now.minus(Duration.ofDays(365)), fixture.now
        )
        Mockito.verify<TradingJournalRepository>(fixture.repository, Mockito.never()).createQueuedJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<MutableList<DownloadWindow>>()
        )
    }

    @Test
    fun archivePreparationReturnsTheWorkerAndReusesTheSameDownloadOnResume() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val policies: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val execution = execution()
        val now = Instant.parse("2026-09-30T00:00:00Z")
        val id = UUID.randomUUID()
        val connected = connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        org.mockito.kotlin.whenever(repository.findDownloadWindows(id)).thenReturn(
            java.util.List.of<DownloadWindowRecord>(
                DownloadWindowRecord(
                    "TRADE", now.minus(Duration.ofDays(365)), now, "existing-download", "POLLING", 1, null
                )
            )
        )
        org.mockito.kotlin.whenever(policies.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.FREE, 3, 50000, 100000))
        org.mockito.kotlin.whenever(
            policies.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(
            now.minus(
                Duration.ofDays(365)
            )
        )
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key")
        org.mockito.kotlin.whenever(repository.recordArchivePoll(id, "TRADE", "existing-download")).thenReturn(1, 2)
        org.mockito.kotlin.whenever(
            client.archiveStatus(
                "TRADE",
                "existing-download",
                BinanceUsdmUserDataClient.Credentials("key", "key")
            )
        )
            .thenReturn(
                ArchiveStatus("processing", null),
                ArchiveStatus("COMPLETED", "https://download.binance.com/archive.csv")
            )
        org.mockito.kotlin.whenever(client.downloadArchive(ArgumentMatchers.anyString())).thenReturn(ByteArray(0))
        val service = TradingJournalSyncService(
            repository,
            cipher,
            client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policies,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            execution,
            60,
            Duration.ofSeconds(10),
            checkpoints()!!
        )
        service.run(claim(id, "INITIAL", now))
        Mockito.verify<TradingJournalExecution>(execution).defer(org.mockito.kotlin.anyOrNull<Instant>())
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).failJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>()
        )
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).completeJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyInt(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        service.run(claim(id, "INITIAL", now))
        Mockito.verify<BinanceUsdmUserDataClient>(client, Mockito.never()).requestArchive(
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>(),
            org.mockito.kotlin.any<Runnable>()
        )
        Mockito.verify<TradingJournalRepository>(repository)
            .completeJob(id, 9L, "FREE", 3, now.minus(Duration.ofDays(365)), now)
    }

    @Test
    fun legacyJobWithoutWindowsRestoresThemFromItsPersistedRange() {
        val fixture = rateLimitFixture()
        val id = UUID.randomUUID()
        val from = fixture.now!!.minus(Duration.ofDays(365))
        org.mockito.kotlin.whenever(fixture.repository!!.findDownloadWindows(id)).thenReturn(
            mutableListOf<DownloadWindowRecord>(), java.util.List.of<DownloadWindowRecord>(
                DownloadWindowRecord("TRADE", from, fixture.now, "old-download", "IMPORTED", 1, null)
            )
        )
        org.mockito.kotlin.whenever(fixture.repository.findJob(9L, id)).thenReturn(
            Optional.of<SyncJobRecord>(
                SyncJobRecord(
                    id, "INITIAL", "RUNNING", from, fixture.now, 0, 0, 0, 0, null, mutableListOf<String>(),
                    fixture.now, fixture.now, null
                )
            )
        )
        fixture.service!!.run(claim(id, "INITIAL", fixture.now))
        Mockito.verify<TradingJournalRepository>(fixture.repository)
            .createDownloadWindows(id, fixture.service.windows(from, fixture.now, true))
        Mockito.verify<TradingJournalRepository>(fixture.repository).completeJob(id, 9L, "FREE", 3, from, fixture.now)
    }

    @Test
    fun requestFailureDuringDrainReturnsWorkInsteadOfMakingItTerminal() {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val policies: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val execution = execution()
        val now = Instant.parse("2026-09-30T00:00:00Z")
        val id = UUID.randomUUID()
        val connected = connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        org.mockito.kotlin.whenever(repository.findDownloadWindows(id)).thenReturn(
            java.util.List.of<DownloadWindowRecord>(
                DownloadWindowRecord(
                    "TRADE", now.minus(Duration.ofDays(365)), now, "existing-download", "POLLING", 1, null
                )
            )
        )
        org.mockito.kotlin.whenever(policies.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.FREE, 3, 50000, 100000))
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key")
        org.mockito.kotlin.whenever(execution.isDraining).thenReturn(true)
        org.mockito.kotlin.whenever(
            client.archiveStatus(
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<BinanceUsdmUserDataClient.Credentials>()
            )
        )
            .thenThrow(ResourceAccessException("In-flight request interrupted"))
        val service = TradingJournalSyncService(
            repository,
            cipher,
            client,
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java),
            policies,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java),
            execution,
            60,
            Duration.ofSeconds(10),
            checkpoints()!!
        )
        Assertions.assertThatThrownBy(ThrowingCallable { service.run(claim(id, "INITIAL", now)) })
            .isInstanceOf(ExecutionStoppedException::class.java)
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).failJob(
            org.mockito.kotlin.anyOrNull<UUID>(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>()
        )
    }

    private fun rateLimitFixture(): RateLimitFixture {
        val repository: TradingJournalRepository =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val cipher: TradingCredentialCipher =
            Mockito.mock<TradingCredentialCipher>(TradingCredentialCipher::class.java)
        val client: BinanceUsdmUserDataClient =
            Mockito.mock<BinanceUsdmUserDataClient>(BinanceUsdmUserDataClient::class.java)
        val wallet: BinanceWalletUserDataClient? =
            Mockito.mock<BinanceWalletUserDataClient>(BinanceWalletUserDataClient::class.java)
        val policies: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val submitted = AtomicReference<Runnable?>()
        val now = Instant.parse("2026-09-21T00:00:00Z")
        val connected = connection(repository, null)
        org.mockito.kotlin.whenever(repository.findConnectionById(9L))
            .thenReturn(Optional.of<ConnectionRecord>(connected))
        org.mockito.kotlin.whenever(repository.findConnectionCoverage(9L))
            .thenReturn(ConnectionCoverageRecord(null, null, null))
        org.mockito.kotlin.whenever(policies.resolve(7L))
            .thenReturn(JournalPolicy(JournalTier.FREE, 3, 50000, 100000))
        org.mockito.kotlin.whenever(
            policies.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(
            now.minus(
                Duration.ofDays(365)
            )
        )
        org.mockito.kotlin.whenever(
            cipher.decrypt(
                org.mockito.kotlin.any<ByteArray>(),
                org.mockito.kotlin.any<ByteArray>()
            )
        ).thenReturn("key")
        val service = service(
            repository, cipher, client, wallet, policies,
            Mockito.mock<TradingJournalRetentionService>(TradingJournalRetentionService::class.java), submitted
        )
        return RateLimitFixture(repository, client, service, submitted, now)
    }

    @kotlin.jvm.JvmRecord
    private data class RateLimitFixture(
        val repository: TradingJournalRepository?, val client: BinanceUsdmUserDataClient?,
        val service: TradingJournalSyncService?, val submitted: AtomicReference<Runnable?>?, val now: Instant?
    )

    private fun claim(id: UUID?, type: String?, asOf: Instant?): Claim {
        return Claim(id, 9L, 7L, type, asOf, "worker", UUID.randomUUID())
    }

    private fun execution(): TradingJournalExecution {
        val execution: TradingJournalExecution =
            Mockito.mock<TradingJournalExecution>(TradingJournalExecution::class.java)
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            invocation.getArgument<Supplier<*>?>(
                0,
                Supplier::class.java
            ).get()
        })
            .`when`<TradingJournalExecution?>(execution)
            .write<Any?>(org.mockito.kotlin.any<Supplier<Any?>>())
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            invocation.getArgument<Runnable?>(0, Runnable::class.java).run()
            null
        }).`when`<TradingJournalExecution?>(execution).write(org.mockito.kotlin.any<Runnable>())
        return execution
    }

    private fun checkpoints(): BinanceSyncRequestCheckpoint? {
        val checkpoints: BinanceSyncRequestCheckpoint? =
            Mockito.mock<BinanceSyncRequestCheckpoint>(BinanceSyncRequestCheckpoint::class.java)
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            invocation.getArgument<Runnable?>(1, Runnable::class.java).run()
            null
        }).`when`<BinanceSyncRequestCheckpoint?>(checkpoints)
            .inJob(org.mockito.kotlin.anyOrNull<UUID>(), org.mockito.kotlin.anyOrNull<Runnable>())
        return checkpoints
    }

    private fun testCipher(): TradingCredentialCipher {
        return TradingCredentialCipher(Base64.getEncoder().encodeToString(ByteArray(32)))
    }

    private fun connection(repository: TradingJournalRepository, lastSyncedAt: Instant?): ConnectionRecord {
        val connection = ConnectionRecord(
            9L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
            "fingerprint", "ACTIVE", lastSyncedAt, Instant.parse("2023-01-01T00:00:00Z")
        )
        org.mockito.kotlin.whenever(repository.findConnection(7L))
            .thenReturn(Optional.of<ConnectionRecord>(connection))
        org.mockito.kotlin.whenever(repository.findActiveJobId(9L)).thenReturn(Optional.empty<UUID>())
        return connection
    }
}
