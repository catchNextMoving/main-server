package wcwdfu.weasel.batch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = "wcwdfu.weasel")
@EntityScan(basePackages = "wcwdfu.weasel")
@EnableJpaRepositories(basePackages = "wcwdfu.weasel")
public class WeaselBatchApplication {

	public static void main(String[] args) {
		ConfigurableApplicationContext context = SpringApplication.run(WeaselBatchApplication.class, args);
		int exitCode = SpringApplication.exit(context);
		System.exit(exitCode);
	}
}
