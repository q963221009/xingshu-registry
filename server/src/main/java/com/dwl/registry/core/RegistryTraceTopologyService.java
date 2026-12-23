package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 星枢 v1.1.0 OpenTelemetry / W3C Trace 真实调用链拓扑自动发现引擎：
 * <p>接收标准 OTLP/JSON Span 批次或直报服务调用边，实时聚合并融合进全域四维拓扑与爆炸半径图谱。</p>
 */
@Service
public class RegistryTraceTopologyService {

    private static final Logger log = LoggerFactory.getLogger(RegistryTraceTopologyService.class);
    private static final DateTimeFormatter ISO_LOCAL = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final RegistryProperties props;
    private final JdbcTemplate jdbc;

    private volatile boolean dbReady = false;
    private final ConcurrentHashMap<String, Map<String, Object>> memEdges = new ConcurrentHashMap<>();
    private final AtomicLong memIdGen = new AtomicLong(1L);

    public RegistryTraceTopologyService(RegistryProperties props,
                                        ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.props = props;
        this.jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
    }

    @PostConstruct
    public void init() {
        if (jdbc == null) return;
        try {
            if (props.isAutoInitSchema()) {
                jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                jdbc.execute("""
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_observed_trace_edge (
                            id BIGSERIAL PRIMARY KEY,
                            namespace_id VARCHAR(64) NOT NULL DEFAULT 'prod',
                            source_service VARCHAR(128) NOT NULL,
                            target_service VARCHAR(128) NOT NULL,
                            target_plane VARCHAR(32) NOT NULL DEFAULT 'SERVICE',
                            protocol VARCHAR(32) NOT NULL DEFAULT 'HTTP',
                            call_count BIGINT NOT NULL DEFAULT 0,
                            error_count BIGINT NOT NULL DEFAULT 0,
                            avg_latency_ms DOUBLE PRECISION NOT NULL DEFAULT 0.0,
                            p95_latency_ms DOUBLE PRECISION NOT NULL DEFAULT 0.0,
                            last_trace_id VARCHAR(128) NOT NULL DEFAULT '',
                            last_seen_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                            CONSTRAINT uk_reg_observed_trace_edge UNIQUE (namespace_id, source_service, target_service, protocol)
                        )""");
            }
            dbReady = true;
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][TRACE-TOPO] PostgreSQL 不可用，调用链拓扑降级内存存储: {}", e.getMessage());
        }
    }

    public Map<String, Object> ingestEdges(String namespaceId, List<Map<String, Object>> edges) {
        String ns = normNs(namespaceId);
        int ingested = 0;
        LocalDateTime now = LocalDateTime.now();
        if (edges != null) {
            for (Map<String, Object> e : edges) {
                if (e == null) continue;
                String src = trim(e.get("sourceService"));
                String dst = trim(e.get("targetService"));
                if (src.isEmpty() || dst.isEmpty() || src.equals(dst)) continue;
                String planeRaw = trim(e.get("targetPlane")).toUpperCase(Locale.ROOT);
                String plane = Set.of("SERVICE", "AI_ASSET", "FRONTEND").contains(planeRaw) ? planeRaw : "SERVICE";
                String protoRaw = trim(e.get("protocol")).toUpperCase(Locale.ROOT);
                String proto = protoRaw.isEmpty() ? "HTTP" : protoRaw;
                long calls = Math.max(1L, toLong(e.get("calls"), toLong(e.get("callCount"), 1L)));
                long errs = Math.max(0L, toLong(e.get("errorCount"), 0L));
                double avgLat = Math.max(0.0, toDouble(e.get("avgLatencyMs"), toDouble(e.get("latencyMs"), 0.0)));
                double p95Lat = Math.max(avgLat, toDouble(e.get("p95LatencyMs"), avgLat));
                String traceId = trim(e.get("traceId"));

                if (dbReady) {
                    jdbc.update("""
                            INSERT INTO dwl_registry.reg_observed_trace_edge
                            (namespace_id, source_service, target_service, target_plane, protocol,
                             call_count, error_count, avg_latency_ms, p95_latency_ms, last_trace_id, last_seen_time)
                            VALUES (?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
                            ON CONFLICT (namespace_id, source_service, target_service, protocol) DO UPDATE SET
                                target_plane = EXCLUDED.target_plane,
                                avg_latency_ms = CASE
                                    WHEN (dwl_registry.reg_observed_trace_edge.call_count + EXCLUDED.call_count) > 0
                                    THEN ((dwl_registry.reg_observed_trace_edge.avg_latency_ms * dwl_registry.reg_observed_trace_edge.call_count)
                                          + (EXCLUDED.avg_latency_ms * EXCLUDED.call_count))
                                         / (dwl_registry.reg_observed_trace_edge.call_count + EXCLUDED.call_count)
                                    ELSE EXCLUDED.avg_latency_ms END,
                                p95_latency_ms = GREATEST(dwl_registry.reg_observed_trace_edge.p95_latency_ms * 0.9, EXCLUDED.p95_latency_ms),
                                call_count = dwl_registry.reg_observed_trace_edge.call_count + EXCLUDED.call_count,
                                error_count = dwl_registry.reg_observed_trace_edge.error_count + EXCLUDED.error_count,
                                last_trace_id = CASE WHEN EXCLUDED.last_trace_id <> '' THEN EXCLUDED.last_trace_id ELSE dwl_registry.reg_observed_trace_edge.last_trace_id END,
                                last_seen_time = CURRENT_TIMESTAMP""",
                            ns, src, dst, plane, proto, calls, errs, avgLat, p95Lat, traceId);
                } else {
                    String key = ns + "@@" + src + "@@" + dst + "@@" + proto;
                    memEdges.compute(key, (k, prev) -> {
                        if (prev == null) {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("id", memIdGen.getAndIncrement());
                            m.put("namespaceId", ns);
                            m.put("sourceService", src);
                            m.put("targetService", dst);
                            m.put("targetPlane", plane);
                            m.put("protocol", proto);
                            m.put("callCount", calls);
                            m.put("errorCount", errs);
                            m.put("avgLatencyMs", round2(avgLat));
                            m.put("p95LatencyMs", round2(p95Lat));
                            m.put("lastTraceId", traceId);
                            m.put("lastSeenTime", now.format(ISO_LOCAL));
                            return m;
                        }
                        long prevCalls = toLong(prev.get("callCount"), 0L);
                        long totalCalls = prevCalls + calls;
                        double prevAvg = toDouble(prev.get("avgLatencyMs"), 0.0);
                        double newAvg = totalCalls == 0 ? avgLat : ((prevAvg * prevCalls) + (avgLat * calls)) / totalCalls;
                        double prevP95 = toDouble(prev.get("p95LatencyMs"), 0.0);
                        Map<String, Object> m = new LinkedHashMap<>(prev);
                        m.put("targetPlane", plane);
                        m.put("callCount", totalCalls);
                        m.put("errorCount", toLong(prev.get("errorCount"), 0L) + errs);
                        m.put("avgLatencyMs", round2(newAvg));
                        m.put("p95LatencyMs", round2(Math.max(prevP95 * 0.9, p95Lat)));
                        if (!traceId.isEmpty()) m.put("lastTraceId", traceId);
                        m.put("lastSeenTime", now.format(ISO_LOCAL));
                        return m;
                    });
                }
                ingested++;
            }
        }
        return Map.of("namespaceId", ns, "ingestedCount", ingested, "totalEdges", countEdges());
    }

    /**
     * 解析标准 OTLP/JSON Span 负载（resourceSpans[].scopeSpans[].spans[]）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> ingestOtlpSpans(String namespaceId, Map<String, Object> otlpPayload) {
        String ns = normNs(namespaceId);
        int parsedSpans = 0;
        List<Map<String, Object>> extracted = new ArrayList<>();
        if (otlpPayload != null && otlpPayload.get("resourceSpans") instanceof List<?> resourceSpans) {
            for (Object rsObj : resourceSpans) {
                if (!(rsObj instanceof Map<?, ?> rsMap)) continue;
                Map<String, Object> resAttrs = extractAttributes(
                        rsMap.get("resource") instanceof Map<?, ?> r ? (List<?>) r.get("attributes") : null);
                String srcService = trim(resAttrs.get("service.name"));
                if (srcService.isEmpty()) continue;

                Object scopeListObj = rsMap.get("scopeSpans");
                if (!(scopeListObj instanceof List<?> scopeSpans)) continue;
                for (Object ssObj : scopeSpans) {
                    if (!(ssObj instanceof Map<?, ?> ssMap)) continue;
                    if (!(ssMap.get("spans") instanceof List<?> spans)) continue;
                    for (Object spObj : spans) {
                        if (!(spObj instanceof Map<?, ?> sp)) continue;
                        parsedSpans++;
                        Map<String, Object> attrs = extractAttributes((List<?>) sp.get("attributes"));
                        String aiAsset = trim(attrs.get("ai.asset.code"));
                        String mcpServer = trim(attrs.get("mcp.server"));
                        String peerSvc = trim(attrs.get("peer.service"));
                        String netPeer = trim(attrs.get("net.peer.name"));

                        String target;
                        String targetPlane = "SERVICE";
                        String proto = trim(attrs.get("rpc.system")).toUpperCase(Locale.ROOT);
                        if (!aiAsset.isEmpty() || !mcpServer.isEmpty()) {
                            target = !aiAsset.isEmpty() ? aiAsset : mcpServer;
                            targetPlane = "AI_ASSET";
                            proto = "MCP";
                        } else if (!peerSvc.isEmpty()) {
                            target = peerSvc;
                        } else if (!netPeer.isEmpty()) {
                            target = netPeer;
                        } else {
                            continue;
                        }
                        if (proto.isEmpty()) {
                            proto = attrs.containsKey("http.method") || attrs.containsKey("http.request.method") ? "HTTP" : "GRPC";
                        }
                        long startNs = toLong(sp.get("startTimeUnixNano"), 0L);
                        long endNs = toLong(sp.get("endTimeUnixNano"), 0L);
                        double latencyMs = (startNs > 0 && endNs >= startNs) ? (endNs - startNs) / 1_000_000.0 : 0.0;
                        boolean isError = false;
                        if (sp.get("status") instanceof Map<?, ?> st) {
                            Object code = st.get("code");
                            isError = Integer.valueOf(2).equals(toInt(code, 0)) || "STATUS_CODE_ERROR".equals(String.valueOf(code));
                        }

                        Map<String, Object> edge = new LinkedHashMap<>();
                        edge.put("sourceService", srcService);
                        edge.put("targetService", target);
                        edge.put("targetPlane", targetPlane);
                        edge.put("protocol", proto);
                        edge.put("calls", 1L);
                        edge.put("errorCount", isError ? 1L : 0L);
                        edge.put("avgLatencyMs", latencyMs);
                        edge.put("p95LatencyMs", latencyMs);
                        edge.put("traceId", trim(sp.get("traceId")));
                        extracted.add(edge);
                    }
                }
            }
        }
        Map<String, Object> res = ingestEdges(ns, extracted);
        return Map.of(
                "namespaceId", ns,
                "parsedSpans", parsedSpans,
                "ingestedEdges", res.get("ingestedCount"),
                "totalEdges", res.get("totalEdges")
        );
    }

    public List<Map<String, Object>> listEdges(String namespaceId, int maxAgeMinutes, long minCalls) {
        String ns = namespaceId == null ? "" : namespaceId.trim();
        int maxAge = maxAgeMinutes <= 0 ? 1440 : maxAgeMinutes;
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(maxAge);
        long minC = Math.max(0L, minCalls);

        List<Map<String, Object>> raw;
        if (dbReady) {
            if (ns.isEmpty()) {
                raw = jdbc.query("SELECT * FROM dwl_registry.reg_observed_trace_edge ORDER BY call_count DESC",
                        (rs, i) -> mapEdgeRow(rs));
            } else {
                raw = jdbc.query("SELECT * FROM dwl_registry.reg_observed_trace_edge WHERE namespace_id=? ORDER BY call_count DESC",
                        (rs, i) -> mapEdgeRow(rs), ns);
            }
        } else {
            raw = new ArrayList<>(memEdges.values());
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> e : raw) {
            if (!dbReady && !ns.isEmpty() && !ns.equals(e.get("namespaceId"))) continue;
            long calls = toLong(e.get("callCount"), 0L);
            if (calls < minC) continue;
            LocalDateTime seen = parseTime(e.get("lastSeenTime"));
            if (seen != null && seen.isBefore(cutoff)) continue;

            long errs = toLong(e.get("errorCount"), 0L);
            double errPct = calls == 0 ? 0.0 : round2((errs * 100.0) / calls);
            double p95 = toDouble(e.get("p95LatencyMs"), 0.0);
            Map<String, Object> copy = new LinkedHashMap<>(e);
            copy.put("errorRatePct", errPct);
            copy.put("health", (errPct >= 5.0 || p95 >= 2000.0) ? "DEGRADED" : "HEALTHY");
            out.add(copy);
        }
        out.sort(Comparator.comparingLong((Map<String, Object> m) -> toLong(m.get("callCount"), 0L)).reversed());
        return out;
    }

    public boolean deleteEdge(String namespaceId, String sourceService, String targetService, String protocol) {
        String ns = normNs(namespaceId);
        String src = trim(sourceService);
        String dst = trim(targetService);
        String proto = trim(protocol).toUpperCase(Locale.ROOT);
        if (dbReady) {
            return jdbc.update(
                    "DELETE FROM dwl_registry.reg_observed_trace_edge WHERE namespace_id=? AND source_service=? AND target_service=? AND protocol=?",
                    ns, src, dst, proto) > 0;
        }
        return memEdges.remove(ns + "@@" + src + "@@" + dst + "@@" + proto) != null;
    }

    public int countEdges() {
        if (dbReady) {
            Integer c = jdbc.queryForObject("SELECT COUNT(1) FROM dwl_registry.reg_observed_trace_edge", Integer.class);
            return c == null ? 0 : c;
        }
        return memEdges.size();
    }

    private static Map<String, Object> extractAttributes(List<?> attrList) {
        Map<String, Object> out = new HashMap<>();
        if (attrList == null) return out;
        for (Object item : attrList) {
            if (!(item instanceof Map<?, ?> m)) continue;
            String key = trim(m.get("key"));
            if (key.isEmpty()) continue;
            Object valObj = m.get("value");
            if (valObj instanceof Map<?, ?> vm) {
                if (vm.containsKey("stringValue")) out.put(key, vm.get("stringValue"));
                else if (vm.containsKey("intValue")) out.put(key, vm.get("intValue"));
                else if (vm.containsKey("doubleValue")) out.put(key, vm.get("doubleValue"));
                else if (vm.containsKey("boolValue")) out.put(key, vm.get("boolValue"));
            } else if (valObj != null) {
                out.put(key, valObj);
            }
        }
        return out;
    }

    private Map<String, Object> mapEdgeRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("namespaceId", rs.getString("namespace_id"));
        m.put("sourceService", rs.getString("source_service"));
        m.put("targetService", rs.getString("target_service"));
        m.put("targetPlane", rs.getString("target_plane"));
        m.put("protocol", rs.getString("protocol"));
        m.put("callCount", rs.getLong("call_count"));
        m.put("errorCount", rs.getLong("error_count"));
        m.put("avgLatencyMs", round2(rs.getDouble("avg_latency_ms")));
        m.put("p95LatencyMs", round2(rs.getDouble("p95_latency_ms")));
        m.put("lastTraceId", rs.getString("last_trace_id"));
        Timestamp ts = rs.getTimestamp("last_seen_time");
        m.put("lastSeenTime", ts == null ? "" : ts.toLocalDateTime().format(ISO_LOCAL));
        return m;
    }

    private static LocalDateTime parseTime(Object raw) {
        if (raw == null || String.valueOf(raw).isBlank()) return null;
        try { return LocalDateTime.parse(String.valueOf(raw).trim().replace(" ", "T")); } catch (Exception e) { return null; }
    }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static int toInt(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        try { return v == null ? def : Integer.parseInt(String.valueOf(v).trim()); } catch (Exception e) { return def; }
    }
    private static long toLong(Object v, long def) {
        if (v instanceof Number n) return n.longValue();
        try { return v == null ? def : Long.parseLong(String.valueOf(v).trim()); } catch (Exception e) { return def; }
    }
    private static double toDouble(Object v, double def) {
        if (v instanceof Number n) return n.doubleValue();
        try { return v == null ? def : Double.parseDouble(String.valueOf(v).trim()); } catch (Exception e) { return def; }
    }
    private static String normNs(String ns) { return (ns == null || ns.isBlank()) ? "prod" : ns.trim(); }
    private static String trim(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
}
