package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.core.RegistryAiAssetStore;
import com.dwl.registry.core.RegistryConfigGovernanceService;
import com.dwl.registry.core.RegistryFeatureFlagStore;
import com.dwl.registry.core.RegistryTopologyAndBlastRadiusService;
import com.dwl.registry.core.RegistryTraceTopologyService;
import com.dwl.registry.core.RegistryTrafficPolicyStore;
import com.dwl.registry.core.RegistryUnifiedSearchService;
import com.dwl.registry.model.HubModels.AiAsset;
import com.dwl.registry.model.HubModels.BlastRadiusReport;
import com.dwl.registry.model.HubModels.FeatureFlag;
import com.dwl.registry.model.HubModels.FlagEvaluationResult;
import com.dwl.registry.model.HubModels.TrafficPolicy;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.security.RegistryAuditStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.List;
import java.util.Map;

/**
 * 星枢精简版控制面控制器（/v1/ops/hub/**）：
 * 仅保留核心活跃平面：AI/MCP 资产、特性开关、泳道/流量路由、拓扑与实测调用链、配置校验与跨环境对比、统一快搜。
 */
@RestController
@RequestMapping("/v1/ops/hub")
public class RegistryOpsHubController {

    private final RegistryAiAssetStore aiAssetStore;
    private final RegistryFeatureFlagStore flagStore;
    private final RegistryTrafficPolicyStore trafficStore;
    private final RegistryTopologyAndBlastRadiusService topologyService;
    private final RegistryTraceTopologyService traceTopologyService;
    private final RegistryConfigGovernanceService configGovernanceService;
    private final RegistryUnifiedSearchService unifiedSearchService;
    private final RegistryAuditStore auditStore;

    public RegistryOpsHubController(RegistryAiAssetStore aiAssetStore,
                                    RegistryFeatureFlagStore flagStore,
                                    RegistryTrafficPolicyStore trafficStore,
                                    RegistryTopologyAndBlastRadiusService topologyService,
                                    RegistryTraceTopologyService traceTopologyService,
                                    RegistryConfigGovernanceService configGovernanceService,
                                    RegistryUnifiedSearchService unifiedSearchService,
                                    RegistryAuditStore auditStore) {
        this.aiAssetStore = aiAssetStore;
        this.flagStore = flagStore;
        this.trafficStore = trafficStore;
        this.topologyService = topologyService;
        this.traceTopologyService = traceTopologyService;
        this.configGovernanceService = configGovernanceService;
        this.unifiedSearchService = unifiedSearchService;
        this.auditStore = auditStore;
    }

    // ==================== 1. AI & MCP 资产 ====================

    @GetMapping("/ai-assets")
    public RegistryResult<List<AiAsset>> listAiAssets(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String assetType,
            @RequestParam(required = false) String capability,
            @RequestParam(required = false) String keyword) {
        return RegistryResult.ok(aiAssetStore.listAssets(namespaceId, assetType, capability, keyword));
    }

