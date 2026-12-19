package app.buildloft.identity.password;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.IdentityProperties;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;

@Configuration(proxyBeanMethods = false)
class PasswordConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PasswordConfiguration.class);

    @Bean
    PasswordBlocklist passwordBlocklist(IdentityProperties identity, ResourceLoader resources) {
        IdentityProperties.Password settings = identity.password();
        PasswordBlocklist list = PasswordBlocklist.load(resources.getResource(settings.blocklist()),
                settings.minLength(), settings.maxLength());
        if (list.size() == 0) {
            log.info("No password blocklist entries loaded from {}; generated and context candidates apply"
                    + " (docs/engineering/password-blocklist.md)", settings.blocklist());
        } else {
            log.info("Password blocklist: {} entries of {} to {} code points from {} ({} lines read)", list.size(),
                    settings.minLength(), settings.maxLength(), list.source(), list.linesRead());
        }
        return list;
    }

    @Bean
    PasswordPolicy passwordPolicy(IdentityProperties identity, BuildloftProperties app, PasswordBlocklist blocklist) {
        List<String> names = new ArrayList<>(identity.password().serviceNames());
        String host = URI.create(app.publicBaseUrl()).getHost();
        if (host != null) {
            names.add(host.toLowerCase(Locale.ROOT));
        }
        return new PasswordPolicy(identity.password(), blocklist, names);
    }

    @Bean
    HashPermits passwordHashPermits(IdentityProperties identity) {
        IdentityProperties.Hash hash = identity.hash();
        return new HashPermits(hash.permits(), hash.maxWaiting(), hash.maxWait(), hash.retryAfter());
    }

    @Bean
    PasswordHasher passwordHasher(IdentityProperties identity, HashPermits permits) {
        IdentityProperties.Hash hash = identity.hash();
        if (!hash.meetsFloor()) {
            // Production refuses this (IdentityProductionGuard); elsewhere it is allowed for experiments only.
            log.warn("Argon2id parameters below the approved floor (m={} KiB, t={}, p={}, salt {} B, hash {} B);"
                            + " never use them for real accounts", hash.memoryKib(), hash.iterations(), hash.parallelism(),
                    hash.saltLength(), hash.hashLength());
        }
        log.info("Password hashing: Argon2id m={} KiB, t={}, p={}; {} permits, {} waiting, max wait {}",
                hash.memoryKib(), hash.iterations(), hash.parallelism(), hash.permits(), hash.maxWaiting(),
                hash.maxWait());
        return new PasswordHasher(hash, permits);
    }
}
