package com.insuranceops.main.security;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("oracle")
public class DemoUsers {
    private final JdbcClient jdbc;

    DemoUsers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void create() {
        var encoder = new BCryptPasswordEncoder(12);
        for (var account : Map.of("operations", "OPERATIONS", "claims", "CLAIMS", "admin", "ADMIN").entrySet()) {
            String role = account.getValue();
            String password = System.getenv("INSURANCE_" + role + "_PASSWORD");
            if (password == null || password.isBlank() || password.length() < 12
                    || password.getBytes(StandardCharsets.UTF_8).length > 72) {
                throw new IllegalArgumentException("Provide a password of at least 12 characters and at most 72 bytes for " + role);
            }
            jdbc.sql("""
                    MERGE INTO app_user target
                    USING (SELECT ? username, ? password_hash, ? role_name FROM dual) source
                    ON (target.username = source.username)
                    WHEN NOT MATCHED THEN INSERT (username, password_hash, role_name)
                    VALUES (source.username, source.password_hash, source.role_name)
                    """).params(account.getKey(), encoder.encode(password), role).update();
        }
    }
}
