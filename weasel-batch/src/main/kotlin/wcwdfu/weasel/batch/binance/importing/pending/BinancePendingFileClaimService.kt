package wcwdfu.weasel.batch.binance.importing.pending

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Instant

@Service
class BinancePendingFileClaimService(
    private val dataFileRepository: MarketDataFileRepository,
    private val clock: Clock
) {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(
        request: BinancePendingIngestionRequest,
        intervals: MutableList<String>,
        claimLimit: Int
    ): MutableList<MarketDataFile> {
        val claimTime = Instant.now(clock)
        val periodRangeEmpty = !request.periodFilter!!.hasRange()
        while (true) {
            val claimedIds = claimQueueIds(request, intervals, claimLimit, periodRangeEmpty, claimTime)
            if (claimedIds.isEmpty()) return mutableListOf<MarketDataFile>()

            val selectedFiles = dataFileRepository.findClaimedQueueByIdIn(claimedIds)
            val claimedFiles = selectedFiles.stream()
                .filter { file: MarketDataFile -> recoverOrClaim(file, request, claimTime) }
                .toList()
            dataFileRepository.saveAllAndFlush<MarketDataFile>(selectedFiles)
            if (!claimedFiles.isEmpty()) return claimedFiles
        }
    }

    private fun claimQueueIds(
        request: BinancePendingIngestionRequest,
        intervals: MutableList<String>,
        claimLimit: Int,
        periodRangeEmpty: Boolean,
        claimTime: Instant?
    ): MutableList<Long> {
        return dataFileRepository.claimQueueIds(
            request.statuses!!.stream().map<String> { obj: MarketDataFileStatus -> obj.name }.toList(),
            collectionOrAllMarketTypeNames(request.marketTypes!!),
            request.marketTypes.isEmpty(),
            collectionOrSentinel(request.symbols!!),
            request.symbols.isEmpty(),
            collectionOrSentinel(request.quoteAssets!!),
            request.quoteAssets.isEmpty(),
            collectionOrSentinel(intervals),
            intervals.isEmpty(),
            periodTypeOrSentinel(request),
            request.periodType() == null,
            request.periodFilter!!.periodStartInclusive(),
            request.periodFilter.periodEndExclusive(),
            periodRangeEmpty,
            claimTime,
            request.maxAttempts,
            claimLimit
        )
    }

    fun recoverOrClaim(
        dataFile: MarketDataFile,
        request: BinancePendingIngestionRequest,
        claimTime: Instant
    ): Boolean {
        if (dataFile.status == MarketDataFileStatus.IMPORTING
            && dataFile.attemptCount >= request.maxAttempts
        ) {
            dataFile.markFailed("Ingestion lease expired after maximum attempts.")
            return false
        }
        dataFile.markClaimed(claimTime, claimTime.plus(request.leaseDuration))
        return true
    }

    private fun collectionOrAllMarketTypeNames(marketTypes: MutableList<MarketType>): MutableList<String> {
        if (marketTypes.isEmpty()) {
            return java.util.List.of<MarketType>(*MarketType.entries.toTypedArray()).stream()
                .map<String> { obj: MarketType -> obj.name }
                .toList()
        }
        return marketTypes.stream()
            .map<String> { obj: MarketType -> obj.name }
            .toList()
    }

    private fun collectionOrSentinel(values: MutableList<String>): MutableList<String> {
        if (values.isEmpty()) return mutableListOf<String>("__NO_FILTER__")
        return values
    }

    private fun periodTypeOrSentinel(request: BinancePendingIngestionRequest): String? {
        if (request.periodType() == null) return "__NO_FILTER__"
        return request.periodType()!!.name
    }
}
