package com.dwl.registry.controller;

import com.dwl.registry.core.RegistryAiAssetStore;
import com.dwl.registry.core.RegistryClusterSync;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.core.RegistryFeatureFlagStore;
import com.dwl.registry.core.RegistryFrontendStore;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryTimelineStore;
import com.dwl.registry.core.RegistryTopologyAndBlastRadiusService;
import com.dwl.registry.core.RegistryTrafficPolicyStore;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 星枢 v2.0 自托管标准 MCP Server（Model Context Protocol JSON-RPC 2.0）：
 * <p>同时在控制面 {@code POST /v1/ops/mcp}（走后量子隧道 + RBAC）与数据面 {@code POST /v1/data/mcp}（走 X-Registry-Token）暴露。
 * 任何外部 AI 运维智能体（Claude / Cursor / OpenCode / 企业 AI Copilot）均可直接接入并安全调用 6 大只读/推演控制面工具。</p>
 */
@RestController
public class RegistrySelfMcpController {

    private final RegistryInstanceStore instanceStore;
    private final RegistryConfigStore configStore;
    private final RegistryFrontendStore frontendStore;
    private final RegistryAiAssetStore aiAssetStore;
    private final RegistryFeatureFlagStore flagStore;
    private final RegistryTrafficPolicyStore trafficStore;
    private final RegistryTopologyAndBlastRadiusService topologyService;
    private final RegistryTimelineStore timelineStore;
    private final RegistryClusterSync clusterSync;
    private final ObjectMapper mapper;

    public RegistrySelfMcpController(RegistryInstanceStore instanceStore,
                                     RegistryConfigStore configStore,
                                     RegistryFrontendStore frontendStore,
                                     RegistryAiAssetStore aiAssetStore,
                                     RegistryFeatureFlagStore flagStore,
                                     RegistryTrafficPolicyStore trafficStore,
                                     RegistryTopologyAndBlastRadiusService topologyService,
                                     RegistryTimelineStore timelineStore,
                                     RegistryClusterSync clusterSync,
                                     ObjectMapper mapper) {
        this.instanceStore = instanceStore;
        this.configStore = configStore;
        this.frontendStore = frontendStore;
        this.aiAssetStore = aiAssetStore;
        this.flagStore = flagStore;
        this.trafficStore = trafficStore;
        this.topologyService = topologyService;
        this.timelineStore = timelineStore;
        this.clusterSync = clusterSync;
        this.mapper = mapper;
    }

