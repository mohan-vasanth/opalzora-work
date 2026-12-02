package com.opalzora.liveview.audit;

import com.opalzora.liveview.profile.Role;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only audit trail (liveview.audit_logs; UPDATE/DELETE are blocked by grant and trigger).
 * Never record passwords, tokens or other secrets in {@code details}.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AuditService(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Entry(
            UUID actorId,
            Role actorRole,
            AuditAction action,
            String entityType,
            String entityId,
            UUID projectId,
            Map<String, ?> details,
            String ipAddress) {}

    /** Records an event. Failures are logged loudly but never break the user's request. */
    public void record(Entry e) {
        try {
            jdbc.sql("""
                    insert into liveview.audit_logs (actor_id, actor_role, action, entity_type, entity_id, project_id, details, ip_address)
                    values (:actor, cast(:role as liveview.app_role), :action, :etype, :eid, :project, cast(:details as jsonb), cast(:ip as inet))
                    """)
                    .param("actor", e.actorId())
                    .param("role", e.actorRole() == null ? null : e.actorRole().name())
                    .param("action", e.action().name())
                    .param("etype", e.entityType())
                    .param("eid", e.entityId())
                    .param("project", e.projectId())
                    .param("details", json.writeValueAsString(e.details() == null ? Map.of() : e.details()))
                    .param("ip", e.ipAddress())
                    .update();
        } catch (RuntimeException ex) {
            log.error("AUDIT WRITE FAILED for action {} (entity {} {})", e.action(), e.entityType(), e.entityId(), ex);
        }
    }

    public record LogRow(
            long id,
            UUID actorId,
            String actorRole,
            String action,
            String entityType,
            String entityId,
            UUID projectId,
            Map<String, Object> details,
            String ipAddress,
            String createdAt) {}

    public List<LogRow> recent(UUID projectId, UUID actorId, int limit) {
        StringBuilder sql = new StringBuilder("""
                select id, actor_id, actor_role::text as actor_role, action, entity_type, entity_id, project_id,
                       details::text as details, host(ip_address) as ip, created_at
                  from liveview.audit_logs where true
                """);
        List<Object> args = new ArrayList<>();
        if (projectId != null) {
            sql.append(" and project_id = ?");
            args.add(projectId);
        }
        if (actorId != null) {
            sql.append(" and actor_id = ?");
            args.add(actorId);
        }
        sql.append(" order by created_at desc, id desc limit ?");
        args.add(limit);
        return jdbc.sql(sql.toString())
                .params(args)
                .query((rs, n) -> new LogRow(
                        rs.getLong("id"),
                        rs.getObject("actor_id", UUID.class),
                        rs.getString("actor_role"),
                        rs.getString("action"),
                        rs.getString("entity_type"),
                        rs.getString("entity_id"),
                        rs.getObject("project_id", UUID.class),
                        json.readValue(rs.getString("details"), new TypeReference<Map<String, Object>>() {}),
                        rs.getString("ip"),
                        rs.getObject("created_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toString()))
                .list();
    }
}
