package wcwdfu.weasel.batch.binance.infra.download;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
public class BinanceDownloadedFileCleanupService {

    private static final Logger log = LoggerFactory.getLogger(BinanceDownloadedFileCleanupService.class);

    private final BinanceZipDownloader downloader;

    public void deleteAfterCommit(DownloadedBinanceFile downloadedFile) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            downloader.delete(downloadedFile);
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            log.warn(
                "Skipped Binance ZIP deletion because transaction synchronization is unavailable. path={}",
                downloadedFile.path()
            );
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                downloader.delete(downloadedFile);
            }
        });
    }
}
