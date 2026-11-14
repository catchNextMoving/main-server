package wcwdfu.weasel.batch.binance.infra.download

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

@Component
class BinanceDownloadedFileCleanupService(
    private val downloader: BinanceZipDownloader
) {

    fun deleteAfterCommit(downloadedFile: DownloadedBinanceFile) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            downloader.delete(downloadedFile)
            return
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            log.warn(
                "Skipped Binance ZIP deletion because transaction synchronization is unavailable. path={}",
                downloadedFile.path
            )
            return
        }

        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { downloader.delete(downloadedFile) }
        })
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(BinanceDownloadedFileCleanupService::class.java)
    }
}
