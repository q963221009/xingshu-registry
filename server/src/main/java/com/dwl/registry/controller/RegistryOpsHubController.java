package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.core.RegistryAiAssetStore;
import com.dwl.registry.core.RegistryFeatureFlagStore;
import com.dwl.registry.core.RegistryTimelineStore;
import com.dwl.registry.core.RegistryTopologyAndBlastRadiusService;
import com.dwl.registry.core.RegistryTrafficPolicyStore;
import com.dwl.registry.model.HubModels.AiAsset;
import com.dwl.registry.model.HubModels.BlastRadiusReport;
import com.dwl.registry.model.HubModels.FeatureFlag;
import com.dwl.registry.model.HubModels.FlagEvaluationResult;
import com.dwl.registry.model.HubModels.TimelineEvent;
import com.dwl.registry.model.HubModels.TrafficPolicy;
import com.dwl.registry.model.HubModels.WorkloadSvid;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.security.RegistryAuditStore;
import com.dwl.registry.security.RegistryPqcSpiffeCaService;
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
 * 星枢 v2.0 新一代全域枢纽控制面控制器（/v1/ops/hub/**）：
 * 统一提供 AI MCP/A2A 资产、OpenFeature 特性开关、流量策略与 Envoy xDS v3、四维拓扑与爆炸半径推演、
 * 控制面时间机器以及 PQC-SPIFFE 后量子工作负载身份 CA 管理接口。
 */
@RestController
@RequestMapping("/v1/ops/hub")
public class RegistryOpsHubController {

    private final RegistryAiAssetStore aiAssetStore;
    private final RegistryFeatureFlagStore flagStore;
    private final RegistryTrafficPolicyStore trafficStore;
    private final RegistryTopologyAndBlastRadiusService topologyService;
    private final RegistryTimelineStore timelineStore;
    private final RegistryPqcSpiffeCaService spiffeCaService;
    private final RegistryAuditStore auditStore;

    public RegistryOpsHubController(RegistryAiAssetStore aiAssetStore,
                                    RegistryFeatureFlagStore flagStore,
                                    RegistryTrafficPolicyStore trafficStore,
                                    RegistryTopologyAndBlastRadiusService topologyService,
                                    RegistryTimelineStore timelineStore,
                                    RegistryPqcSpiffeCaService spiffeCaService,
                                    RegistryAuditStore auditStore) {
        this.aiAssetStore = aiAssetStore;
        this.flagStore = flagStore;
        this.trafficStore = trafficStore;
        this.topologyService = topologyService;
        this.timelineStore = timelineStore;
        this.spiffeCaService = spiffeCaService;
        this.auditStore = auditStore;
    }

