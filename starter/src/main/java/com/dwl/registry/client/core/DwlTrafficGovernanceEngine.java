package com.dwl.registry.client.core;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 星枢客户端实时泳道/流量路由策略引擎（全量 fail-open）。
 */
public class DwlTrafficGovernanceEngine implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DwlTrafficGovernanceEngine.class);

    private final DwlRegistryGrpcClient client;
    private final DwlRegistryClientProperties props;
    private final ObjectMapper mapper;
    private final AtomicBoolean started = new AtomicBoolean(false);

    private volatile List<Map<String, Object>> policies = List.of();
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
                    this.policies = List.copyOf(fetched);
                }
            } catch (Exception e) {
                log.debug("[DWL-REG-SDK][POLICY] 刷新流量策略失败（fail-open）: {}", e.getMessage());
            }
        }
    }

    /** 便于单测直接注入策略快照 */
    public void updatePoliciesSnapshot(List<Map<String, Object>> snapshot) {
        this.policies = snapshot == null ? List.of() : List.copyOf(snapshot);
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
        List<Map<String, Object>> snapshot = this.policies;
        for (Map<String, Object> p : snapshot) {
            if (p == null) continue;
            if (!boolVal(p.get("enabled"), true)) continue;
            String pType = strVal(p.get("policyType"));
            if (!"ROUTE".equalsIgnoreCase(pType)) continue;
            String pSvc = strVal(p.get("serviceName"));
            if (!pSvc.equalsIgnoreCase(svc) && !"*".equals(pSvc)) continue;

            String specRaw = strVal(p.get("specJson"));
            if (specRaw.isEmpty()) continue;
            try {
                JsonNode spec = mapper.readTree(specRaw);
                String targetLane = firstNonBlank(
                        spec.path("targetLane").asString(""),
                        spec.path("lane").asString("")
                );
                if (targetLane.isEmpty()) continue;

                // 1) 请求头精确匹配
                String headerName = spec.path("headerName").asString("").trim();
                String headerValue = spec.path("headerValue").asString("").trim();
                if (!headerName.isEmpty() && !headerValue.isEmpty()) {
                    String actual = lookupHeaderIgnoreCase(headers, headerName);
                    if (!headerValue.equalsIgnoreCase(actual)) {
                        continue;
                    }
                    return targetLane;
                }

                // 2) 确定性比例灰度（weight / percentage）
                int pct = spec.has("percentage") ? spec.path("percentage").asInt(0)
                        : (spec.has("weight") ? spec.path("weight").asInt(0) : 0);
                if (pct > 0) {
                    if (pct >= 100) return targetLane;
                    String bucketKey = svc + ":" + strVal(p.get("policyCode")) + ":" + (targetingKey == null ? "" : targetingKey);
                    int bucket = targetingKey != null && !targetingKey.isBlank()
                            ? deterministicBucket(bucketKey)
                            : ThreadLocalRandom.current().nextInt(100);
                    if (bucket < pct) {
                        return targetLane;
                    }
                }
            } catch (Exception ignored) {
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
