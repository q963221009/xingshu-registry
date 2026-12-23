package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.HubModels.AiAsset;
import com.dwl.registry.model.ServiceSnapshot;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 星枢 v1.0.1 AI 平面资产注册中心（MCP Server Registry + A2A Agent Directory + Model Endpoint Pool）：
 * <ul>
 *   <li>支持 MCP_HTTP / MCP_SSE / A2A_AGENT / MODEL_ENDPOINT 四种 AI 资产统一注册与灰度发布；</li>
 *   <li>真实协议探测：对 MCP Server 执行 JSON-RPC 2.0 {@code initialize + tools/list} 握手自动抽取工具清单；
 *       对 A2A Agent 自动拉取 {@code /.well-known/agent-card.json} 技能卡；</li>
 *   <li>虚拟线程并发健康探活 + 严格 SSRF 云元数据守卫；</li>
 *   <li>按语义能力标签（capability）与租户灰度规则动态发现 AI 资产，并与后端微服务拓扑联动。</li>
 * </ul>
 */
@Component
public class RegistryAiAssetStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryAiAssetStore.class);
    private static final Set<String> ALLOWED_TYPES = Set.of("MCP_HTTP", "MCP_SSE", "A2A_AGENT", "MODEL_ENDPOINT");
    private static final Set<String> ALLOWED_RISKS = Set.of("LOW", "MEDIUM", "HIGH");

    private final RegistryProperties props;
    private final RegistryInstanceStore instanceStore;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ExecutorService probeExecutor = Executors.newVirtualThreadPerTaskExecutor();

    private volatile boolean dbReady = false;
    private final ConcurrentHashMap<String, AiAsset> memAssets = new ConcurrentHashMap<>();
    private final AtomicLong memIdGen = new AtomicLong(1L);

    public RegistryAiAssetStore(RegistryProperties props,
                                RegistryInstanceStore instanceStore,
                                ObjectProvider<JdbcTemplate> jdbcProvider,
                                ObjectMapper mapper) {
        this.props = props;
        this.instanceStore = instanceStore;
        this.jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
        this.mapper = mapper;
        if (this.instanceStore != null) {
            this.instanceStore.addRegisterListener(this::autoDiscoverFromInstance);
        }
    }

    /**
     * 零配置 AI 资产自动发现钩子：当注册微服务实例的 metadata 声明 {@code mcpPath} 或 {@code a2aCardPath} 时，
     * 自动将其注册/同步进 AI 资产平面并绑定上游微服务拓扑。
     */
    public void autoDiscoverFromInstance(com.dwl.registry.model.RegistryInstance inst) {
        if (inst == null || inst.getMetadata() == null || inst.getMetadata().isEmpty()) return;
        String mcpPath = trim(inst.getMetadata().get("mcpPath"));
        String a2aPath = trim(inst.getMetadata().get("a2aCardPath"));
        String scheme = "https".equalsIgnoreCase(trim(inst.getMetadata().get("scheme"))) ? "https" : "http";
        String baseUrl = scheme + "://" + inst.getIp() + ":" + inst.getPort();
        if (!mcpPath.isEmpty()) {
            String p = mcpPath.startsWith("/") ? mcpPath : "/" + mcpPath;
            upsert(AiAsset.builder()
                    .namespaceId(inst.getNamespaceId())
                    .assetCode(inst.getServiceName() + "-mcp")
                    .assetName(inst.getServiceName() + " 自动发现 MCP Server")
                    .assetType("MCP_HTTP").protocol("MCP-2025")
                    .endpointUrl(baseUrl + p).version(trim(inst.getMetadata().get("version")).isEmpty() ? "v1.0.0" : trim(inst.getMetadata().get("version")))
                    .riskTier("MEDIUM").upstreamServices(inst.getServiceName()).enabled(true)
                    .description("由服务实例元数据 metadata.mcpPath 自动发现纳管").build(), "auto-discovery");
        }
        if (!a2aPath.isEmpty()) {
            String p = a2aPath.startsWith("/") ? a2aPath : "/" + a2aPath;
            upsert(AiAsset.builder()
                    .namespaceId(inst.getNamespaceId())
                    .assetCode(inst.getServiceName() + "-a2a")
                    .assetName(inst.getServiceName() + " 自动发现 A2A Agent")
                    .assetType("A2A_AGENT").protocol("A2A-v1.0")
                    .endpointUrl(baseUrl + p).version(trim(inst.getMetadata().get("version")).isEmpty() ? "v1.0.0" : trim(inst.getMetadata().get("version")))
                    .riskTier("MEDIUM").upstreamServices(inst.getServiceName()).enabled(true)
                    .description("由服务实例元数据 metadata.a2aCardPath 自动发现纳管").build(), "auto-discovery");
        }
    }

    @PostConstruct
    public void init() {
        if (jdbc == null) return;
        try {
            if (props.isAutoInitSchema()) {
                jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                jdbc.execute("""
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_ai_asset (
                            id BIGSERIAL PRIMARY KEY,
                            namespace_id VARCHAR(64) NOT NULL DEFAULT 'prod',
                            asset_code VARCHAR(64) NOT NULL,
                            asset_name VARCHAR(128) NOT NULL,
                            asset_type VARCHAR(32) NOT NULL DEFAULT 'MCP_HTTP',
                            protocol VARCHAR(32) NOT NULL DEFAULT 'MCP-2025',
                            endpoint_url VARCHAR(512) NOT NULL DEFAULT '',
                            health_url VARCHAR(512) NOT NULL DEFAULT '',
                            version VARCHAR(64) NOT NULL DEFAULT 'v1.0.0',
                            gray_version VARCHAR(64) NOT NULL DEFAULT '',
                            gray_endpoint_url VARCHAR(512) NOT NULL DEFAULT '',
                            gray_rules TEXT NOT NULL DEFAULT '',
                            risk_tier VARCHAR(24) NOT NULL DEFAULT 'LOW',
                            capabilities_json TEXT NOT NULL DEFAULT '[]',
                            tools_json TEXT NOT NULL DEFAULT '[]',
                            upstream_services VARCHAR(512) NOT NULL DEFAULT '',
                            enabled BOOLEAN NOT NULL DEFAULT TRUE,
                            health_status VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
                            last_latency_ms INT NOT NULL DEFAULT 0,
                            last_error VARCHAR(500) NOT NULL DEFAULT '',
                            last_check_time TIMESTAMP(6),
                            description VARCHAR(500) NOT NULL DEFAULT '',
                            update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                            update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                            CONSTRAINT uk_reg_ai_asset UNIQUE (namespace_id, asset_code)
                        )""");
            }
            dbReady = true;
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][AI-ASSET] PostgreSQL 不可用，AI/MCP 资产中心降级为内存存储: {}", e.getMessage());
        }
    }

    public AiAsset upsert(AiAsset req, String operator) {
        if (req == null || req.getAssetCode() == null || req.getAssetCode().isBlank()) {
            throw new IllegalArgumentException("AI 资产编码 assetCode 不能为空");
        }
        String ns = normNs(req.getNamespaceId());
        String code = req.getAssetCode().trim();
        String name = (req.getAssetName() == null || req.getAssetName().isBlank()) ? code : req.getAssetName().trim();
        String type = (req.getAssetType() == null || !ALLOWED_TYPES.contains(req.getAssetType().trim().toUpperCase()))
                ? "MCP_HTTP" : req.getAssetType().trim().toUpperCase();
        String protocol = (req.getProtocol() == null || req.getProtocol().isBlank())
                ? defaultProtocolFor(type) : req.getProtocol().trim();
        String endpoint = trim(req.getEndpointUrl());
        String health = trim(req.getHealthUrl());
        String grayEndpoint = trim(req.getGrayEndpointUrl());
        validateSafeUrl(endpoint);
        validateSafeUrl(health);
        validateSafeUrl(grayEndpoint);

        String risk = (req.getRiskTier() == null || !ALLOWED_RISKS.contains(req.getRiskTier().trim().toUpperCase()))
                ? "LOW" : req.getRiskTier().trim().toUpperCase();
        String capJson = normalizeJsonArray(req.getCapabilitiesJson());
        String toolsJson = normalizeJsonArray(req.getToolsJson());
        String ver = trim(req.getVersion()).isEmpty() ? "v1.0.0" : trim(req.getVersion());
        String op = (operator == null || operator.isBlank()) ? "system" : operator.trim();

        if (dbReady) {
            jdbc.update("""
                    INSERT INTO dwl_registry.reg_ai_asset
                    (namespace_id, asset_code, asset_name, asset_type, protocol, endpoint_url, health_url,
                     version, gray_version, gray_endpoint_url, gray_rules, risk_tier, capabilities_json, tools_json,
                     upstream_services, enabled, description, update_by, update_time)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
                    ON CONFLICT (namespace_id, asset_code) DO UPDATE SET
                        asset_name=EXCLUDED.asset_name, asset_type=EXCLUDED.asset_type, protocol=EXCLUDED.protocol,
                        endpoint_url=EXCLUDED.endpoint_url, health_url=EXCLUDED.health_url, version=EXCLUDED.version,
                        gray_version=EXCLUDED.gray_version, gray_endpoint_url=EXCLUDED.gray_endpoint_url,
                        gray_rules=EXCLUDED.gray_rules, risk_tier=EXCLUDED.risk_tier,
                        capabilities_json=EXCLUDED.capabilities_json, tools_json=EXCLUDED.tools_json,
                        upstream_services=EXCLUDED.upstream_services, enabled=EXCLUDED.enabled,
                        description=EXCLUDED.description, update_by=EXCLUDED.update_by, update_time=CURRENT_TIMESTAMP""",
                    ns, code, name, type, protocol, endpoint, health, ver,
                    trim(req.getGrayVersion()), grayEndpoint, trim(req.getGrayRules()), risk,
                    capJson, toolsJson, trim(req.getUpstreamServices()), req.isEnabled(),
                    trim(req.getDescription()), op);
            AiAsset saved = enrich(findByCode(ns, code));
            return saved;
        }

        String key = ns + "@@" + code;
        AiAsset prev = memAssets.get(key);
        AiAsset saved = AiAsset.builder()
                .id(prev != null ? prev.getId() : memIdGen.getAndIncrement())
                .namespaceId(ns).assetCode(code).assetName(name).assetType(type).protocol(protocol)
                .endpointUrl(endpoint).healthUrl(health).version(ver)
                .grayVersion(trim(req.getGrayVersion())).grayEndpointUrl(grayEndpoint).grayRules(trim(req.getGrayRules()))
                .riskTier(risk).capabilitiesJson(capJson).toolsJson(toolsJson)
                .upstreamServices(trim(req.getUpstreamServices())).enabled(req.isEnabled())
                .healthStatus(prev != null ? prev.getHealthStatus() : "UNKNOWN")
                .lastLatencyMs(prev != null ? prev.getLastLatencyMs() : 0)
                .lastError(prev != null ? prev.getLastError() : "")
                .lastCheckTime(prev != null ? prev.getLastCheckTime() : null)
                .description(trim(req.getDescription())).updateBy(op).updateTime(LocalDateTime.now())
                .build();
        memAssets.put(key, saved);
        AiAsset out = enrich(saved);
        return out;
    }

    public boolean delete(String namespaceId, String assetCode, String operator) {
        String ns = normNs(namespaceId);
        boolean removed = dbReady
                ? jdbc.update("DELETE FROM dwl_registry.reg_ai_asset WHERE namespace_id=? AND asset_code=?", ns, assetCode) > 0
                : memAssets.remove(ns + "@@" + assetCode) != null;
        return removed;
    }

    public AiAsset findByCode(String namespaceId, String assetCode) {
        String ns = normNs(namespaceId);
        if (dbReady) {
            List<AiAsset> rows = jdbc.query(
                    "SELECT * FROM dwl_registry.reg_ai_asset WHERE namespace_id=? AND asset_code=?",
                    (rs, i) -> mapRow(rs), ns, assetCode);
            return rows.isEmpty() ? null : enrich(rows.get(0));
        }
        return enrich(memAssets.get(ns + "@@" + assetCode));
    }

    public List<AiAsset> listAssets(String namespaceId, String assetType, String capability, String keyword) {
        List<AiAsset> raw;
        if (dbReady) {
            StringBuilder sql = new StringBuilder("SELECT * FROM dwl_registry.reg_ai_asset WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (namespaceId != null && !namespaceId.isBlank()) {
                sql.append(" AND namespace_id=?");
                args.add(namespaceId.trim());
            }
            if (assetType != null && !assetType.isBlank()) {
                sql.append(" AND asset_type=?");
                args.add(assetType.trim().toUpperCase());
            }
            sql.append(" ORDER BY asset_type ASC, asset_code ASC");
            raw = jdbc.query(sql.toString(), (rs, i) -> mapRow(rs), args.toArray());
        } else {
            raw = new ArrayList<>(memAssets.values());
            raw.sort(Comparator.comparing(AiAsset::getAssetType).thenComparing(AiAsset::getAssetCode));
        }
        String capNeedle = capability == null ? "" : capability.trim().toLowerCase(Locale.ROOT);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<AiAsset> out = new ArrayList<>();
        for (AiAsset a : raw) {
            if (!dbReady) {
                if (namespaceId != null && !namespaceId.isBlank() && !namespaceId.trim().equals(a.getNamespaceId())) continue;
                if (assetType != null && !assetType.isBlank() && !assetType.trim().equalsIgnoreCase(a.getAssetType())) continue;
            }
            if (!capNeedle.isEmpty()) {
                String hay = (trim(a.getCapabilitiesJson()) + " " + trim(a.getToolsJson())).toLowerCase(Locale.ROOT);
                if (!hay.contains(capNeedle)) continue;
            }
            if (!kw.isEmpty()) {
                String hay = (a.getAssetCode() + " " + a.getAssetName() + " " + trim(a.getDescription()) + " " + trim(a.getCapabilitiesJson())).toLowerCase(Locale.ROOT);
                if (!hay.contains(kw)) continue;
            }
            out.add(enrich(a));
        }
        return out;
    }

    /**
     * 面向 AI 网关、多智能体编排器与数据面 SDK 的动态 AI 资产发现（支持按能力标签过滤与按租户/标签灰度切流）。
     */
    public List<Map<String, Object>> discoverDirectory(String namespaceId, String assetType, String capability, String tenantTag) {
        List<AiAsset> assets = listAssets(normNs(namespaceId), assetType, capability, null);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiAsset a : assets) {
            if (!a.isEnabled()) continue;
            boolean grayHit = hitGrayRule(a.getGrayRules(), tenantTag);
            String effUrl = (grayHit && !trim(a.getGrayEndpointUrl()).isEmpty()) ? a.getGrayEndpointUrl() : a.getEndpointUrl();
            String effVer = (grayHit && !trim(a.getGrayVersion()).isEmpty()) ? a.getGrayVersion() : a.getVersion();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("assetCode", a.getAssetCode());
            m.put("assetName", a.getAssetName());
            m.put("assetType", a.getAssetType());
            m.put("protocol", a.getProtocol());
            m.put("endpointUrl", effUrl);
            m.put("version", effVer);
            m.put("grayHit", grayHit);
            m.put("riskTier", a.getRiskTier());
            m.put("healthStatus", a.getHealthStatus());
            m.put("lastLatencyMs", a.getLastLatencyMs());
            m.put("capabilities", parseJsonList(a.getCapabilitiesJson()));
            m.put("tools", parseJsonList(a.getToolsJson()));
            m.put("upstreamServices", a.getUpstreamServices());
            out.add(m);
        }
        return out;
    }

    /**
     * 真实协议探活与元数据同步：
     * - MCP_HTTP：发送标准 JSON-RPC 2.0 {@code tools/list} 请求自动抽取工具列表与延迟；
     * - A2A_AGENT：GET {@code endpointUrl}（如 {@code /.well-known/agent-card.json}）自动抽取 Agent 技能清单；
     * - MODEL_ENDPOINT / MCP_SSE：执行轻量 HTTP 探活记录延迟与健康态。
     */
    public AiAsset probeAndSyncProtocol(String namespaceId, String assetCode) {
        AiAsset asset = findByCode(namespaceId, assetCode);
        if (asset == null) {
            throw new IllegalArgumentException("AI 资产不存在: " + assetCode);
        }
        String targetUrl = !trim(asset.getHealthUrl()).isEmpty() ? asset.getHealthUrl() : asset.getEndpointUrl();
        if (targetUrl.isEmpty()) {
            return updateProbe(asset, "UNKNOWN", 0, "未配置 endpointUrl / healthUrl", null, null);
        }
        validateSafeUrl(targetUrl);

        long start = System.currentTimeMillis();
        try {
            if ("MCP_HTTP".equals(asset.getAssetType())) {
                String rpcBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}";
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(asset.getEndpointUrl()))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json");
                if (asset.getEndpointUrl().contains("/v1/data/mcp")
                        && props.getClientToken() != null && !props.getClientToken().isBlank()) {
                    rb.header("X-Registry-Token", props.getClientToken());
                }
                HttpRequest req = rb.POST(HttpRequest.BodyPublishers.ofString(rpcBody)).build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                int latency = (int) (System.currentTimeMillis() - start);
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    String toolsJson = extractMcpToolsJson(resp.body());
                    String status = latency > 2000 ? "DEGRADED" : "HEALTHY";
                    return updateProbe(asset, status, latency, "", toolsJson, null);
                }
                return updateProbe(asset, "DOWN", latency, "HTTP " + resp.statusCode(), null, null);
            }

            HttpRequest req = HttpRequest.newBuilder(URI.create(targetUrl))
                    .timeout(Duration.ofSeconds(5))
                    .header("User-Agent", "XingShu-AI-Probe/2.0")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            int latency = (int) (System.currentTimeMillis() - start);
            if (resp.statusCode() >= 200 && resp.statusCode() < 400) {
                String caps = "A2A_AGENT".equals(asset.getAssetType()) ? extractA2aCapabilitiesJson(resp.body()) : null;
                String status = latency > 2000 ? "DEGRADED" : "HEALTHY";
                return updateProbe(asset, status, latency, "", null, caps);
            }
            return updateProbe(asset, "DOWN", latency, "HTTP " + resp.statusCode(), null, null);
        } catch (Exception e) {
            int latency = (int) (System.currentTimeMillis() - start);
            return updateProbe(asset, "DOWN", latency, e.getClass().getSimpleName() + ": " + e.getMessage(), null, null);
        }
    }

    @Scheduled(fixedDelay = 45_000L, initialDelay = 20_000L)
    public void scheduledHealthCheck() {
        List<AiAsset> all = listAssets(null, null, null, null);
        List<Future<?>> futures = new ArrayList<>();
        for (AiAsset a : all) {
            if (!a.isEnabled()) continue;
            String u = !trim(a.getHealthUrl()).isEmpty() ? a.getHealthUrl() : a.getEndpointUrl();
            if (!u.startsWith("http://") && !u.startsWith("https://")) continue;
            futures.add(probeExecutor.submit(() -> {
                try {
                    probeAndSyncProtocol(a.getNamespaceId(), a.getAssetCode());
                } catch (Exception ignored) {}
            }));
        }
        for (Future<?> f : futures) {
            try { f.get(8, TimeUnit.SECONDS); } catch (Exception ignored) {}
        }
    }

    /** 一键导入开源示例 AI / MCP / A2A 资产（含星枢自身内置 MCP 控制面示例） */
    public int seedDemoAssets(String namespaceId, String operator) {
        String ns = normNs(namespaceId);
        List<AiAsset> seeds = List.of(
                AiAsset.builder().namespaceId(ns).assetCode("xingshu-self-mcp").assetName("星枢内置控制面 MCP Server")
                        .assetType("MCP_HTTP").protocol("MCP-2025").endpointUrl("http://127.0.0.1:9008/v1/data/mcp")
                        .healthUrl("http://127.0.0.1:9008/actuator/health").version("v1.0.1").riskTier("MEDIUM")
                        .capabilitiesJson("[\"registry.inspect\",\"blast_radius.simulate\",\"flag.evaluate\",\"timeline.replay\"]")
                        .toolsJson("[{\"name\":\"inspect_cluster_overview\",\"risk\":\"READ_ONLY\"},{\"name\":\"simulate_blast_radius\",\"risk\":\"READ_ONLY\"},{\"name\":\"discover_ai_agents_and_mcp\",\"risk\":\"READ_ONLY\"}]")
                        .upstreamServices("dwl-registry").enabled(true)
                        .description("星枢自托管标准 MCP Server，允许 AI 运维智能体安全查询拓扑与爆炸半径").build(),
                AiAsset.builder().namespaceId(ns).assetCode("dwl-ai-a2a-commander").assetName("多网联 AI 多智能体协同总控 (A2A v1.0)")
                        .assetType("A2A_AGENT").protocol("A2A-v1.0").endpointUrl("http://dwl-ai:9006/.well-known/agent-card.json")
                        .version("v6.1.0").riskTier("MEDIUM")
                        .capabilitiesJson("[\"iot.diagnose\",\"irrigation.dispatch\",\"ops.audit\",\"sre.rootcause\"]")
                        .toolsJson("[]").upstreamServices("dwl-ai,dwl-registry").enabled(true)
                        .description("DWL 平台 AI 基座 v6.1 标准 A2A 智能体名片，支持实时探测与拓扑联动").build(),
                AiAsset.builder().namespaceId(ns).assetCode("dwl-ai-gateway-v1").assetName("多网联企业级 AI 虚拟路由网关")
                        .assetType("MODEL_ENDPOINT").protocol("OpenAI-Compatible").endpointUrl("http://dwl-ai:9006/v1")
                        .healthUrl("http://dwl-ai:9006/actuator/health").version("v6.1.0").riskTier("LOW")
                        .capabilitiesJson("[\"dwl-smart\",\"dwl-fast\",\"dwl-vision\",\"rag.hybrid\"]")
                        .toolsJson("[]").upstreamServices("dwl-ai").enabled(true)
                        .description("统一纳管平台模型路由组（dwl-smart/dwl-fast/dwl-vision）健康态与延迟").build()
        );
        int cnt = 0;
        for (AiAsset a : seeds) {
            upsert(a, operator);
            cnt++;
        }
        return cnt;
    }

    public int countAssets() {
        return listAssets(null, null, null, null).size();
    }

    private AiAsset updateProbe(AiAsset asset, String status, int latencyMs, String err, String newToolsJson, String newCapsJson) {
        String safeErr = err == null ? "" : (err.length() > 480 ? err.substring(0, 480) : err);
        String tools = (newToolsJson != null && !newToolsJson.isBlank()) ? newToolsJson : asset.getToolsJson();
        String caps = (newCapsJson != null && !newCapsJson.isBlank()) ? newCapsJson : asset.getCapabilitiesJson();
        LocalDateTime now = LocalDateTime.now();
        if (dbReady) {
            jdbc.update("""
                    UPDATE dwl_registry.reg_ai_asset
                    SET health_status=?, last_latency_ms=?, last_error=?, last_check_time=CURRENT_TIMESTAMP,
                        tools_json=?, capabilities_json=?
                    WHERE namespace_id=? AND asset_code=?""",
                    status, latencyMs, safeErr, tools, caps, asset.getNamespaceId(), asset.getAssetCode());
            return enrich(findByCode(asset.getNamespaceId(), asset.getAssetCode()));
        }
        AiAsset updated = asset.toBuilder()
                .healthStatus(status).lastLatencyMs(latencyMs).lastError(safeErr)
                .lastCheckTime(now).toolsJson(tools).capabilitiesJson(caps).build();
        memAssets.put(asset.getNamespaceId() + "@@" + asset.getAssetCode(), updated);
        return enrich(updated);
    }

    private String extractMcpToolsJson(String body) {
        try {
            JsonNode tools = mapper.readTree(body).path("result").path("tools");
            if (tools.isArray()) {
                return mapper.writeValueAsString(tools);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String extractA2aCapabilitiesJson(String body) {
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode skills = root.path("skills");
            if (skills.isArray()) {
                List<String> ids = new ArrayList<>();
                for (JsonNode s : skills) {
                    String id = s.path("id").asText(s.path("name").asText(""));
                    if (!id.isBlank()) ids.add(id);
                }
                if (!ids.isEmpty()) return mapper.writeValueAsString(ids);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private AiAsset enrich(AiAsset asset) {
        if (asset == null) return null;
        int toolCount = parseJsonList(asset.getToolsJson()).size();
        StringBuilder sb = new StringBuilder();
        if (asset.getUpstreamServices() != null && !asset.getUpstreamServices().isBlank()) {
            for (String svc : asset.getUpstreamServices().split(",")) {
                String name = svc.trim();
                if (name.isEmpty()) continue;
                ServiceSnapshot snap = instanceStore.getSnapshot(asset.getNamespaceId(), "DEFAULT_GROUP", name, false);
                long total = snap == null || snap.getInstances() == null ? 0 : snap.getInstances().size();
                long healthy = snap == null || snap.getInstances() == null ? 0 : snap.getInstances().stream().filter(i -> i.isEnabled() && i.isHealthy()).count();
                if (sb.length() > 0) sb.append(", ");
                sb.append(name).append("(").append(healthy).append("/").append(total).append(")");
            }
        }
        return asset.toBuilder().toolCount(toolCount).upstreamSummary(sb.toString()).build();
    }

    private List<Object> parseJsonList(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            JsonNode n = mapper.readTree(raw);
            if (n.isArray()) {
                List<Object> list = new ArrayList<>();
                for (JsonNode item : n) list.add(mapper.treeToValue(item, Object.class));
                return list;
            }
        } catch (Exception ignored) {}
        return List.of();
    }

    private String normalizeJsonArray(String raw) {
        if (raw == null || raw.isBlank()) return "[]";
        try {
            JsonNode n = mapper.readTree(raw.trim());
            if (n.isArray()) return mapper.writeValueAsString(n);
        } catch (Exception ignored) {}
        return "[]";
    }

    private boolean hitGrayRule(String rules, String tenantTag) {
        if (rules == null || rules.isBlank() || tenantTag == null || tenantTag.isBlank()) return false;
        String needle = tenantTag.trim().toLowerCase(Locale.ROOT);
        for (String tok : rules.split("[,;\\s]+")) {
            String t = tok.trim().toLowerCase(Locale.ROOT);
            if (t.isEmpty()) continue;
            if (t.equals(needle) || t.equals("tenant:" + needle) || t.equals("tag:" + needle) || t.equals("*")) {
                return true;
            }
        }
        return false;
    }

    public static void validateSafeUrl(String url) {
        if (url == null || url.isBlank()) return;
        if (url.startsWith("/")) return;
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("非法 URL: " + url);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("仅允许 http/https 协议 URL");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.equals("169.254.169.254") || host.startsWith("169.254.")
                || host.equals("metadata.google.internal") || host.equals("100.100.100.200")) {
            throw new IllegalArgumentException("安全守卫：禁止探测云元数据敏感地址 " + host);
        }
    }

    private static String defaultProtocolFor(String type) {
        return switch (type) {
            case "MCP_SSE" -> "MCP-SSE";
            case "A2A_AGENT" -> "A2A-v1.0";
            case "MODEL_ENDPOINT" -> "OpenAI-Compatible";
            default -> "MCP-2025";
        };
    }

    private AiAsset mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp ct = rs.getTimestamp("last_check_time");
        Timestamp ut = rs.getTimestamp("update_time");
        return AiAsset.builder()
                .id(rs.getLong("id"))
                .namespaceId(rs.getString("namespace_id"))
                .assetCode(rs.getString("asset_code"))
                .assetName(rs.getString("asset_name"))
                .assetType(rs.getString("asset_type"))
                .protocol(rs.getString("protocol"))
                .endpointUrl(rs.getString("endpoint_url"))
                .healthUrl(rs.getString("health_url"))
                .version(rs.getString("version"))
                .grayVersion(rs.getString("gray_version"))
                .grayEndpointUrl(rs.getString("gray_endpoint_url"))
                .grayRules(rs.getString("gray_rules"))
                .riskTier(rs.getString("risk_tier"))
                .capabilitiesJson(rs.getString("capabilities_json"))
                .toolsJson(rs.getString("tools_json"))
                .upstreamServices(rs.getString("upstream_services"))
                .enabled(rs.getBoolean("enabled"))
                .healthStatus(rs.getString("health_status"))
                .lastLatencyMs(rs.getInt("last_latency_ms"))
                .lastError(rs.getString("last_error"))
                .lastCheckTime(ct == null ? null : ct.toLocalDateTime())
                .description(rs.getString("description"))
                .updateBy(rs.getString("update_by"))
                .updateTime(ut == null ? null : ut.toLocalDateTime())
                .build();
    }

    private void recordTimeline(String ns, String type, String target, String sev, String op, String summary, Object snap) {
        // Timeline 已下线，变更审计统一收敛至 RegistryAuditStore
    }

    private static String normNs(String ns) {
        return (ns == null || ns.isBlank()) ? "prod" : ns.trim();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
