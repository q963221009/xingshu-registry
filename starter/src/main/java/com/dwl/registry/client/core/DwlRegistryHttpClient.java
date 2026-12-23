package com.dwl.registry.client.core;

import com.dwl.registry.client.model.DwlRegistryModels;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 轻量 HTTP 数据面辅助客户端（用于冷启动 ConfigData 拉取、60s MD5 对账与服务列表兜底）。
 */
public class DwlRegistryHttpClient {

    private static final Logger log = LoggerFactory.getLogger(DwlRegistryHttpClient.class);

    private final List<String> baseUrls;
    private final String token;
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final java.util.concurrent.atomic.AtomicInteger rrCursor = new java.util.concurrent.atomic.AtomicInteger(0);

    public DwlRegistryHttpClient(String baseUrlCsv, String token, ObjectMapper mapper) {
        List<String> parsed = new ArrayList<>();
        String raw = (baseUrlCsv == null || baseUrlCsv.isBlank()) ? "http://localhost:9008" : baseUrlCsv;
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                trimmed = "http://" + trimmed;
            }
            parsed.add(trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed);
        }
        this.baseUrls = parsed.isEmpty() ? List.of("http://localhost:9008") : List.copyOf(parsed);
        this.token = token == null ? "" : token.trim();
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public List<String> getBaseUrls() {
        return baseUrls;
    }

    public DwlRegistryModels.ClientSnapshot fetchInstances(String ns, String group, String service) {
        try {
            String path = "/v1/data/instances?namespaceId=" + enc(ns)
                    + "&groupName=" + enc(group)
                    + "&serviceName=" + enc(service)
                    + "&healthyOnly=true";
            JsonNode data = getJsonData(path);
            if (data == null || data.isNull()) return null;
            return mapper.treeToValue(data, DwlRegistryModels.ClientSnapshot.class);
        } catch (Exception e) {
            return null;
        }
    }

    public List<String> fetchServiceNames(String ns, String group) {
        try {
            JsonNode data = getJsonData("/v1/data/services?namespaceId=" + enc(ns) + "&groupName=" + enc(group));
            if (data == null || !data.isArray()) return Collections.emptyList();
            List<String> out = new ArrayList<>();
            for (JsonNode n : data) {
                out.add(n.asString());
            }
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public DwlRegistryModels.ConfigPayload fetchConfig(String ns, String group, String dataId) {
        return fetchConfig(ns, group, dataId, null, null);
    }

    public DwlRegistryModels.ConfigPayload fetchConfig(String ns, String group, String dataId, String clientIp, String lane) {
        return fetchConfig(ns, group, dataId, clientIp, lane, null);
    }

    public DwlRegistryModels.ConfigPayload fetchConfig(String ns, String group, String dataId,
                                                       String clientIp, String lane, String serviceName) {
        try {
            StringBuilder path = new StringBuilder("/v1/data/configs?namespaceId=").append(enc(ns))
                    .append("&groupName=").append(enc(group))
                    .append("&dataId=").append(enc(dataId));
            if (clientIp != null && !clientIp.isBlank()) path.append("&clientIp=").append(enc(clientIp));
            if (lane != null && !lane.isBlank()) path.append("&lane=").append(enc(lane));
            if (serviceName != null && !serviceName.isBlank()) path.append("&serviceName=").append(enc(serviceName));
            JsonNode data = getJsonData(path.toString());
            if (data == null || data.isNull()) return null;
            return mapper.treeToValue(data, DwlRegistryModels.ConfigPayload.class);
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> evaluateFeatureFlag(String ns, String flagKey, String targetingKey, Map<String, Object> context) {
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("namespaceId", ns);
            body.put("flagKey", flagKey);
            body.put("targetingKey", targetingKey == null ? "anonymous" : targetingKey);
            body.put("context", context == null ? Map.of() : context);
            JsonNode root = postJson("/v1/data/flags/evaluate", mapper.writeValueAsString(body));
            if (root != null && root.path("code").asInt(0) == 200) {
                return mapper.treeToValue(root.path("data"), Map.class);
            }
        } catch (Exception ignored) {}
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> discoverAiAssets(String ns, String assetType, String capability, String tenantTag) {
        try {
            StringBuilder path = new StringBuilder("/v1/data/ai/discover?namespaceId=").append(enc(ns));
            if (assetType != null && !assetType.isBlank()) path.append("&assetType=").append(enc(assetType));
            if (capability != null && !capability.isBlank()) path.append("&capability=").append(enc(capability));
            if (tenantTag != null && !tenantTag.isBlank()) path.append("&tenantTag=").append(enc(tenantTag));
            JsonNode data = getJsonData(path.toString());
            if (data == null || !data.isArray()) return Collections.emptyList();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode n : data) out.add(mapper.treeToValue(n, Map.class));
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> fetchTrafficPolicies(String ns, String serviceName) {
        try {
            StringBuilder path = new StringBuilder("/v1/data/traffic/policies?namespaceId=").append(enc(ns));
            if (serviceName != null && !serviceName.isBlank()) path.append("&serviceName=").append(enc(serviceName));
            JsonNode data = getJsonData(path.toString());
            if (data == null || !data.isArray()) return Collections.emptyList();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode n : data) out.add(mapper.treeToValue(n, Map.class));
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public boolean publishConfig(String ns, String group, String dataId, String content, String contentType) {
        try {
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("namespaceId", ns);
            payload.put("groupName", group);
            payload.put("dataId", dataId);
            payload.put("content", content == null ? "" : content);
            payload.put("contentType", contentType == null ? "" : contentType);
            JsonNode root = postJson("/v1/data/configs/publish", mapper.writeValueAsString(payload));
            return root != null && root.path("code").asInt(0) == 200;
        } catch (Exception e) {
            return false;
        }
    }

    public List<Map<String, Object>> fetchFrontendManifest(String ns, String appType, String tenantCode) {
        try {
            StringBuilder path = new StringBuilder("/v1/data/frontend/manifest?namespaceId=").append(enc(ns));
            if (appType != null && !appType.isBlank()) path.append("&appType=").append(enc(appType));
            if (tenantCode != null && !tenantCode.isBlank()) path.append("&tenantCode=").append(enc(tenantCode));
            JsonNode data = getJsonData(path.toString());
            if (data == null || !data.isArray()) return Collections.emptyList();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode n : data) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = mapper.treeToValue(n, Map.class);
                out.add(m);
            }
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public List<Map<String, Object>> fetchClusterNodes() {
        try {
            JsonNode data = getJsonData("/v1/data/cluster/nodes");
            if (data == null || !data.isArray()) return Collections.emptyList();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode n : data) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = mapper.treeToValue(n, Map.class);
                out.add(m);
            }
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public List<Map<String, Object>> checkConfigMd5(List<Map<String, String>> items) {
        if (items == null || items.isEmpty()) return Collections.emptyList();
        try {
            JsonNode root = postJson("/v1/data/configs/check", mapper.writeValueAsString(items));
            if (root == null || root.path("code").asInt(0) != 200 || !root.path("data").isArray()) return Collections.emptyList();
            List<Map<String, Object>> diff = new ArrayList<>();
            for (JsonNode n : root.path("data")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = mapper.treeToValue(n, Map.class);
                diff.add(m);
            }
            return diff;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> evaluateAllFeatureFlags(String ns, String targetingKey, Map<String, Object> context) {
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("namespaceId", ns);
            body.put("targetingKey", targetingKey == null || targetingKey.isBlank() ? "anonymous" : targetingKey);
            body.put("context", context == null ? Map.of() : context);
            JsonNode root = postJson("/v1/data/flags/evaluate-all", mapper.writeValueAsString(body));
            if (root != null && root.path("code").asInt(0) == 200 && root.path("data").isObject()) {
                return mapper.treeToValue(root.path("data"), Map.class);
            }
        } catch (Exception ignored) {}
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> registerAiAsset(Map<String, Object> asset, boolean probeNow) {
        try {
            JsonNode root = postJson("/v1/data/ai/register?probeNow=" + probeNow, mapper.writeValueAsString(asset == null ? Map.of() : asset));
            if (root != null && root.path("code").asInt(0) == 200 && !root.path("data").isNull()) {
                return mapper.treeToValue(root.path("data"), Map.class);
            }
        } catch (Exception ignored) {}
        return Map.of();
    }

    public boolean ingestTraceEdges(String ns, List<Map<String, Object>> edges) {
        if (edges == null || edges.isEmpty()) return true;
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("namespaceId", ns);
            body.put("edges", edges);
            JsonNode root = postJson("/v1/data/telemetry/edges?namespaceId=" + enc(ns), mapper.writeValueAsString(body));
            return root != null && root.path("code").asInt(0) == 200;
        } catch (Exception ignored) {}
        return false;
    }

    private JsonNode getJsonData(String pathAndQuery) {
        int n = baseUrls.size();
        int start = Math.floorMod(rrCursor.getAndIncrement(), n);
        for (int i = 0; i < n; i++) {
            String base = baseUrls.get((start + i) % n);
            try {
                HttpRequest.Builder req = HttpRequest.newBuilder()
                        .uri(URI.create(base + pathAndQuery))
                        .timeout(Duration.ofSeconds(4))
                        .GET();
                if (!token.isBlank()) req.header("X-Registry-Token", token);
                HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                    log.warn("[DWL-REG-SDK][HTTP] GET {} 鉴权被拒绝 (HTTP {})，请核对 dwl.registry.token 配置", pathAndQuery, resp.statusCode());
                    return null;
                }
                if (resp.statusCode() != 200) continue;
                JsonNode root = mapper.readTree(resp.body());
                if (root.path("code").asInt(0) == 200) return root.path("data");
            } catch (Exception ignored) {
                // 故障转移至下一个节点
            }
        }
        return null;
    }

    private JsonNode postJson(String path, String body) {
        int n = baseUrls.size();
        int start = Math.floorMod(rrCursor.getAndIncrement(), n);
        for (int i = 0; i < n; i++) {
            String base = baseUrls.get((start + i) % n);
            try {
                HttpRequest.Builder req = HttpRequest.newBuilder()
                        .uri(URI.create(base + path))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
                if (!token.isBlank()) req.header("X-Registry-Token", token);
                HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                    log.warn("[DWL-REG-SDK][HTTP] POST {} 鉴权被拒绝 (HTTP {})，请核对 dwl.registry.token 配置", path, resp.statusCode());
                    return null;
                }
                if (resp.statusCode() == 200) return mapper.readTree(resp.body());
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String enc(String v) {
        return URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8);
    }
}
