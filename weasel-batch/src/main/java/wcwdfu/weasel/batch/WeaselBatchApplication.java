package wcwdfu.weasel.batch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = "wcwdfu.weasel")
@EntityScan(basePackages = "wcwdfu.weasel")
@EnableJpaRepositories(basePackages = "wcwdfu.weasel")
public class WeaselBatchApplication {

	public static void main(String[] args) {
		SpringApplication.run(WeaselBatchApplication.class, args);
	}
}
