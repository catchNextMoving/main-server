package wcwdfu.weasel.batch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;

@Tag("medium")
@SpringBootTest
class BatchInfrastructureConfigurationTest {

    private final ConfigurableApplicationContext applicationContext;

    @Autowired
    BatchInfrastructureConfigurationTest(ConfigurableApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    @Test
    void jobRepositoryUsesJdbcMetadataInsteadOfResourcelessDefault() {
        String beanClassName = applicationContext.getBeanFactory()
            .getBeanDefinition("jobRepository")
            .getBeanClassName();

        assertThat(beanClassName).isEqualTo(JdbcJobRepositoryFactoryBean.class.getName());
    }
}
