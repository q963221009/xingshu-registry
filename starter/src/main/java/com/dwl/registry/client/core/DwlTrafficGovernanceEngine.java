package com.dwl.registry.client.core;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 星枢客户端实时泳道/流量路由策略引擎（预编译快照 + 按 priority 升序匹配 + 全量 fail-open）。
 */
public class DwlTrafficGovernanceEngine implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DwlTrafficGovernanceEngine.class);

    private record CompiledRouteRule(
            String serviceName,
            String policyCode,
            int priority,
            String targetLane,
            String headerName,
            String headerValue,
            int percentage
    ) {}

    private final DwlRegistryGrpcClient client;
    private final DwlRegistryClientProperties props;
    private final ObjectMapper mapper;
    private final AtomicBoolean started = new AtomicBoolean(false);

    private volatile List<CompiledRouteRule> compiledRules = List.of();
    private ScheduledExecutorService scheduler;

    public DwlTrafficGovernanceEngine(DwlRegistryGrpcClient client,
                                      DwlRegistryClientProperties props,
                                      ObjectMapper mapper) {
        this.client = client;
        this.props = props;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        if (props == null || !props.isTrafficPolicyEnabled()) {
            return;
        }
        long intervalMs = Math.max(5_000L, props.getPolicyRefreshIntervalMs());
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "dwl-registry-policy-sync");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleWithFixedDelay(this::refreshSafely, 2_000L, intervalMs, TimeUnit.MILLISECONDS);
    }

    public void refreshSafely() {
        if (client == null) return;
        if (props == null || props.isTrafficPolicyEnabled()) {
            try {
                List<Map<String, Object>> fetched = client.fetchTrafficPolicies("");
                if (fetched != null) {
                    updatePoliciesSnapshot(fetched);
                }
            } catch (Exception e) {
                log.debug("[DWL-REG-SDK][POLICY] 刷新流量策略失败（fail-open）: {}", e.getMessage());
            }
        }
    }

    /** O(1) 判断当前是否存在已启用的路由策略，便于过滤链快速跳过 */
    public boolean hasRouteRules() {
        return !compiledRules.isEmpty();
    }

    /** 预编译并按 priority 升序缓存策略快照（消除热路径重复 JSON 解析） */
    public void updatePoliciesSnapshot(List<Map<String, Object>> snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            this.compiledRules = List.of();
            return;
        }
        List<CompiledRouteRule> compiled = new ArrayList<>();
        for (Map<String, Object> p : snapshot) {
            if (p == null) continue;
            if (!boolVal(p.get("enabled"), true)) continue;
            String pType = strVal(p.get("policyType"));
            if (!"ROUTE".equalsIgnoreCase(pType)) continue;
            String pSvc = strVal(p.get("serviceName"));
            if (pSvc.isEmpty()) continue;
            String specRaw = strVal(p.get("specJson"));
            if (specRaw.isEmpty()) continue;
            try {
                JsonNode spec = mapper.readTree(specRaw);
                String targetLane = firstNonBlank(
                        spec.path("targetLane").asString(""),
                        spec.path("lane").asString("")
                );
                if (targetLane.isEmpty()) continue;
                String headerName = spec.path("headerName").asString("").trim();
                String headerValue = spec.path("headerValue").asString("").trim();
                int pct = spec.has("percentage") ? spec.path("percentage").asInt(0)
                        : (spec.has("weight") ? spec.path("weight").asInt(0) : 0);
                int priority = intVal(p.get("priority"), 100);
                compiled.add(new CompiledRouteRule(
                        pSvc,
                        strVal(p.get("policyCode")),
                        priority,
                        targetLane,
                        headerName,
                        headerValue,
                        pct
                ));
            } catch (Exception ignored) {
            }
        }
        compiled.sort(Comparator.comparingInt(CompiledRouteRule::priority));
        this.compiledRules = List.copyOf(compiled);
    }

    /**
     * 解析目标服务的有效染色泳道。
     */
    public String resolveEffectiveLane(String targetService, String explicitLane,
                                       Map<String, String> headers, String targetingKey) {
        if (explicitLane != null && !explicitLane.isBlank()) {
            return explicitLane.trim();
        }
        if (props != null && !props.isTrafficPolicyEnabled()) {
            return "";
        }
        String svc = targetService == null ? "" : targetService.trim();
        if (svc.isEmpty()) {
            return "";
        }
        for (CompiledRouteRule rule : this.compiledRules) {
            if (!rule.serviceName().equalsIgnoreCase(svc) && !"*".equals(rule.serviceName())) {
                continue;
            }
            if (!rule.headerName().isEmpty() && !rule.headerValue().isEmpty()) {
                String actual = lookupHeaderIgnoreCase(headers, rule.headerName());
                if (rule.headerValue().equalsIgnoreCase(actual)) {
                    return rule.targetLane();
                }
                continue;
            }
            if (rule.percentage() > 0) {
                if (rule.percentage() >= 100) {
                    return rule.targetLane();
                }
                String bucketKey = svc + ":" + rule.policyCode() + ":" + (targetingKey == null ? "" : targetingKey);
                int bucket = targetingKey != null && !targetingKey.isBlank()
                        ? deterministicBucket(bucketKey)
                        : ThreadLocalRandom.current().nextInt(100);
                if (bucket < rule.percentage()) {
                    return rule.targetLane();
                }
            }
        }
        return "";
    }

    private static String lookupHeaderIgnoreCase(Map<String, String> headers, String name) {
        if (headers == null || headers.isEmpty()) return "";
        String direct = headers.get(name);
        if (direct != null) return direct.trim();
        for (var e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue() == null ? "" : e.getValue().trim();
            }
        }
        return "";
    }

    private static int deterministicBucket(String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            int v = ((hash[0] & 0xFF) << 8) | (hash[1] & 0xFF);
            return v % 100;
        } catch (Exception e) {
            return ThreadLocalRandom.current().nextInt(100);
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return "";
    }

    private static String strVal(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static int intVal(Object o, int def) {
        if (o == null) return def;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static boolean boolVal(Object o, boolean def) {
        if (o == null) return def;
        if (o instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(o));
    }

    @Override
    public void close() {
        if (!started.compareAndSet(true, false)) return;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}
