package app.buildloft.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Migrations that have been pushed to the shared repository must never change (docs/engineering rules and the
 * technical baseline). Flyway already refuses an edited migration on a database that applied it, but a fresh
 * database accepts any edit, and so would a developer who recreates their own. This test pins the SHA-256 of every
 * pushed migration so an edit fails in CI instead of surfacing later on a database that already ran the old one.
 *
 * <p>To add a migration: create the next version file, push it, and add its hash below in the same change as
 * its first push. Never change or remove an existing line. Fix a mistake with a new migration.
 *
 * <p>Line endings are normalized before hashing so a Windows checkout and a Linux runner agree.
 */
class PushedMigrationsTest {

    private static final Path DIR = Path.of("src", "main", "resources", "db", "migration");

    /**
     * File name to SHA-256 as pushed. V1 and V2 were pushed to main (V1 in 799640a, V2 in 6571a4f). V3 is pinned in the
     * identity subtask 2 change that first pushes it. V4 is pinned in the Batch A correction (DEC-027) that first pushes it.
     * V5 is pinned in the identity subtask 4 change that first pushes it.
     */
    private static final Map<String, String> PUSHED = Map.of(
            "V1__baseline.sql", "7e9bf005e7625836e52466931369a5ac33feb49812595a7c3ed3e97b7d22b647",
            "V2__jobs_and_email.sql", "324cfff99a4fecd7ae7eb02523e65e0691fb6f2e9015ba887c191cc22f20ca61",
            "V3__identity_accounts.sql", "4d9629c20e650a485b5cff404b2a9fd091ee01ce6a1f98b6557c3b16bb9a75c4",
            "V4__account_delivery_email.sql", "90b63927eda869b2deaffa9302630ce16af4a4c9ed60cad2b1a58f8130f05c1b",
            "V5__identity_throttling.sql", "a85e4375312b9a8da8365fcd098473c29d12660cecfaa9ea94ba990486487b6f");

    private static String hash(Path file) throws Exception {
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static int version(String fileName) {
        return Integer.parseInt(fileName.substring(1, fileName.indexOf("__")));
    }

    @Test
    void everyPushedMigrationIsUnchanged() throws Exception {
        for (Map.Entry<String, String> pushed : new TreeMap<>(PUSHED).entrySet()) {
            Path file = DIR.resolve(pushed.getKey());
            assertThat(file).as(pushed.getKey() + " was pushed and must still exist").exists();
            assertThat(hash(file)).as(pushed.getKey() + " was pushed and must not be edited; add a new migration instead")
                    .isEqualTo(pushed.getValue());
        }
    }

    @Test
    void anyOtherMigrationIsNewerThanEveryPushedOne() throws IOException {
        int highestPushed = PUSHED.keySet().stream().mapToInt(PushedMigrationsTest::version).max().orElseThrow();
        List<String> files;
        try (Stream<Path> s = Files.list(DIR)) {
            files = s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).sorted().toList();
        }
        for (String name : files) {
            if (!PUSHED.containsKey(name)) {
                assertThat(version(name)).as(name + " is not pinned yet, so it must be newer than every pushed migration")
                        .isGreaterThan(highestPushed);
            }
        }
    }
}
