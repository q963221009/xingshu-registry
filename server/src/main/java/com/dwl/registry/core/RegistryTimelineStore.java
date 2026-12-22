package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.HubModels.TimelineEvent;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 控制面时间机器（Immutable Control-Plane Event Sourcing & Replay）：
 * 记录每一次服务拓扑、配置发布/灰度、AI/MCP 资产、OpenFeature 特性开关、流量治理策略与零信任身份变更，
 * 支持按时间窗口回放并输出 CloudEvents 1.0 标准事件载荷。
 */
@Component
public class RegistryTimelineStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryTimelineStore.class);
    private static final int MEM_CAP = 1000;

    private final RegistryProperties props;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private volatile boolean dbReady = false;

    private final Deque<TimelineEvent> memEvents = new ConcurrentLinkedDeque<>();
    private final AtomicLong memSeq = new AtomicLong(1L);

    public RegistryTimelineStore(RegistryProperties props,
                                 ObjectProvider<JdbcTemplate> jdbcProvider,
                                 ObjectMapper mapper) {
        this.props = props;
        this.jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() {
        if (jdbc == null) return;
        try {
            if (props.isAutoInitSchema()) {
                jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                jdbc.execute("""
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_timeline_event (
                            id BIGSERIAL PRIMARY KEY,
                            event_id VARCHAR(64) NOT NULL UNIQUE,
                            namespace_id VARCHAR(64) NOT NULL DEFAULT 'prod',
                            plane VARCHAR(32) NOT NULL DEFAULT 'SYSTEM',
                            event_type VARCHAR(64) NOT NULL,
                            target_id VARCHAR(256) NOT NULL DEFAULT '',
                            severity VARCHAR(16) NOT NULL DEFAULT 'INFO',
                            operator VARCHAR(64) NOT NULL DEFAULT 'system',
                            summary VARCHAR(500) NOT NULL DEFAULT '',
                            snapshot_json TEXT NOT NULL DEFAULT '{}',
                            create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
                        )""");
                jdbc.execute("CREATE INDEX IF NOT EXISTS idx_reg_timeline_time ON dwl_registry.reg_timeline_event (create_time DESC)");
            }
            dbReady = true;
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][TIMELINE] PostgreSQL 不可用，时间机器降级为内存环形缓冲: {}", e.getMessage());
        }
    }

    public TimelineEvent record(String namespaceId, String plane, String eventType, String targetId,
                                String severity, String operator, String summary, Object snapshotObj) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? "prod" : namespaceId.trim();
        String pl = (plane == null || plane.isBlank()) ? "SYSTEM" : plane.trim().toUpperCase();
        String sev = (severity == null || severity.isBlank()) ? "INFO" : severity.trim().toUpperCase();
        String op = (operator == null || operator.isBlank()) ? "system" : operator.trim();
        String sum = summary == null ? "" : (summary.length() > 480 ? summary.substring(0, 480) : summary);
        String snapJson = "{}";
        if (snapshotObj != null) {
            try {
                snapJson = (snapshotObj instanceof String s) ? s : mapper.writeValueAsString(snapshotObj);
            } catch (Exception ignored) {}
        }
        String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        LocalDateTime now = LocalDateTime.now();

        TimelineEvent evt = TimelineEvent.builder()
                .id(memSeq.getAndIncrement())
                .eventId(eventId)
                .namespaceId(ns)
                .plane(pl)
                .eventType(eventType)
                .targetId(targetId == null ? "" : targetId)
                .severity(sev)
                .operator(op)
                .summary(sum)
                .snapshotJson(snapJson)
                .createTime(now)
                .build();

        memEvents.addFirst(evt);
        while (memEvents.size() > MEM_CAP) {
            memEvents.pollLast();
        }
        if (dbReady) {
            try {
                jdbc.update("""
                        INSERT INTO dwl_registry.reg_timeline_event
                        (event_id, namespace_id, plane, event_type, target_id, severity, operator, summary, snapshot_json)
                        VALUES (?,?,?,?,?,?,?,?,?)""",
                        eventId, ns, pl, eventType, evt.getTargetId(), sev, op, sum, snapJson);
            } catch (Exception e) {
                log.debug("[DWL-REG][TIMELINE] 写入事件跳过: {}", e.getMessage());
            }
        }
        return evt;
    }

    public List<TimelineEvent> query(String namespaceId, String plane, String keyword, int limit) {
        int cap = Math.max(1, Math.min(limit, 200));
        if (dbReady) {
            StringBuilder sql = new StringBuilder("SELECT * FROM dwl_registry.reg_timeline_event WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (namespaceId != null && !namespaceId.isBlank()) {
                sql.append(" AND namespace_id=?");
                args.add(namespaceId.trim());
            }
            if (plane != null && !plane.isBlank()) {
                sql.append(" AND plane=?");
                args.add(plane.trim().toUpperCase());
            }
            if (keyword != null && !keyword.isBlank()) {
                sql.append(" AND (target_id ILIKE ? OR summary ILIKE ? OR event_type ILIKE ?)");
                String like = "%" + keyword.trim() + "%";
                args.add(like);
                args.add(like);
                args.add(like);
            }
            sql.append(" ORDER BY create_time DESC, id DESC LIMIT ?");
            args.add(cap);
            return jdbc.query(sql.toString(), (rs, i) -> {
                Timestamp ts = rs.getTimestamp("create_time");
                return TimelineEvent.builder()
                        .id(rs.getLong("id"))
                        .eventId(rs.getString("event_id"))
                        .namespaceId(rs.getString("namespace_id"))
                        .plane(rs.getString("plane"))
                        .eventType(rs.getString("event_type"))
                        .targetId(rs.getString("target_id"))
                        .severity(rs.getString("severity"))
                        .operator(rs.getString("operator"))
                        .summary(rs.getString("summary"))
                        .snapshotJson(rs.getString("snapshot_json"))
                        .createTime(ts == null ? null : ts.toLocalDateTime())
                        .build();
            }, args.toArray());
        }

        String kw = keyword == null ? "" : keyword.trim().toLowerCase();
        List<TimelineEvent> out = new ArrayList<>();
        for (TimelineEvent e : memEvents) {
            if (namespaceId != null && !namespaceId.isBlank() && !namespaceId.trim().equals(e.getNamespaceId())) continue;
            if (plane != null && !plane.isBlank() && !plane.trim().equalsIgnoreCase(e.getPlane())) continue;
            if (!kw.isEmpty() && !((e.getTargetId() + " " + e.getSummary() + " " + e.getEventType()).toLowerCase().contains(kw))) continue;
            out.add(e);
            if (out.size() >= cap) break;
        }
        return out;
    }

    /** 转换为标准 CloudEvents 1.0 信封格式（供 Webhook / EventBridge / Kafka 消费） */
    public Map<String, Object> toCloudEvent(TimelineEvent evt) {
        Map<String, Object> ce = new LinkedHashMap<>();
        ce.put("specversion", "1.0");
        ce.put("id", evt.getEventId());
        ce.put("source", "urn:xingshu:registry:" + evt.getNamespaceId());
        ce.put("type", "io.xingshu.registry." + evt.getPlane().toLowerCase() + "." + evt.getEventType().toLowerCase());
        ce.put("subject", evt.getTargetId());
        ce.put("time", evt.getCreateTime() == null ? LocalDateTime.now().toString() : evt.getCreateTime().toString());
        ce.put("datacontenttype", "application/json");
        ce.put("data", Map.of(
                "namespaceId", evt.getNamespaceId(),
                "plane", evt.getPlane(),
                "severity", evt.getSeverity(),
                "operator", evt.getOperator(),
                "summary", evt.getSummary(),
                "snapshot", evt.getSnapshotJson()
        ));
        return ce;
    }
}
