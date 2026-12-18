package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.buildloft.support.PostgresTestConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The queue and the email table have no HTTP surface in this task (FR-JOB-016, SEC-JOB-003). Queue state is
 * visible only through aggregate metrics and the health indicator, never through job or message contents.
 */
@SpringBootTest(properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.email.provider=recording",
        "buildloft.email.from-address=noreply@example.test",
        "buildloft.email.hash-secret=integration-test-secret-0123456789abcdef"
})
@Import(PostgresTestConfig.class)
@AutoConfigureMockMvc
class NoQueueEndpointTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @Test
    void noPathExposesJobsOrEmailMessagesOrAllowsEnqueueingOverHttp() throws Exception {
        String[] paths = {"/api/jobs", "/api/jobs/1", "/api/email", "/api/emails", "/api/email/send", "/api/admin/jobs",
                "/api/admin/email", "/jobs", "/email", "/actuator/jobs", "/actuator/email", "/actuator/env",
                "/actuator/beans", "/actuator/configprops", "/actuator/heapdump"};
        for (String path : paths) {
            mvc.perform(get(path)).andExpect(status().isNotFound());
            mvc.perform(post(path).contentType("application/json").content("{\"to\":\"a@example.com\"}"))
                    .andExpect(status().is4xxClientError());
        }
        assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE idempotency_key LIKE 'http%'").query(Long.class).single()).isZero();
    }

    @Test
    void healthShowsOnlyAnOverallStatusWithNoQueueContents() throws Exception {
        String body = mvc.perform(get("/actuator/health")).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("@").doesNotContain("job").doesNotContain("payload").doesNotContain("recipient");
    }
}
