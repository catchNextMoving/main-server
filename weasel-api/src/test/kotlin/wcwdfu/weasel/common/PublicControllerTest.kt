package wcwdfu.weasel.common

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.common.api.PublicController

class PublicControllerTest {
    private val publicController = PublicController()

    @Test
    fun pingShouldReturnOkStatus() {
        val result = publicController.ping()
        Assertions.assertThat(result.get("status")).isEqualTo("ok")
    }
}
