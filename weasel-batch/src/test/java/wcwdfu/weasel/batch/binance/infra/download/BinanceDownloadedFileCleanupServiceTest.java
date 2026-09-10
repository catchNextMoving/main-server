package wcwdfu.weasel.batch.binance.infra.download;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class BinanceDownloadedFileCleanupServiceTest {

    private final BinanceZipDownloader downloader = mock(BinanceZipDownloader.class);
    private final BinanceDownloadedFileCleanupService service = new BinanceDownloadedFileCleanupService(downloader);
    private final DownloadedBinanceFile downloadedFile = new DownloadedBinanceFile(
        Path.of("build/binance-data/spot/daily/BTCUSDT/5m/2026-08-18.zip"),
        123L,
        "abc123",
        "SHA-256"
    );

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void shouldDeleteImmediatelyWithoutAnActiveTransaction() {
        service.deleteAfterCommit(downloadedFile);

        verify(downloader).delete(downloadedFile);
    }

    @Test
    void shouldDeleteOnlyAfterTheActiveTransactionCommits() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();

        service.deleteAfterCommit(downloadedFile);

        verifyNoInteractions(downloader);
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit();
        }
        verify(downloader).delete(downloadedFile);
    }

    @Test
    void shouldKeepTheZipWhenAnActiveTransactionCannotRegisterAfterCommitCleanup() {
        TransactionSynchronizationManager.setActualTransactionActive(true);

        service.deleteAfterCommit(downloadedFile);

        verifyNoInteractions(downloader);
    }
}
