package wcwdfu.weasel.search.infra;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;

public interface ChartSearchRequestRepository extends JpaRepository<ChartSearchRequest, Long> {

    Optional<ChartSearchRequest> findByIdAndUserAccountId(Long id, Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select request from ChartSearchRequest request where request.id = :id")
    Optional<ChartSearchRequest> findByIdForUpdate(@Param("id") Long id);

    boolean existsByThreadIdAndStatusIn(Long threadId, Collection<ChartSearchRequestStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select request
        from ChartSearchRequest request
        where request.thread.id = :threadId
          and request.status in :statuses
        order by request.id
        """)
    List<ChartSearchRequest> findByThreadIdAndStatusInForUpdate(
        @Param("threadId") Long threadId,
        @Param("statuses") Collection<ChartSearchRequestStatus> statuses
    );

    long countByUserAccountIdAndStatusIn(Long userId, Collection<ChartSearchRequestStatus> statuses);

    @Query("""
        select request.createdAt
        from ChartSearchRequest request
        where request.userAccount.id = :userId and request.createdAt > :since
        order by request.createdAt desc, request.id desc
        """)
    List<Instant> findRecentCreatedAtByUserId(
        @Param("userId") Long userId,
        @Param("since") Instant since,
        Pageable pageable
    );

    List<ChartSearchRequest> findByThreadIdOrderByCreatedAtDescIdDesc(Long threadId, Pageable pageable);

    List<ChartSearchRequest> findByStatusOrderByCreatedAtAsc(ChartSearchRequestStatus status, Pageable pageable);

    @Query("""
        select request.id
        from ChartSearchRequest request
        where request.status in :statuses
          and (request.leaseExpiresAt is null or request.leaseExpiresAt < :now)
        order by request.createdAt, request.id
        """)
    List<Long> findExpiredActiveIds(
        @Param("statuses") Collection<ChartSearchRequestStatus> statuses,
        @Param("now") Instant now,
        Pageable pageable
    );

    @Query(value = """
        select id
        from chart_search_request
        where status not in ('PENDING', 'RUNNING')
          and analysis_image_json is not null
          and analysis_image_json ->> 'deletedAt' is null
        order by id
        """, nativeQuery = true)
    List<Long> findTerminalIdsWithUndeletedAnalysisImages(Pageable pageable);

    @Query(value = """
        select request.id
        from chart_search_request request
        join chat_attachment attachment on attachment.id = request.image_attachment_id
        where request.status not in ('PENDING', 'RUNNING')
          and attachment.metadata_json ->> 'imageReplacementRequired' = 'true'
          and attachment.metadata_json ->> 'contentDeletedAt' is null
        order by request.id
        """, nativeQuery = true)
    List<Long> findTerminalIdsWithUndeletedRejectedImages(Pageable pageable);
}
