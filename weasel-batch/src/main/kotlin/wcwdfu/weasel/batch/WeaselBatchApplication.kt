package wcwdfu.weasel.batch

import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing
import org.springframework.batch.core.configuration.annotation.EnableJdbcJobRepository
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.persistence.autoconfigure.EntityScan
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

@SpringBootApplication(scanBasePackages = ["wcwdfu.weasel"])
@EnableBatchProcessing
@EnableJdbcJobRepository
@EntityScan(basePackages = ["wcwdfu.weasel"])
@EnableJpaRepositories(basePackages = ["wcwdfu.weasel"])
class WeaselBatchApplication {
    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val context = SpringApplication.run(WeaselBatchApplication::class.java, *args)
            val exitCode = SpringApplication.exit(context)
            System.exit(exitCode)
        }
    }
}
