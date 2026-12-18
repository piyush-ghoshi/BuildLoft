package app.buildloft;

import org.junit.jupiter.api.Test;
import app.buildloft.support.PostgresTestConfig;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(PostgresTestConfig.class)
class BuildloftBackendApplicationTests {

	@Test
	void contextLoads() {
	}

}
