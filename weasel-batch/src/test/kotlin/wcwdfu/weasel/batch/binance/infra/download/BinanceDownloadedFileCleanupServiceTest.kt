package wcwdfu.weasel.batch.binance.infra.download

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.nio.file.Path

class BinanceDownloadedFileCleanupServiceTest {
    private val downloader: BinanceZipDownloader? =
        Mockito.mock<BinanceZipDownloader>(BinanceZipDownloader::class.java)
    private val service = BinanceDownloadedFileCleanupService(downloader!!)
    private val downloadedFile = DownloadedBinanceFile(
        Path.of("build/binance-data/spot/daily/BTCUSDT/5m/2026-08-18.zip"),
        123L,
        "abc123",
        "SHA-256"
    )

    @AfterEach
    fun clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization()
        }
        TransactionSynchronizationManager.setActualTransactionActive(false)
    }

    @Test
    fun shouldDeleteImmediatelyWithoutAnActiveTransaction() {
        service.deleteAfterCommit(downloadedFile)

        Mockito.verify<BinanceZipDownloader>(downloader).delete(downloadedFile)
    }

    @Test
    fun shouldDeleteOnlyAfterTheActiveTransactionCommits() {
        TransactionSynchronizationManager.setActualTransactionActive(true)
        TransactionSynchronizationManager.initSynchronization()

        service.deleteAfterCommit(downloadedFile)

        Mockito.verifyNoInteractions(downloader)
        for (synchronization in TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit()
        }
        Mockito.verify<BinanceZipDownloader>(downloader).delete(downloadedFile)
    }

    @Test
    fun shouldKeepTheZipWhenAnActiveTransactionCannotRegisterAfterCommitCleanup() {
        TransactionSynchronizationManager.setActualTransactionActive(true)

        service.deleteAfterCommit(downloadedFile)

        Mockito.verifyNoInteractions(downloader)
    }
}
