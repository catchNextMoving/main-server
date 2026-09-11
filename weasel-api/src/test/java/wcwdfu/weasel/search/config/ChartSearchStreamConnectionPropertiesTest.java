package wcwdfu.weasel.search.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ChartSearchStreamConnectionPropertiesTest {

    @Test
    void defaultsToFourConnectionsAndOneMinuteLease() {
        new ApplicationContextRunner().withUserConfiguration(ChartSearchStreamConnectionProperties.class)
            .run(context -> {
                var properties = context.getBean(ChartSearchStreamConnectionProperties.class);
                assertThat(properties.maxConnections()).isEqualTo(4);
                assertThat(properties.leaseMillis()).isEqualTo(60000);
                assertThat(properties.namespace()).isEqualTo("weasel:chart-search:connections");
            });
    }

    @Test
    void rejectsInvalidLimitsAndHeartbeatThatCannotRenewInTime() {
        assertThatThrownBy(() -> new ChartSearchStreamConnectionProperties(0, 60000, "test", 15000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChartSearchStreamConnectionProperties(4, 15000, "test", 15000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChartSearchStreamConnectionProperties(4, 60000, " ", 15000))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
