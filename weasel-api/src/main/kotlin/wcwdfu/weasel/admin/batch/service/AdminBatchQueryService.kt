package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunDetail
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ExpectedFile

import org.springframework.data.domain.Page
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import java.time.LocalDate
import java.util.function.Supplier

@Service
class AdminBatchQueryService(
    private val runRepository: DailyMarketDataRunRepository,
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository,
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository,
    private val executionTargetRepository: DailyMarketDataBatchExecutionTargetRepository,
    private val responseAssembler: AdminDailyRunResponseAssembler
) {
    @Transactional(readOnly = true)
    fun runs(
        targetDay: LocalDate?,
        status: DailyMarketDataRunStatus?,
        page: Int,
        size: Int
    ): DailyRunPage {
        val pageable = AdminBatchQuerySupport.pageRequest(page, size)
        val result: Page<DailyMarketDataRun>
        if (targetDay != null && status != null) {
            result = runRepository.findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
                targetDay, status, pageable
            )
        } else if (targetDay != null) {
            result = runRepository.findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, pageable)
        } else if (status != null) {
            result = runRepository.findAllByStatusOrderByTargetDayDescIdDesc(status, pageable)
        } else {
            result = runRepository.findAllByOrderByTargetDayDescIdDesc(pageable)
        }
        val targetDurations = latestTargetDurations(result.getContent())
        return DailyRunPage(
            result.getContent().stream()
                .map<DailyRunSummary> { run: DailyMarketDataRun ->
                    responseAssembler.runSummary(
                        run,
                        targetDurations.get(run.id)
                    )
                }
                .toList(),
            AdminBatchQuerySupport.pagination(result, page, size)
        )
    }

    @Transactional(readOnly = true)
    fun run(runId: Long): DailyRunDetail {
        val run = requireRun(runId)
        val counts: MutableMap<String, Long> = LinkedHashMap<String, Long>()
        for (status in DailyMarketDataRunStatus.entries) counts.put(status.name, 0L)
        for (count
        in symbolRunRepository.countStatusesByDailyRunId(runId)) { counts.put(count.status!!.name, count.count) }
        val targetDurationMs = latestTargetDurations(java.util.List.of<DailyMarketDataRun>(run)).get(run.id)
        return DailyRunDetail(responseAssembler.runSummary(run, targetDurationMs), java.util.Map.copyOf<String, Long>(counts))
    }

    @Transactional(readOnly = true)
    fun symbolRuns(
        runId: Long,
        status: DailyMarketDataRunStatus?,
        statusGroup: AdminSymbolRunStatusGroup?,
        marketType: String?,
        query: String?,
        page: Int,
        size: Int
    ): DailySymbolRunPage {
        requireRun(runId)
        val result: Page<DailyMarketDataSymbolRun> = symbolRunRepository.searchAdminRuns(
            runId,
            status,
            if (statusGroup == null) null else statusGroup.name,
            AdminBatchQuerySupport.normalized(marketType),
            AdminBatchQuerySupport.normalizedOrEmpty(query),
            AdminBatchQuerySupport.pageRequest(page, size)
        )
        return DailySymbolRunPage(
            runId,
            result.getContent().stream().map<DailySymbolRunSummary> { symbolRun: DailyMarketDataSymbolRun ->
                responseAssembler.symbolRunSummary(symbolRun)
            }.toList(),
            AdminBatchQuerySupport.pagination(result, page, size)
        )
    }

    @Transactional(readOnly = true)
    fun symbolRun(symbolRunId: Long): DailySymbolRunDetail {
        val symbolRun = symbolRunRepository.findById(symbolRunId)
            .orElseThrow<AdminBatchApiException>(Supplier {
                notFound(
                    "DAILY_SYMBOL_RUN_NOT_FOUND", "일일 심볼 작업을 찾을 수 없습니다.", symbolRunId
                )
            })
        val expectedFiles = expectedFileRepository
            .findAllBySymbolRunIdOrderByIdAsc(symbolRunId)
            .stream()
            .map<ExpectedFile> { expectedFile: DailyMarketDataExpectedFile ->
                responseAssembler.expectedFile(
                    expectedFile
                )
            }
            .toList()
        return DailySymbolRunDetail(
            responseAssembler.symbolRunSummary(symbolRun),
            responseAssembler.stageTimeline(symbolRun),
            expectedFiles
        )
    }

    private fun requireRun(runId: Long): DailyMarketDataRun {
        return runRepository.findById(runId)
            .orElseThrow<AdminBatchApiException>(Supplier {
                notFound(
                    "DAILY_RUN_NOT_FOUND",
                    "일일 배치 작업을 찾을 수 없습니다.",
                    runId
                )
            })
    }

    private fun latestTargetDurations(runs: MutableList<DailyMarketDataRun>): Map<Long, Long?> {
        val runIds = runs.stream().map<Long> { obj: DailyMarketDataRun -> obj.id }.toList()
        if (runIds.isEmpty()) return emptyMap()
        val durations = HashMap<Long, Long?>()
        for (target
        in executionTargetRepository.findLatestRunTargetDurations(runIds)) {
            durations.put(target.runId!!, target.durationMs)
        }
        return durations
    }

    private fun notFound(code: String?, message: String?, id: Long): AdminBatchApiException {
        return AdminBatchApiException(HttpStatus.NOT_FOUND, code, message, java.util.Map.of<String, Any?>("id", id))
    }
}
