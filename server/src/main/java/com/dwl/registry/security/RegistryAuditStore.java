package com.dwl.registry.security;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.SecurityModels.AuditRecord;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class RegistryAuditStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryAuditStore.class);
    private static final int MEM_CAP = 1000;

    private final RegistryProperties props;
    private final JdbcTemplate jdbc;
    private volatile boolean dbReady = false;
    private final Deque<AuditRecord> memLogs = new ConcurrentLinkedDeque<>();
    private final AtomicLong memId = new AtomicLong(1L);

    public RegistryAuditStore(RegistryProperties props, ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.props = props;
        this.jdbc = jdbcProvider.getIfAvailable();
    }

    @PostConstruct
    public void init() {
        if (jdbc == null) return;
        try {
            if (props.isAutoInitSchema()) {
                jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                jdbc.execute("""
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_audit_log (
                            id BIGSERIAL PRIMARY KEY,
                            operator VARCHAR(64) NOT NULL DEFAULT '',
                            role_code VARCHAR(32) NOT NULL DEFAULT '',
                            client_ip VARCHAR(64) NOT NULL DEFAULT '',
                            category VARCHAR(32) NOT NULL DEFAULT 'SYSTEM',
                            action VARCHAR(64) NOT NULL DEFAULT '',
                            target VARCHAR(256) NOT NULL DEFAULT '',
                            risk_level VARCHAR(16) NOT NULL DEFAULT 'LOW',
                            result VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',
                            detail VARCHAR(1000) NOT NULL DEFAULT '',
                            create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
                        )""");
            }
            dbReady = true;
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][AUDIT] PG 暂不可达，审计日志回退内存模式: {}", e.getMessage());
        }
    }

    public void record(String operator, String roleCode, String clientIp, String category,
                       String action, String target, String riskLevel, String result, String detail) {
        String op = clip(operator, 64);
        String role = clip(roleCode, 32);
        String ip = clip(clientIp, 64);
        String cat = clip(category, 32);
        String act = clip(action, 64);
        String tgt = clip(target, 256);
        String risk = clip(riskLevel, 16);
        String res = clip(result, 16);
        String det = clip(detail, 1000);
        if (dbReady) {
            try {
                jdbc.update(
                        "INSERT INTO dwl_registry.reg_audit_log (operator,role_code,client_ip,category,action,target,risk_level,result,detail) VALUES (?,?,?,?,?,?,?,?,?)",
                        op, role, ip, cat, act, tgt, risk, res, det
                );
                return;
            } catch (Exception e) {
                log.debug("[DWL-REG][AUDIT] 写入 PG 审计失败: {}", e.getMessage());
            }
        }
        memLogs.addFirst(AuditRecord.builder()
                .id(memId.getAndIncrement())
                .operator(op).roleCode(role).clientIp(ip).category(cat).action(act)
                .target(tgt).riskLevel(risk).result(res).detail(det).createTime(LocalDateTime.now())
                .build());
        while (memLogs.size() > MEM_CAP) {
            memLogs.pollLast();
        }
    }

    public List<AuditRecord> query(String category, String riskLevel, String operator, int limit) {
        int cap = Math.max(1, Math.min(limit, 200));
        String cat = blankToNull(category);
        String risk = blankToNull(riskLevel);
        String op = blankToNull(operator);
        if (dbReady) {
            StringBuilder sql = new StringBuilder(
                    "SELECT id,operator,role_code,client_ip,category,action,target,risk_level,result,detail,create_time FROM dwl_registry.reg_audit_log WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (cat != null) { sql.append(" AND category=?"); args.add(cat); }
            if (risk != null) { sql.append(" AND risk_level=?"); args.add(risk); }
            if (op != null) { sql.append(" AND LOWER(operator) LIKE ?"); args.add("%" + op.toLowerCase() + "%"); }
            sql.append(" ORDER BY id DESC LIMIT ?");
            args.add(cap);
            return jdbc.query(sql.toString(), (rs, i) -> {
                Timestamp ts = rs.getTimestamp("create_time");
                return AuditRecord.builder()
                        .id(rs.getLong("id"))
                        .operator(rs.getString("operator"))
                        .roleCode(rs.getString("role_code"))
                        .clientIp(rs.getString("client_ip"))
                        .category(rs.getString("category"))
                        .action(rs.getString("action"))
                        .target(rs.getString("target"))
                        .riskLevel(rs.getString("risk_level"))
                        .result(rs.getString("result"))
                        .detail(rs.getString("detail"))
                        .createTime(ts == null ? null : ts.toLocalDateTime())
                        .build();
            }, args.toArray());
        }
        List<AuditRecord> out = new ArrayList<>();
        for (AuditRecord r : memLogs) {
            if (cat != null && !cat.equals(r.getCategory())) continue;
            if (risk != null && !risk.equals(r.getRiskLevel())) continue;
            if (op != null && !r.getOperator().toLowerCase().contains(op.toLowerCase())) continue;
            out.add(r);
            if (out.size() >= cap) break;
        }
        return out;
    }

    public long countHighRiskLast24h() {
        if (dbReady) {
            Long c = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM dwl_registry.reg_audit_log WHERE risk_level='HIGH' AND create_time >= NOW() - INTERVAL '24 hours'",
                    Long.class);
            return c == null ? 0L : c;
        }
        return memLogs.stream().filter(r -> "HIGH".equals(r.getRiskLevel())).count();
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
