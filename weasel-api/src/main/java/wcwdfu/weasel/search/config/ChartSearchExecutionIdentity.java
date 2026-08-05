package wcwdfu.weasel.search.config;

import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class ChartSearchExecutionIdentity {

    private final String ownerId = UUID.randomUUID().toString();

    public String ownerId() {
        return ownerId;
    }
}
