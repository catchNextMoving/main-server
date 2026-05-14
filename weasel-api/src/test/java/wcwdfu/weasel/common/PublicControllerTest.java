package wcwdfu.weasel.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.common.api.PublicController;

class PublicControllerTest {

    private final PublicController publicController = new PublicController();

    @Test
    void pingShouldReturnOkStatus() {
        Map<String, String> result = publicController.ping();
        assertThat(result.get("status")).isEqualTo("ok");
    }
}

