package wcwdfu.weasel.search.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import java.time.Instant
import java.util.*

interface ChartSearchRequestRepository : JpaRepository<ChartSearchRequest, Long> {
    fun findByIdAndUserAccountId(id: Long?, userId: Long?): Optional<ChartSearchRequest>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select request from ChartSearchRequest request where request.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<ChartSearchRequest>

    fun existsByThreadIdAndStatusIn(threadId: Long?, statuses: MutableCollection<ChartSearchRequestStatus>?): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """select request
from ChartSearchRequest request
where request.thread.id = :threadId
  and request.status in :statuses
order by request.id"""
    )
    fun findByThreadIdAndStatusInForUpdate(
        @Param("threadId") threadId: Long?,
        @Param("statuses") statuses: MutableCollection<ChartSearchRequestStatus>?
    ): MutableList<ChartSearchRequest>

    fun countByUserAccountIdAndStatusIn(userId: Long?, statuses: MutableCollection<ChartSearchRequestStatus>?): Long

    @Query(
        """select request.createdAt
from ChartSearchRequest request
where request.userAccount.id = :userId and request.createdAt > :since
order by request.createdAt desc, request.id desc"""
    )
    fun findRecentCreatedAtByUserId(
        @Param("userId") userId: Long?,
        @Param("since") since: Instant?,
        pageable: Pageable?
    ): MutableList<Instant>

    fun findByThreadIdOrderByCreatedAtDescIdDesc(
        threadId: Long?,
        pageable: Pageable?
    ): MutableList<ChartSearchRequest>

    fun findByStatusOrderByCreatedAtAsc(
        status: ChartSearchRequestStatus?,
        pageable: Pageable?
    ): MutableList<ChartSearchRequest>

    @Query(
        """select request.id
from ChartSearchRequest request
where request.status in :statuses
  and (request.leaseExpiresAt is null or request.leaseExpiresAt < :now)
order by request.createdAt, request.id"""
    )
    fun findExpiredActiveIds(
        @Param("statuses") statuses: MutableCollection<ChartSearchRequestStatus>?,
        @Param("now") now: Instant?,
        pageable: Pageable?
    ): MutableList<Long>

    @Query(
        value = """select id
from chart_search_request
where status not in ('PENDING', 'RUNNING')
  and analysis_image_json is not null
  and analysis_image_json ->> 'deletedAt' is null
order by id""", nativeQuery = true
    )
    fun findTerminalIdsWithUndeletedAnalysisImages(pageable: Pageable?): MutableList<Long>

    @Query(
        value = """select request.id
from chart_search_request request
join chat_attachment attachment on attachment.id = request.image_attachment_id
where request.status not in ('PENDING', 'RUNNING')
  and attachment.metadata_json ->> 'imageReplacementRequired' = 'true'
  and attachment.metadata_json ->> 'contentDeletedAt' is null
order by request.id""", nativeQuery = true
    )
    fun findTerminalIdsWithUndeletedRejectedImages(pageable: Pageable?): MutableList<Long>
}