    @PostMapping("/ai-assets")
    public RegistryResult<AiAsset> saveAiAsset(@RequestBody AiAsset body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.getNamespaceId(), "prod");
        checkNs(p, ns);
        AiAsset saved = aiAssetStore.upsert(body, op(p));
        audit(ex, "AI_ASSET", "AI_ASSET_UPSERT", ns + "/" + saved.getAssetCode(), "MEDIUM",
                "保存 AI 资产 [" + saved.getAssetType() + "] " + saved.getAssetName());
        return RegistryResult.ok(saved);
    }

    @DeleteMapping("/ai-assets")
    public RegistryResult<Map<String, Object>> deleteAiAsset(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String assetCode,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        checkNs(p, namespaceId);
        boolean ok = aiAssetStore.delete(namespaceId, assetCode, op(p));
        audit(ex, "AI_ASSET", "AI_ASSET_DELETE", namespaceId + "/" + assetCode, "HIGH", "删除 AI 资产 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    @PostMapping("/ai-assets/probe")
    public RegistryResult<AiAsset> probeAiAsset(@RequestBody Map<String, String> body, ServerWebExchange ex) {
        String ns = str(body.get("namespaceId"), "prod");
        String code = str(body.get("assetCode"), "");
        checkNs(principal(ex), ns);
        return RegistryResult.ok(aiAssetStore.probeAndSyncProtocol(ns, code));
    }

    @PostMapping("/ai-assets/probe-all")
    public RegistryResult<Map<String, Object>> probeAllAiAssets(
            @RequestParam(defaultValue = "prod") String namespaceId,
            ServerWebExchange ex) {
        checkNs(principal(ex), namespaceId);
        int count = 0;
        for (AiAsset a : aiAssetStore.listAssets(namespaceId, null, null, null)) {
            if (!a.isEnabled()) continue;
            aiAssetStore.probeAndSyncProtocol(a.getNamespaceId(), a.getAssetCode());
            count++;
        }
        return RegistryResult.ok(Map.of("probed", count));
    }

    // ==================== 2. OpenFeature 特性开关 ====================

    @GetMapping("/flags")
    public RegistryResult<List<FeatureFlag>> listFlags(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String keyword) {
        return RegistryResult.ok(flagStore.listFlags(namespaceId, keyword));
    }

    @PostMapping("/flags")
    public RegistryResult<FeatureFlag> saveFlag(@RequestBody FeatureFlag body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.getNamespaceId(), "prod");
        checkNs(p, ns);
        FeatureFlag saved = flagStore.upsert(body, op(p));
        audit(ex, "FLAG", "FLAG_UPSERT", ns + "/" + saved.getFlagKey(), "MEDIUM",
                "保存特性开关 enabled=" + saved.isEnabled() + ", rollout=" + saved.getRolloutPercent() + "%");
        return RegistryResult.ok(saved);
    }

    @DeleteMapping("/flags")
    public RegistryResult<Map<String, Object>> deleteFlag(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String flagKey,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        checkNs(p, namespaceId);
        boolean ok = flagStore.delete(namespaceId, flagKey, op(p));
        audit(ex, "FLAG", "FLAG_DELETE", namespaceId + "/" + flagKey, "HIGH", "删除特性开关 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    @PostMapping("/flags/evaluate")
    public RegistryResult<FlagEvaluationResult> evaluateFlag(@RequestBody Map<String, Object> body) {
        String ns = str(body.get("namespaceId"), "prod");
        String flagKey = str(body.get("flagKey"), "");
        String target = str(body.get("targetingKey"), "anonymous");
        @SuppressWarnings("unchecked")
        Map<String, Object> ctx = body.get("context") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        return RegistryResult.ok(flagStore.evaluate(ns, flagKey, target, ctx));
    }

    // ==================== 3. 泳道 / 流量路由策略 ====================

    @GetMapping("/traffic-policies")
    public RegistryResult<List<TrafficPolicy>> listTrafficPolicies(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String serviceName,
            @RequestParam(required = false) String policyType) {
        return RegistryResult.ok(trafficStore.listPolicies(namespaceId, serviceName, policyType));
    }

    @PostMapping("/traffic-policies")
    public RegistryResult<TrafficPolicy> saveTrafficPolicy(@RequestBody TrafficPolicy body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.getNamespaceId(), "prod");
        checkNs(p, ns);
        TrafficPolicy saved = trafficStore.upsert(body, op(p));
        audit(ex, "TRAFFIC", "TRAFFIC_POLICY_UPSERT", ns + "/" + saved.getServiceName() + "/" + saved.getPolicyCode(),
                "HIGH", "保存流量策略 type=" + saved.getPolicyType() + ", enabled=" + saved.isEnabled());
        return RegistryResult.ok(saved);
    }

    @DeleteMapping("/traffic-policies")
    public RegistryResult<Map<String, Object>> deleteTrafficPolicy(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String policyCode,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        checkNs(p, namespaceId);
        boolean ok = trafficStore.delete(namespaceId, policyCode, op(p));
        audit(ex, "TRAFFIC", "TRAFFIC_POLICY_DELETE", namespaceId + "/" + policyCode, "HIGH", "删除流量策略 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    // ==================== 4. 实时拓扑与爆炸半径 ====================

    @GetMapping("/topology")
    public RegistryResult<Map<String, Object>> topology(@RequestParam(defaultValue = "prod") String namespaceId) {
        return RegistryResult.ok(topologyService.buildTopologyGraph(namespaceId));
    }

    @PostMapping("/topology/blast-radius")
    public RegistryResult<BlastRadiusReport> blastRadius(@RequestBody Map<String, String> body) {
        String ns = str(body.get("namespaceId"), "prod");
        String targetNodeId = str(body.get("targetNodeId"), "");
        return RegistryResult.ok(topologyService.simulateBlastRadius(ns, targetNodeId));
    }

    @GetMapping("/topology/trace-edges")
    public RegistryResult<List<Map<String, Object>>> listTraceEdges(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam(defaultValue = "1440") int maxAgeMinutes,
            @RequestParam(defaultValue = "1") long minCalls) {
        return RegistryResult.ok(traceTopologyService.listEdges(namespaceId, maxAgeMinutes, minCalls));
    }

    @DeleteMapping("/topology/trace-edges")
    public RegistryResult<Map<String, Object>> deleteTraceEdge(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String sourceService,
            @RequestParam String targetService,
            @RequestParam(defaultValue = "HTTP") String protocol,
            ServerWebExchange ex) {
        checkNs(principal(ex), namespaceId);
        boolean ok = traceTopologyService.deleteEdge(namespaceId, sourceService, targetService, protocol);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    // ==================== 5. 配置校验与跨环境对比 ====================

    @PostMapping("/configs/lint")
    public RegistryResult<Map<String, Object>> lintConfig(@RequestBody Map<String, Object> body) {
        String content = body.get("content") == null ? "" : String.valueOf(body.get("content"));
        String contentType = str(body.get("contentType"), "yaml");
        boolean encrypted = Boolean.TRUE.equals(body.get("encrypted"));
        return RegistryResult.ok(configGovernanceService.lintConfig(content, contentType, encrypted));
    }

    @GetMapping("/configs/cross-diff")
    public RegistryResult<Map<String, Object>> crossDiff(
            @RequestParam(defaultValue = "dev") String sourceNamespace,
            @RequestParam(defaultValue = "prod") String targetNamespace,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam(required = false) String dataId,
            @RequestParam(defaultValue = "true") boolean maskSensitive) {
        return RegistryResult.ok(configGovernanceService.diffAcrossNamespaces(
                sourceNamespace, targetNamespace, groupName, dataId, maskSensitive));
    }

    // ==================== 6. 统一 6 平面快搜 ====================

    @GetMapping("/search")
    public RegistryResult<List<Map<String, Object>>> search(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) String namespaceId,
            @RequestParam(defaultValue = "30") int limit) {
        return RegistryResult.ok(unifiedSearchService.search(q, namespaceId, limit));
    }

    private static AuthPrincipal principal(ServerWebExchange ex) {
        return ex == null ? null : ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
    }

    private static void checkNs(AuthPrincipal p, String ns) {
        if (p != null && !p.allowsNamespace(ns)) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + ns);
        }
    }

    private static String op(AuthPrincipal p) {
        return p == null || p.username() == null || p.username().isBlank() ? "admin" : p.username();
    }

    private void audit(ServerWebExchange ex, String module, String act, String target, String risk, String detail) {
        AuthPrincipal p = principal(ex);
        String ip = ex == null ? "" : ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        auditStore.record(op(p), p == null ? "" : p.roleCode(), ip, module, act, target, risk, "SUCCESS", detail);
    }

    private static String str(Object v, String fallback) {
        if (v == null) return fallback;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? fallback : s;
    }
}
