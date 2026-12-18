package app.buildloft;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BuildloftBackendApplication {

    // UTC internally (see docs/engineering). Must run before any database driver loads: the
    // PostgreSQL driver sends the JVM zone on connect, and PostgreSQL 18 rejects legacy aliases
    // such as "Asia/Calcutta". Runs in tests too, because the test context loads this class.
    static {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    public static void main(String[] args) {
        SpringApplication.run(BuildloftBackendApplication.class, args);
    }
}
