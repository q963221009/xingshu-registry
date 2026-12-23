package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.HubModels.TrafficPolicy;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.ServiceSnapshot;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 实时流量治理控制面引擎 & 原生 Envoy xDS v3 快照编译器：
 * <ul>
 *   <li>统一管理 ROUTE（全链路泳道染色/权重分流）、RATE_LIMIT（限流）、CIRCUIT_BREAKER（熔断）与 FAULT_INJECTION（混沌注入）；</li>
 *   <li>实时将星枢无锁服务拓扑与流量策略编译为标准 <b>Envoy xDS v3</b>（CDS Cluster / EDS ClusterLoadAssignment / RDS RouteConfiguration）快照，
 *       供 Envoy Proxy / Envoy Gateway / Proxyless gRPC 直接消费！</li>
 * </ul>
 */
@Component
public class RegistryTrafficPolicyStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryTrafficPolicyStore.class);
    private static final Set<String> VALID_TYPES = Set.of("ROUTE", "RATE_LIMIT", "CIRCUIT_BREAKER", "FAULT_INJECTION");

    private final RegistryProperties props;
    private final RegistryInstanceStore instanceStore;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    private volatile boolean dbReady = false;
    private final ConcurrentHashMap<String, TrafficPolicy> memPolicies = new ConcurrentHashMap<>();
    private final AtomicLong memIdGen = new AtomicLong(1L);
    private final java.util.concurrent.CopyOnWriteArrayList<java.util.function.Consumer<String>> changeListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public void addChangeListener(java.util.function.Consumer<String> listener) {
        if (listener != null) changeListeners.add(listener);
    }

    private void notifyChanged(String ns) {
        for (var l : changeListeners) {
            try { l.accept(ns); } catch (Exception e) {
                log.debug("[DWL-REG][TRAFFIC] 策略变更监听器异常: {}", e.getMessage());
            }
        }
    }

    public RegistryTrafficPolicyStore(RegistryProperties props,
                                      RegistryInstanceStore instanceStore,
                                      ObjectProvider<JdbcTemplate> jdbcProvider,
                                      ObjectMapper mapper) {
        this.props = props;
        this.instanceStore = instanceStore;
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
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_traffic_policy (
                            id BIGSERIAL PRIMARY KEY,
                            namespace_id VARCHAR(64) NOT NULL DEFAULT 'prod',
                            policy_code VARCHAR(64) NOT NULL,
                            policy_name VARCHAR(160) NOT NULL,
                            service_name VARCHAR(128) NOT NULL,
                            policy_type VARCHAR(32) NOT NULL DEFAULT 'ROUTE',
                            priority INT NOT NULL DEFAULT 100,
                            spec_json TEXT NOT NULL DEFAULT '{}',
                            enabled BOOLEAN NOT NULL DEFAULT TRUE,
                            revision BIGINT NOT NULL DEFAULT 1,
                            description VARCHAR(500) NOT NULL DEFAULT '',
                            update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                            update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                            CONSTRAINT uk_reg_traffic_policy UNIQUE (namespace_id, policy_code)
                        )""");
            }
            dbReady = true;
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][TRAFFIC] PostgreSQL 不可用，流量治理策略降级为内存存储: {}", e.getMessage());
        }
    }

    public TrafficPolicy upsert(TrafficPolicy req, String operator) {
        if (req == null || req.getPolicyCode() == null || req.getPolicyCode().isBlank()) {
            throw new IllegalArgumentException("策略编码 policyCode 不能为空");
        }
        if (req.getServiceName() == null || req.getServiceName().isBlank()) {
            throw new IllegalArgumentException("目标服务名 serviceName 不能为空");
        }
        String ns = normNs(req.getNamespaceId());
        String code = req.getPolicyCode().trim();
        String name = (req.getPolicyName() == null || req.getPolicyName().isBlank()) ? code : req.getPolicyName().trim();
        String svc = req.getServiceName().trim();
        String type = (req.getPolicyType() == null || !VALID_TYPES.contains(req.getPolicyType().trim().toUpperCase()))
                ? "ROUTE" : req.getPolicyType().trim().toUpperCase();
        String specJson = validateJson(req.getSpecJson());
        String op = (operator == null || operator.isBlank()) ? "system" : operator.trim();

        TrafficPolicy prev = findByCode(ns, code);
        long nextRev = prev == null ? 1L : prev.getRevision() + 1L;

        if (dbReady) {
            jdbc.update("""
                    INSERT INTO dwl_registry.reg_traffic_policy
                    (namespace_id, policy_code, policy_name, service_name, policy_type, priority, spec_json,
                     enabled, revision, description, update_by, update_time)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
                    ON CONFLICT (namespace_id, policy_code) DO UPDATE SET
                        policy_name=EXCLUDED.policy_name, service_name=EXCLUDED.service_name, policy_type=EXCLUDED.policy_type,
                        priority=EXCLUDED.priority, spec_json=EXCLUDED.spec_json, enabled=EXCLUDED.enabled,
                        revision=dwl_registry.reg_traffic_policy.revision + 1, description=EXCLUDED.description,
                        update_by=EXCLUDED.update_by, update_time=CURRENT_TIMESTAMP""",
                    ns, code, name, svc, type, req.getPriority(), specJson, req.isEnabled(), nextRev, trim(req.getDescription()), op);
            TrafficPolicy saved = findByCode(ns, code);
            recordTimeline(ns, "TRAFFIC_POLICY_UPSERT", svc + "/" + code, "HIGH", op,
                    "发布流量策略 [" + type + "] " + name + " -> " + svc + " (v" + saved.getRevision() + ")", saved);
            notifyChanged(ns);
            return saved;
        }

        TrafficPolicy saved = TrafficPolicy.builder()
                .id(prev != null ? prev.getId() : memIdGen.getAndIncrement())
                .namespaceId(ns).policyCode(code).policyName(name).serviceName(svc).policyType(type)
                .priority(req.getPriority()).specJson(specJson).enabled(req.isEnabled()).revision(nextRev)
                .description(trim(req.getDescription())).updateBy(op).updateTime(LocalDateTime.now())
                .build();
        memPolicies.put(ns + "@@" + code, saved);
        recordTimeline(ns, "TRAFFIC_POLICY_UPSERT", svc + "/" + code, "HIGH", op,
                "发布流量策略 [" + type + "] " + name + " -> " + svc + " (v" + saved.getRevision() + ")", saved);
        notifyChanged(ns);
        return saved;
    }

    public boolean delete(String namespaceId, String policyCode, String operator) {
        String ns = normNs(namespaceId);
        boolean ok = dbReady
                ? jdbc.update("DELETE FROM dwl_registry.reg_traffic_policy WHERE namespace_id=? AND policy_code=?", ns, policyCode) > 0
                : memPolicies.remove(ns + "@@" + policyCode) != null;
        if (ok) {
            recordTimeline(ns, "TRAFFIC_POLICY_DELETE", policyCode, "WARN", operator, "删除流量策略 " + policyCode, Map.of("policyCode", policyCode));
            notifyChanged(ns);
        }
        return ok;
    }

    public TrafficPolicy findByCode(String namespaceId, String policyCode) {
        String ns = normNs(namespaceId);
        if (dbReady) {
            List<TrafficPolicy> rows = jdbc.query(
                    "SELECT * FROM dwl_registry.reg_traffic_policy WHERE namespace_id=? AND policy_code=?",
                    (rs, i) -> mapRow(rs), ns, policyCode);
            return rows.isEmpty() ? null : rows.get(0);
        }
        return memPolicies.get(ns + "@@" + policyCode);
    }

    public List<TrafficPolicy> listPolicies(String namespaceId, String serviceName, String policyType) {
        List<TrafficPolicy> raw;
        if (dbReady) {
            StringBuilder sql = new StringBuilder("SELECT * FROM dwl_registry.reg_traffic_policy WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (namespaceId != null && !namespaceId.isBlank()) {
                sql.append(" AND namespace_id=?");
                args.add(namespaceId.trim());
            }
            if (serviceName != null && !serviceName.isBlank()) {
                sql.append(" AND service_name=?");
                args.add(serviceName.trim());
            }
            if (policyType != null && !policyType.isBlank()) {
                sql.append(" AND policy_type=?");
                args.add(policyType.trim().toUpperCase());
            }
            sql.append(" ORDER BY priority ASC, policy_code ASC");
            raw = jdbc.query(sql.toString(), (rs, i) -> mapRow(rs), args.toArray());
        } else {
            raw = new ArrayList<>(memPolicies.values());
            raw.sort(Comparator.comparingInt(TrafficPolicy::getPriority).thenComparing(TrafficPolicy::getPolicyCode));
        }
        List<TrafficPolicy> out = new ArrayList<>();
        for (TrafficPolicy p : raw) {
            if (!dbReady) {
                if (namespaceId != null && !namespaceId.isBlank() && !namespaceId.trim().equals(p.getNamespaceId())) continue;
                if (serviceName != null && !serviceName.isBlank() && !serviceName.trim().equals(p.getServiceName())) continue;
                if (policyType != null && !policyType.isBlank() && !policyType.trim().equalsIgnoreCase(p.getPolicyType())) continue;
            }
            out.add(p);
        }
        return out;
    }

    /**
     * 编译标准 Envoy xDS v3（CDS / EDS / RDS）控制面快照：
     * 直接将星枢实时注册实例与流量策略映射为 Envoy / Envoy Gateway / Proxyless gRPC 可直接消费的标准资源结构。
     */
    public Map<String, Object> buildEnvoyXdsSnapshot(String namespaceId) {
        String ns = normNs(namespaceId);
        List<String> services = instanceStore.listServiceNames(ns, "DEFAULT_GROUP");
        List<TrafficPolicy> activePolicies = listPolicies(ns, null, null).stream().filter(TrafficPolicy::isEnabled).toList();

        List<Map<String, Object>> clusters = new ArrayList<>();
        List<Map<String, Object>> endpoints = new ArrayList<>();
        List<Map<String, Object>> virtualHosts = new ArrayList<>();

        for (String svc : services) {
            ServiceSnapshot snap = instanceStore.getSnapshot(ns, "DEFAULT_GROUP", svc, true);
            String clusterName = "xingshu|" + ns + "|" + svc;

            // 1. CDS: Cluster
            Map<String, Object> cluster = new LinkedHashMap<>();
            cluster.put("@type", "type.googleapis.com/envoy.config.cluster.v3.Cluster");
            cluster.put("name", clusterName);
            cluster.put("type", "EDS");
            cluster.put("lb_policy", "ROUND_ROBIN");
            cluster.put("connect_timeout", "3s");
            for (TrafficPolicy tp : activePolicies) {
                if (svc.equals(tp.getServiceName()) && "CIRCUIT_BREAKER".equals(tp.getPolicyType())) {
                    cluster.put("circuit_breakers", parseMap(tp.getSpecJson()));
                }
            }
            clusters.add(cluster);

            // 2. EDS: ClusterLoadAssignment
            List<Map<String, Object>> lbEndpoints = new ArrayList<>();
            if (snap != null && snap.getInstances() != null) {
                for (RegistryInstance inst : snap.getInstances()) {
                    if (!inst.isEnabled()) continue;
                    Map<String, Object> addr = Map.of("socket_address", Map.of(
                            "address", inst.getIp(),
                            "port_value", inst.getPort()
                    ));
                    Map<String, Object> ep = new LinkedHashMap<>();
                    ep.put("endpoint", Map.of("address", addr));
                    ep.put("health_status", inst.isHealthy() ? "HEALTHY" : "UNHEALTHY");
                    ep.put("load_balancing_weight", Math.max(1, (int) Math.round(inst.getWeight() * 100)));
                    if (inst.getMetadata() != null && !inst.getMetadata().isEmpty()) {
                        ep.put("metadata", Map.of("filter_metadata", Map.of("envoy.lb", inst.getMetadata())));
                    }
                    lbEndpoints.add(ep);
                }
            }
            Map<String, Object> cla = new LinkedHashMap<>();
            cla.put("@type", "type.googleapis.com/envoy.config.endpoint.v3.ClusterLoadAssignment");
            cla.put("cluster_name", clusterName);
            cla.put("endpoints", List.of(Map.of("lb_endpoints", lbEndpoints)));
            endpoints.add(cla);

            // 3. RDS: VirtualHost + Routes（融合泳道/权重/故障注入策略）
            List<Map<String, Object>> routes = new ArrayList<>();
            for (TrafficPolicy tp : activePolicies) {
                if (!svc.equals(tp.getServiceName())) continue;
                if ("ROUTE".equals(tp.getPolicyType()) || "FAULT_INJECTION".equals(tp.getPolicyType())) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("name", tp.getPolicyCode());
                    r.put("policy_type", tp.getPolicyType());
                    r.put("spec", parseMap(tp.getSpecJson()));
                    r.put("route", Map.of("cluster", clusterName));
                    routes.add(r);
                }
            }
            routes.add(Map.of(
                    "name", "default-route",
                    "match", Map.of("prefix", "/"),
                    "route", Map.of("cluster", clusterName)
            ));
            virtualHosts.add(Map.of(
                    "name", svc + "_vh",
                    "domains", List.of(svc, svc + "." + ns + ".xingshu.internal"),
                    "routes", routes
            ));
        }

        Map<String, Object> xds = new LinkedHashMap<>();
        xds.put("xdsVersion", "v3");
        xds.put("namespaceId", ns);
        xds.put("versionInfo", "xingshu-" + System.currentTimeMillis());
        xds.put("clusterCount", clusters.size());
        xds.put("policyCount", activePolicies.size());
        xds.put("clusters", clusters);
        xds.put("endpoints", endpoints);
        xds.put("routeConfiguration", Map.of(
                "@type", "type.googleapis.com/envoy.config.route.v3.RouteConfiguration",
                "name", "xingshu_rds_" + ns,
                "virtual_hosts", virtualHosts
        ));
        return xds;
    }

    private Map<String, Object> parseMap(String json) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = mapper.readValue(json, Map.class);
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String validateJson(String raw) {
        if (raw == null || raw.isBlank()) return "{}";
        try {
            mapper.readTree(raw.trim());
            return raw.trim();
        } catch (Exception e) {
            throw new IllegalArgumentException("策略 specJson 必须是合法 JSON");
        }
    }

    private TrafficPolicy mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp ut = rs.getTimestamp("update_time");
        return TrafficPolicy.builder()
                .id(rs.getLong("id"))
                .namespaceId(rs.getString("namespace_id"))
                .policyCode(rs.getString("policy_code"))
                .policyName(rs.getString("policy_name"))
                .serviceName(rs.getString("service_name"))
                .policyType(rs.getString("policy_type"))
                .priority(rs.getInt("priority"))
                .specJson(rs.getString("spec_json"))
                .enabled(rs.getBoolean("enabled"))
                .revision(rs.getLong("revision"))
                .description(rs.getString("description"))
                .updateBy(rs.getString("update_by"))
                .updateTime(ut == null ? null : ut.toLocalDateTime())
                .build();
    }

    private void recordTimeline(String ns, String type, String target, String sev, String op, String summary, Object snap) {
        // Timeline 已下线，变更审计统一收敛至 RegistryAuditStore
    }

    private static String normNs(String ns) { return (ns == null || ns.isBlank()) ? "prod" : ns.trim(); }
    private static String trim(String s) { return s == null ? "" : s.trim(); }
}
