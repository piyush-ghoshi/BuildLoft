package app.buildloft.identity.policy;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
class PolicyConfiguration {

    @Bean
    PolicyRecordRepository policyRecordRepository(JdbcClient jdbc) {
        return new PolicyRecordRepository(jdbc);
    }
}