    @PostMapping({"/v1/ops/mcp", "/v1/data/mcp"})
    public Map<String, Object> handleJsonRpc(@RequestBody Map<String, Object> req) {
        Object id = req.get("id");
        String method = String.valueOf(req.getOrDefault("method", ""));
        @SuppressWarnings("unchecked")
        Map<String, Object> params = req.get("params") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();

        return switch (method) {
            case "initialize" -> rpcOk(id, Map.of(
                    "protocolVersion", "2025-03-26",
                    "serverInfo", Map.of("name", "xingshu-registry-mcp", "version", "2.0.0"),
                    "capabilities", Map.of("tools", Map.of("listChanged", false))
            ));
            case "tools/list" -> rpcOk(id, Map.of("tools", buildToolDefinitions()));
            case "tools/call" -> handleToolCall(id, params);
            default -> rpcError(id, -32601, "Unsupported MCP JSON-RPC method: " + method);
        };
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> handleToolCall(Object id, Map<String, Object> params) {
        String name = String.valueOf(params.getOrDefault("name", ""));
        Map<String, Object> args = params.get("arguments") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        String ns = str(args.get("namespaceId"), "prod");
        try {
            Object payload = switch (name) {
                case "inspect_cluster_overview" -> Map.of(
                        "clusterMode", clusterSync.isRunning() ? "CLUSTER" : "STANDALONE",
                        "clusterNodes", clusterSync.listClusterNodes().size(),
                        "serviceCount", instanceStore.countServices(),
                        "instanceCount", instanceStore.countInstances(),
                        "configCount", configStore.countConfigs(),
                        "frontendApps", frontendStore.countApps(),
                        "aiAssets", aiAssetStore.countAssets()
                );
                case "query_service_instances" -> instanceStore.getSnapshot(
                        ns, str(args.get("groupName"), "DEFAULT_GROUP"),
                        str(args.get("serviceName"), ""), false);
                case "simulate_blast_radius" -> topologyService.simulateBlastRadius(
                        ns, str(args.get("targetNodeId"), ""));
                case "evaluate_feature_flag" -> flagStore.evaluate(
                        ns, str(args.get("flagKey"), ""), str(args.get("targetingKey"), "anonymous"),
                        args.get("context") instanceof Map<?, ?> cm ? (Map<String, Object>) cm : Map.of());
                case "discover_ai_agents_and_mcp" -> aiAssetStore.discoverDirectory(
                        ns, str(args.get("assetType"), ""), str(args.get("capability"), ""), str(args.get("tenantTag"), ""));
                case "query_control_plane_timeline" -> timelineStore.query(
                        ns, str(args.get("plane"), ""), str(args.get("keyword"), ""),
                        args.get("limit") instanceof Number n ? n.intValue() : 20);
                case "export_envoy_xds_snapshot" -> trafficStore.buildEnvoyXdsSnapshot(ns);
                default -> throw new IllegalArgumentException("未知 MCP 工具: " + name);
            };
            String jsonText = mapper.writeValueAsString(payload);
            return rpcOk(id, Map.of(
                    "content", List.of(Map.of("type", "text", "text", jsonText)),
                    "isError", false
            ));
        } catch (Exception e) {
            return rpcOk(id, Map.of(
                    "content", List.of(Map.of("type", "text", "text", "工具调用失败: " + e.getMessage())),
                    "isError", true
            ));
        }
    }

    private static List<Map<String, Object>> buildToolDefinitions() {
        return List.of(
                toolDef("inspect_cluster_overview", "【只读】查询星枢集群实时运行态势（在线节点、服务/实例数、配置数、前端应用与 AI/MCP 资产统计）",
                        Map.of("type", "object", "properties", Map.of())),
                toolDef("query_service_instances", "【只读】查询指定业务微服务的全部注册实例、健康态、权重与推空保护状态",
                        Map.of("type", "object", "properties", Map.of(
                                "namespaceId", Map.of("type", "string"),
                                "serviceName", Map.of("type", "string")
                        ), "required", List.of("serviceName"))),
                toolDef("simulate_blast_radius", "【推演】对指定微服务/配置/AI资产执行变更前四维拓扑爆炸半径推演与风险评级",
                        Map.of("type", "object", "properties", Map.of(
                                "namespaceId", Map.of("type", "string"),
                                "targetNodeId", Map.of("type", "string", "description", "如 svc:order-service 或 cfg:common-prod.yml")
                        ), "required", List.of("targetNodeId"))),
                toolDef("evaluate_feature_flag", "【只读】实时求值 CNCF OpenFeature 特性开关并返回命中规则与变体值",
                        Map.of("type", "object", "properties", Map.of(
                                "namespaceId", Map.of("type", "string"),
                                "flagKey", Map.of("type", "string"),
                                "targetingKey", Map.of("type", "string")
                        ), "required", List.of("flagKey"))),
                toolDef("discover_ai_agents_and_mcp", "【只读】按能力标签与灰度规则动态发现健康在线的 MCP Server、A2A Agent 与模型端点",
                        Map.of("type", "object", "properties", Map.of(
                                "namespaceId", Map.of("type", "string"),
                                "assetType", Map.of("type", "string"),
                                "capability", Map.of("type", "string"),
                                "tenantTag", Map.of("type", "string")
                        ))),
                toolDef("query_control_plane_timeline", "【只读】查询控制面时间机器历史变更事件流，辅助故障复盘定位变更源头",
                        Map.of("type", "object", "properties", Map.of(
                                "namespaceId", Map.of("type", "string"),
                                "plane", Map.of("type", "string"),
                                "limit", Map.of("type", "integer")
                        ))),
                toolDef("export_envoy_xds_snapshot", "【只读】导出当前命名空间实时编译的 Envoy xDS v3 (CDS/EDS/RDS) 快照",
                        Map.of("type", "object", "properties", Map.of(
                                "namespaceId", Map.of("type", "string")
                        )))
        );
    }

    private static Map<String, Object> toolDef(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", description);
        m.put("inputSchema", inputSchema);
        return m;
    }

    private static Map<String, Object> rpcOk(Object id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> rpcError(Object id, int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", Map.of("code", code, "message", message));
        return m;
    }

    private static String str(Object v, String def) {
        if (v == null) return def;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? def : s;
    }
}
