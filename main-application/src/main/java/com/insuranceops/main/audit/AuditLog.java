package com.insuranceops.main.audit;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Repository
@Profile("oracle")
public class AuditLog {
    private final JdbcClient jdbc;

    AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, long id, String before, String after) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String actor = authentication == null ? "SYSTEM" : authentication.getName();
        jdbc.sql("""
                INSERT INTO operation_audit (actor, action_name, record_id, old_status, new_status)
                VALUES (?, ?, ?, ?, ?)
                """).params(actor, action, id, before, after).update();
    }

    List<Entry> latest() {
        return jdbc.sql("""
                SELECT id, occurred_at, actor, action_name, record_id, old_status, new_status
                FROM operation_audit ORDER BY id DESC FETCH FIRST 100 ROWS ONLY
                """).query(Entry.class).list();
    }

    record Entry(long id, OffsetDateTime occurredAt, String actor, String actionName,
                 long recordId, String oldStatus, String newStatus) {}
}

@RestController
@Profile("oracle")
class AuditController {
    private final AuditLog audit;

    AuditController(AuditLog audit) {
        this.audit = audit;
    }

    @GetMapping("/api/audit")
    List<AuditLog.Entry> latest() {
        return audit.latest();
    }
}
