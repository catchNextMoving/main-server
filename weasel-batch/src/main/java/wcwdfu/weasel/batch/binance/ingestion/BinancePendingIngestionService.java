package wcwdfu.weasel.batch.binance.ingestion;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionResult;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;

@Service
public class BinancePendingIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BinancePendingIngestionService.class);

    private final MarketDataFileRepository dataFileRepository;
    private final BinanceKlineIngestionService ingestionService;

    public BinancePendingIngestionService(
        MarketDataFileRepository dataFileRepository,
        BinanceKlineIngestionService ingestionService
    ) {
        this.dataFileRepository = dataFileRepository;
        this.ingestionService = ingestionService;
    }

    public BinancePendingIngestionResult ingest(BinancePendingIngestionRequest request) {
        if (request.limit() < 1) {
            throw new IllegalArgumentException("limit must be greater than zero.");
        }

        List<MarketDataFile> pendingFiles = dataFileRepository.findQueueByStatus(
            MarketDataFileStatus.DISCOVERED,
            PageRequest.of(0, request.limit())
        );

        int importedFileCount = 0;
        int failedFileCount = 0;
        int parsedRowCount = 0;
        int affectedRowCount = 0;

        for (MarketDataFile dataFile : pendingFiles) {
            try {
                BinanceKlineIngestionResult result = ingestionService.ingest(dataFile);
                importedFileCount++;
                parsedRowCount += result.parsedRowCount();
                affectedRowCount += result.affectedRowCount();
            } catch (RuntimeException e) {
                failedFileCount++;
                log.warn(
                    "Failed pending Binance kline file ingestion. marketDataFileId={}, error={}",
                    dataFile.getId(),
                    e.getMessage()
                );
            }
        }

        log.info(
            "Completed Binance pending ingestion. selectedFileCount={}, importedFileCount={}, failedFileCount={}",
            pendingFiles.size(),
            importedFileCount,
            failedFileCount
        );
        return new BinancePendingIngestionResult(
            pendingFiles.size(),
            importedFileCount,
            failedFileCount,
            parsedRowCount,
            affectedRowCount
        );
    }
}