    // ==================== 1. AI MCP Server & A2A Agent 资产平面 ====================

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
        AiAsset saved = aiAssetStore.upsert(body, p == null ? "admin" : p.username());
        audit(ex, "AI_ASSET_UPSERT", saved.getNamespaceId() + "/" + saved.getAssetCode(), "MEDIUM",
                "保存 AI 资产 [" + saved.getAssetType() + "] " + saved.getAssetName());
        return RegistryResult.ok(saved);
    }

    @DeleteMapping("/ai-assets")
    public RegistryResult<Map<String, Object>> deleteAiAsset(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String assetCode,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        boolean ok = aiAssetStore.delete(namespaceId, assetCode, p == null ? "admin" : p.username());
        audit(ex, "AI_ASSET_DELETE", namespaceId + "/" + assetCode, "HIGH", "删除 AI 资产 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    @PostMapping("/ai-assets/probe")
    public RegistryResult<AiAsset> probeAiAsset(@RequestBody Map<String, String> body) {
        String ns = body.getOrDefault("namespaceId", "prod");
        String code = body.getOrDefault("assetCode", "");
        return RegistryResult.ok(aiAssetStore.probeAndSyncProtocol(ns, code));
    }

    @PostMapping("/ai-assets/seed-demo")
    public RegistryResult<Map<String, Object>> seedAiDemo(
            @RequestParam(defaultValue = "prod") String namespaceId, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        int cnt = aiAssetStore.seedDemoAssets(namespaceId, p == null ? "admin" : p.username());
        return RegistryResult.ok(Map.of("seeded", cnt));
    }

    // ==================== 2. CNCF OpenFeature 特性开关引擎 ====================

    @GetMapping("/flags")
    public RegistryResult<List<FeatureFlag>> listFlags(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String keyword) {
        return RegistryResult.ok(flagStore.listFlags(namespaceId, keyword));
    }

    @PostMapping("/flags")
    public RegistryResult<FeatureFlag> saveFlag(@RequestBody FeatureFlag body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        FeatureFlag saved = flagStore.upsert(body, p == null ? "admin" : p.username());
        audit(ex, "FLAG_UPSERT", saved.getNamespaceId() + "/" + saved.getFlagKey(), "MEDIUM",
                "更新特性开关 enabled=" + saved.isEnabled() + ", rollout=" + saved.getRolloutPercent() + "%");
        return RegistryResult.ok(saved);
    }

    @DeleteMapping("/flags")
    public RegistryResult<Map<String, Object>> deleteFlag(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String flagKey,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        boolean ok = flagStore.delete(namespaceId, flagKey, p == null ? "admin" : p.username());
        audit(ex, "FLAG_DELETE", namespaceId + "/" + flagKey, "HIGH", "删除特性开关 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    @PostMapping("/flags/evaluate")
    public RegistryResult<FlagEvaluationResult> evaluateFlag(@RequestBody Map<String, Object> body) {
        String ns = String.valueOf(body.getOrDefault("namespaceId", "prod"));
        String key = String.valueOf(body.getOrDefault("flagKey", ""));
        String target = String.valueOf(body.getOrDefault("targetingKey", "demo-user"));
        @SuppressWarnings("unchecked")
        Map<String, Object> ctx = body.get("context") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        return RegistryResult.ok(flagStore.evaluate(ns, key, target, ctx));
    }

    // ==================== 3. 实时流量治理策略 & Envoy xDS v3 快照 ====================

    @GetMapping("/traffic-policies")
    public RegistryResult<List<TrafficPolicy>> listPolicies(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String serviceName,
            @RequestParam(required = false) String policyType) {
        return RegistryResult.ok(trafficStore.listPolicies(namespaceId, serviceName, policyType));
    }

    @PostMapping("/traffic-policies")
    public RegistryResult<TrafficPolicy> savePolicy(@RequestBody TrafficPolicy body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        TrafficPolicy saved = trafficStore.upsert(body, p == null ? "admin" : p.username());
        audit(ex, "TRAFFIC_POLICY_UPSERT", saved.getServiceName() + "/" + saved.getPolicyCode(), "HIGH",
                "发布流量策略 [" + saved.getPolicyType() + "]");
        return RegistryResult.ok(saved);
    }

    @DeleteMapping("/traffic-policies")
    public RegistryResult<Map<String, Object>> deletePolicy(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String policyCode,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        boolean ok = trafficStore.delete(namespaceId, policyCode, p == null ? "admin" : p.username());
        audit(ex, "TRAFFIC_POLICY_DELETE", namespaceId + "/" + policyCode, "HIGH", "删除流量策略 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    @GetMapping("/xds/snapshot")
    public RegistryResult<Map<String, Object>> envoyXdsSnapshot(
            @RequestParam(defaultValue = "prod") String namespaceId) {
        return RegistryResult.ok(trafficStore.buildEnvoyXdsSnapshot(namespaceId));
    }

    // ==================== 4. 四维全域拓扑图 & 变更爆炸半径推演 ====================

    @GetMapping("/topology")
    public RegistryResult<Map<String, Object>> topology(
            @RequestParam(defaultValue = "prod") String namespaceId) {
        return RegistryResult.ok(topologyService.buildTopologyGraph(namespaceId));
    }

    @PostMapping("/blast-radius")
    public RegistryResult<BlastRadiusReport> simulateBlastRadius(@RequestBody Map<String, String> body) {
        String ns = body.getOrDefault("namespaceId", "prod");
        String target = body.getOrDefault("targetNodeId", "");
        return RegistryResult.ok(topologyService.simulateBlastRadius(ns, target));
    }

    // ==================== 5. 控制面时间机器（Time-Machine） ====================

    @GetMapping("/timeline")
    public RegistryResult<List<TimelineEvent>> timeline(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String plane,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "50") int limit) {
        return RegistryResult.ok(timelineStore.query(namespaceId, plane, keyword, limit));
    }

    @GetMapping("/timeline/cloudevents")
    public RegistryResult<List<Map<String, Object>>> timelineCloudEvents(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(defaultValue = "20") int limit) {
        List<Map<String, Object>> out = timelineStore.query(namespaceId, null, null, limit)
                .stream().map(timelineStore::toCloudEvent).toList();
        return RegistryResult.ok(out);
    }

    // ==================== 6. PQC-SPIFFE 后量子工作负载身份 CA ====================

    @GetMapping("/spiffe/status")
    public RegistryResult<Map<String, Object>> spiffeStatus() {
        return RegistryResult.ok(spiffeCaService.caStatus());
    }

    @PostMapping("/spiffe/issue")
    public RegistryResult<WorkloadSvid> issueSvid(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = String.valueOf(body.getOrDefault("namespaceId", "prod"));
        String kind = String.valueOf(body.getOrDefault("workloadKind", "service"));
        String name = String.valueOf(body.getOrDefault("workloadName", ""));
        long ttl = body.get("ttlSec") instanceof Number n ? n.longValue() : 3600L;
        WorkloadSvid svid = spiffeCaService.issueSvid(ns, kind, name, ttl, p == null ? "admin" : p.username());
        audit(ex, "SVID_ISSUE", svid.getSpiffeId(), "MEDIUM", "签发后量子 ML-DSA-65 SVID ttl=" + ttl + "s");
        return RegistryResult.ok(svid);
    }

    @PostMapping("/spiffe/verify")
    public RegistryResult<Map<String, Object>> verifySvid(@RequestBody Map<String, String> body) {
        return RegistryResult.ok(spiffeCaService.verifySvid(body.getOrDefault("token", "")));
    }

    @PostMapping("/spiffe/revoke")
    public RegistryResult<Map<String, Object>> revokeSvid(@RequestBody Map<String, String> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String svidId = body.getOrDefault("svidId", "");
        spiffeCaService.revokeSvid(svidId, p == null ? "admin" : p.username());
        audit(ex, "SVID_REVOKE", svidId, "HIGH", "紧急吊销后量子工作负载身份");
        return RegistryResult.ok(Map.of("revoked", true, "svidId", svidId));
    }

    private static AuthPrincipal principal(ServerWebExchange ex) {
        return ex == null ? null : ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
    }

    private void audit(ServerWebExchange ex, String action, String target, String risk, String detail) {
        AuthPrincipal p = principal(ex);
        String ip = ex == null ? "" : String.valueOf(ex.getAttributes().getOrDefault(RegistryAuthWebFilter.ATTR_CLIENT_IP, ""));
        auditStore.record(p == null ? "system" : p.username(), p == null ? "SYSTEM" : p.roleCode(),
                ip, "HUB_V2", action, target, risk, "SUCCESS", detail);
    }
}
