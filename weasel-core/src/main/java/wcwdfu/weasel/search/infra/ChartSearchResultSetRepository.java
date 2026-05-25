package wcwdfu.weasel.search.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.search.domain.ChartSearchResultSet;

public interface ChartSearchResultSetRepository extends JpaRepository<ChartSearchResultSet, Long> {

    Optional<ChartSearchResultSet> findBySearchRequestId(Long searchRequestId);

    void deleteBySearchRequestId(Long searchRequestId);
}
