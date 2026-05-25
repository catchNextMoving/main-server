package wcwdfu.weasel.search.infra;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;

public interface ChartSearchRequestRepository extends JpaRepository<ChartSearchRequest, Long> {

    Optional<ChartSearchRequest> findByIdAndUserAccountId(Long id, Long userId);

    List<ChartSearchRequest> findByThreadIdOrderByCreatedAtDescIdDesc(Long threadId, Pageable pageable);

    List<ChartSearchRequest> findByStatusOrderByCreatedAtAsc(ChartSearchRequestStatus status, Pageable pageable);
}
