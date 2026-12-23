package com.dwl.registry.core;

import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.HubModels.AiAsset;
import com.dwl.registry.model.HubModels.BlastRadiusReport;
import com.dwl.registry.model.HubModels.FeatureFlag;
import com.dwl.registry.model.HubModels.TopologyEdge;
import com.dwl.registry.model.HubModels.TopologyNode;
import com.dwl.registry.model.HubModels.TrafficPolicy;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import com.dwl.registry.model.ServiceSnapshot;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * 星枢 v1.0.1 四维全域资产拓扑图谱 & 变更爆炸半径推演引擎：
 * <ul>
 *   <li>聚合 <b>前端微应用 ⇄ 微服务 ⇄ AI/MCP 资产 ⇄ 配置 / OpenFeature 开关 / 流量策略</b> 全网节点与依赖边；</li>
 *   <li>基于反向依赖图 BFS 穿透计算任意节点变更/下线前的<b>直接影响与级联影响爆炸半径</b>与风险评级。</li>
 * </ul>
 */
@Service
public class RegistryTopologyAndBlastRadiusService {

    private final RegistryInstanceStore instanceStore;
    private final RegistryConfigStore configStore;
    private final RegistryFrontendStore frontendStore;
    private final RegistryAiAssetStore aiAssetStore;
    private final RegistryFeatureFlagStore flagStore;
    private final RegistryTrafficPolicyStore trafficStore;
    private final RegistryWsSessionHub sessionHub;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RegistryTraceTopologyService traceTopologyService;

    public RegistryTopologyAndBlastRadiusService(RegistryInstanceStore instanceStore,
                                                 RegistryConfigStore configStore,
                                                 RegistryFrontendStore frontendStore,
                                                 RegistryAiAssetStore aiAssetStore,
                                                 RegistryFeatureFlagStore flagStore,
                                                 RegistryTrafficPolicyStore trafficStore,
                                                 RegistryWsSessionHub sessionHub) {
        this.instanceStore = instanceStore;
        this.configStore = configStore;
        this.frontendStore = frontendStore;
        this.aiAssetStore = aiAssetStore;
        this.flagStore = flagStore;
        this.trafficStore = trafficStore;
        this.sessionHub = sessionHub;
    }

    public Map<String, Object> buildTopologyGraph(String namespaceId) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? "prod" : namespaceId.trim();
        Map<String, TopologyNode> nodeMap = new LinkedHashMap<>();
        List<TopologyEdge> edges = new ArrayList<>();

        // 1. 微服务平面
        for (String svc : instanceStore.listServiceNames(ns, "DEFAULT_GROUP")) {
            ServiceSnapshot snap = instanceStore.getSnapshot(ns, "DEFAULT_GROUP", svc, false);
            int total = snap == null || snap.getInstances() == null ? 0 : snap.getInstances().size();
            int healthy = snap == null || snap.getInstances() == null ? 0
                    : (int) snap.getInstances().stream().filter(i -> i.isEnabled() && i.isHealthy()).count();
            String health = total == 0 ? "DOWN" : (healthy == total ? "HEALTHY" : (healthy > 0 ? "DEGRADED" : "DOWN"));
            String nid = "svc:" + svc;
            nodeMap.put(nid, TopologyNode.builder()
                    .id(nid).label(svc).plane("SERVICE").subType("MICROSERVICE").namespaceId(ns).health(health)
                    .meta(Map.of("healthy", healthy, "total", total, "protectTriggered", snap != null && snap.isProtectTriggered()))
                    .build());
            // 支持微服务通过实例 metadata.dependsOn="dwl-system,dwl-auth" 自动声明服务间调用依赖
            if (snap != null && snap.getInstances() != null) {
                Set<String> deps = new HashSet<>();
                for (var inst : snap.getInstances()) {
                    if (inst.getMetadata() == null) continue;
                    String rawDeps = inst.getMetadata().get("dependsOn");
                    if (rawDeps != null && !rawDeps.isBlank()) {
                        for (String d : rawDeps.split("[,;\\s]+")) {
                            if (!d.isBlank() && !d.equals(svc)) deps.add(d.trim());
                        }
                    }
                }
                for (String dep : deps) {
                    ensurePlaceholderService(nodeMap, ns, dep);
                    edges.add(TopologyEdge.builder().source(nid).target("svc:" + dep).relation("CALLS").build());
                }
            }
        }

        // 2. 前端微应用平面
        for (FrontendApp app : frontendStore.listApps(ns, null, null)) {
            String nid = "fe:" + app.getAppCode();
            nodeMap.put(nid, TopologyNode.builder()
                    .id(nid).label(app.getAppName()).plane("FRONTEND").subType(app.getAppType()).namespaceId(ns)
                    .health(app.isEnabled() ? app.getHealthStatus() : "DOWN")
                    .meta(Map.of("appCode", app.getAppCode(), "version", app.getVersion(), "latencyMs", app.getLastLatencyMs()))
                    .build());
            if (app.getUpstreamServices() != null && !app.getUpstreamServices().isBlank()) {
                for (String s : app.getUpstreamServices().split(",")) {
                    String svc = s.trim();
                    if (svc.isEmpty()) continue;
                    ensurePlaceholderService(nodeMap, ns, svc);
                    edges.add(TopologyEdge.builder().source(nid).target("svc:" + svc).relation("CALLS").build());
                }
            }
        }

        // 3. AI / MCP / A2A 平面
        for (AiAsset asset : aiAssetStore.listAssets(ns, null, null, null)) {
            String nid = "ai:" + asset.getAssetCode();
            nodeMap.put(nid, TopologyNode.builder()
                    .id(nid).label(asset.getAssetName()).plane("AI_ASSET").subType(asset.getAssetType()).namespaceId(ns)
                    .health(asset.isEnabled() ? asset.getHealthStatus() : "DOWN")
                    .meta(Map.of("assetCode", asset.getAssetCode(), "protocol", asset.getProtocol(),
                            "riskTier", asset.getRiskTier(), "toolCount", asset.getToolCount()))
                    .build());
            if (asset.getUpstreamServices() != null && !asset.getUpstreamServices().isBlank()) {
                for (String s : asset.getUpstreamServices().split(",")) {
                    String svc = s.trim();
                    if (svc.isEmpty()) continue;
                    ensurePlaceholderService(nodeMap, ns, svc);
                    edges.add(TopologyEdge.builder().source(nid).target("svc:" + svc).relation("CALLS").build());
                }
            }
        }

        // 4. 配置平面（按 dataId 关联同名服务与实时监听会话）
        for (ConfigEntry.Item cfg : configStore.listConfigs(ns, null, null, true)) {
            String nid = "cfg:" + cfg.getDataId();
            int watchers = sessionHub.configWatcherCount(cfg.getNamespaceId(), cfg.getGroupName(), cfg.getDataId());
            nodeMap.put(nid, TopologyNode.builder()
                    .id(nid).label(cfg.getDataId()).plane("CONFIG").subType(cfg.getContentType()).namespaceId(ns)
                    .health("ACTIVE")
                    .meta(Map.of("revision", cfg.getRevision(), "encrypted", cfg.isEncrypted(),
                            "watchers", watchers, "hasGray", cfg.isHasGray()))
                    .build());
            // 启发式匹配：common 配置影响全服务；服务前缀配置影响对应服务
            String lower = cfg.getDataId().toLowerCase();
            for (TopologyNode n : new ArrayList<>(nodeMap.values())) {
                if (!"SERVICE".equals(n.getPlane())) continue;
                String svcName = n.getLabel().toLowerCase();
                if (lower.contains("common") || lower.startsWith(svcName)) {
                    edges.add(TopologyEdge.builder().source(n.getId()).target(nid).relation("WATCHES").build());
                }
            }
        }

        // 5. OpenFeature 特性开关平面
        for (FeatureFlag flag : flagStore.listFlags(ns, null)) {
            String nid = "flag:" + flag.getFlagKey();
            nodeMap.put(nid, TopologyNode.builder()
                    .id(nid).label(flag.getFlagName()).plane("FLAG").subType(flag.getValueType()).namespaceId(ns)
                    .health(flag.isEnabled() ? "ACTIVE" : "DOWN")
                    .meta(Map.of("flagKey", flag.getFlagKey(), "rolloutPercent", flag.getRolloutPercent(), "revision", flag.getRevision()))
                    .build());
            if (flag.getLinkedService() != null && !flag.getLinkedService().isBlank()) {
                ensurePlaceholderService(nodeMap, ns, flag.getLinkedService().trim());
                edges.add(TopologyEdge.builder().source("svc:" + flag.getLinkedService().trim()).target(nid).relation("GOVERNS").build());
            }
        }

        // 6. 流量治理策略平面
        for (TrafficPolicy tp : trafficStore.listPolicies(ns, null, null)) {
            String nid = "pol:" + tp.getPolicyCode();
            nodeMap.put(nid, TopologyNode.builder()
                    .id(nid).label(tp.getPolicyName()).plane("POLICY").subType(tp.getPolicyType()).namespaceId(ns)
                    .health(tp.isEnabled() ? "ACTIVE" : "DOWN")
                    .meta(Map.of("serviceName", tp.getServiceName(), "priority", tp.getPriority()))
                    .build());
            ensurePlaceholderService(nodeMap, ns, tp.getServiceName());
            edges.add(TopologyEdge.builder().source(nid).target("svc:" + tp.getServiceName()).relation("GOVERNS").build());
        }

        // 7. v1.1.0 OpenTelemetry / W3C Trace 真实调用链拓扑边融合
        int observedTraceEdgeCount = 0;
        if (traceTopologyService != null) {
            for (Map<String, Object> te : traceTopologyService.listEdges(ns, 1440, 1)) {
                String srcSvc = String.valueOf(te.getOrDefault("sourceService", "")).trim();
                String dstSvc = String.valueOf(te.getOrDefault("targetService", "")).trim();
                if (srcSvc.isEmpty() || dstSvc.isEmpty()) continue;
                String dstPlane = String.valueOf(te.getOrDefault("targetPlane", "SERVICE"));
                String srcId = "svc:" + srcSvc;
                ensurePlaceholderService(nodeMap, ns, srcSvc);
                String dstId;
                if ("AI_ASSET".equalsIgnoreCase(dstPlane)) {
                    dstId = "ai:" + dstSvc;
                    nodeMap.computeIfAbsent(dstId, k -> TopologyNode.builder()
                            .id(dstId).label(dstSvc).plane("AI_ASSET").subType("MCP").namespaceId(ns)
                            .health(String.valueOf(te.getOrDefault("health", "HEALTHY")))
                            .meta(Map.of("source", "LIVE_TRACE")).build());
                } else {
                    dstId = "svc:" + dstSvc;
                    ensurePlaceholderService(nodeMap, ns, dstSvc);
                }
                Map<String, Object> eMeta = new LinkedHashMap<>();
                eMeta.put("protocol", te.getOrDefault("protocol", "HTTP"));
                eMeta.put("calls", te.getOrDefault("callCount", 0L));
                eMeta.put("errorRatePct", te.getOrDefault("errorRatePct", 0.0));
                eMeta.put("p95LatencyMs", te.getOrDefault("p95LatencyMs", 0.0));
                eMeta.put("health", te.getOrDefault("health", "HEALTHY"));
                eMeta.put("source", "LIVE_TRACE");
                edges.add(TopologyEdge.builder().source(srcId).target(dstId).relation("TRACE_CALLS").meta(eMeta).build());
                observedTraceEdgeCount++;
            }
        }

        Map<String, Long> planeCounts = new LinkedHashMap<>();
        for (TopologyNode n : nodeMap.values()) {
            planeCounts.merge(n.getPlane(), 1L, Long::sum);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("namespaceId", ns);
        out.put("nodes", new ArrayList<>(nodeMap.values()));
        out.put("edges", edges);
        out.put("planeCounts", planeCounts);
        out.put("nodeCount", nodeMap.size());
        out.put("edgeCount", edges.size());
        out.put("observedTraceEdgeCount", observedTraceEdgeCount);
        return out;
    }

    /**
     * 变更爆炸半径推演（Blast Radius Simulation）：
     * 从目标节点沿「依赖它的上游消费者」执行 BFS 穿透，精准量化变更或故障的直接/间接波及范围与风险等级。
     */
    @SuppressWarnings("unchecked")
    public BlastRadiusReport simulateBlastRadius(String namespaceId, String targetNodeId) {
        Map<String, Object> graph = buildTopologyGraph(namespaceId);
        List<TopologyNode> nodes = (List<TopologyNode>) graph.get("nodes");
        List<TopologyEdge> edges = (List<TopologyEdge>) graph.get("edges");

        Map<String, TopologyNode> byId = new HashMap<>();
        for (TopologyNode n : nodes) byId.put(n.getId(), n);

        TopologyNode target = byId.get(targetNodeId);
        if (target == null) {
            // 容错：允许直接传服务名或 dataId
            for (String prefix : List.of("svc:", "cfg:", "ai:", "fe:", "flag:", "pol:")) {
                if (byId.containsKey(prefix + targetNodeId)) {
                    target = byId.get(prefix + targetNodeId);
                    targetNodeId = target.getId();
                    break;
                }
            }
        }
        if (target == null) {
            throw new IllegalArgumentException("拓扑图中未找到目标节点: " + targetNodeId);
        }

        // 构建反向影响图：当 target 变更/故障时，谁会受影响？
        // - 若 A CALLS/WATCHES target -> target 变动影响 A（反向边 target -> A）
        // - 若 target GOVERNS B -> target 变动影响 B（正向边 target -> B）
        Map<String, List<String>> impactAdj = new HashMap<>();
        for (TopologyEdge e : edges) {
            if ("GOVERNS".equals(e.getRelation()) && e.getSource().startsWith("pol:")) {
                impactAdj.computeIfAbsent(e.getSource(), k -> new ArrayList<>()).add(e.getTarget());
            } else {
                impactAdj.computeIfAbsent(e.getTarget(), k -> new ArrayList<>()).add(e.getSource());
            }
        }

        List<TopologyNode> direct = new ArrayList<>();
        List<TopologyNode> transitive = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        visited.add(target.getId());

        Queue<Map.Entry<String, Integer>> q = new ArrayDeque<>();
        q.add(Map.entry(target.getId(), 0));
        while (!q.isEmpty()) {
            var cur = q.poll();
            int depth = cur.getValue();
            for (String nextId : impactAdj.getOrDefault(cur.getKey(), List.of())) {
                if (!visited.add(nextId)) continue;
                TopologyNode nextNode = byId.get(nextId);
                if (nextNode == null) continue;
                if (depth == 0) direct.add(nextNode);
                else transitive.add(nextNode);
                q.add(Map.entry(nextId, depth + 1));
            }
        }

        List<TopologyNode> allImpacted = new ArrayList<>(direct);
        allImpacted.addAll(transitive);

        int svcCnt = 0, feCnt = 0, aiCnt = 0, instCnt = 0;
        if ("SERVICE".equals(target.getPlane()) && target.getMeta() != null) {
            instCnt += ((Number) target.getMeta().getOrDefault("total", 0)).intValue();
        }
        for (TopologyNode n : allImpacted) {
            switch (n.getPlane()) {
                case "SERVICE" -> {
                    svcCnt++;
                    if (n.getMeta() != null) instCnt += ((Number) n.getMeta().getOrDefault("total", 0)).intValue();
                }
                case "FRONTEND" -> feCnt++;
                case "AI_ASSET" -> aiCnt++;
                default -> {}
            }
        }

        int score = Math.min(100, svcCnt * 18 + feCnt * 15 + aiCnt * 16 + instCnt * 4 + (direct.isEmpty() ? 5 : 10));
        String risk = score >= 75 ? "CRITICAL" : (score >= 45 ? "HIGH" : (score >= 20 ? "MEDIUM" : "LOW"));

        List<String> recs = new ArrayList<>();
        if ("CONFIG".equals(target.getPlane())) {
            recs.add("建议先通过「配置灰度发布」仅放量至 canary 泳道或单台 IP 验证 5 分钟，确认监听 MD5 一致后再转全量");
        }
        if (feCnt > 0) {
            recs.add("该变更会级联影响 " + feCnt + " 个终端前端应用，建议避开业务高峰并提前开启前端灰度路由兜底");
        }
        if (aiCnt > 0) {
            recs.add("涉及 " + aiCnt + " 个 AI 智能体 / MCP 工具资产，请核实写操作审批护栏是否开启");
        }
        if (recs.isEmpty()) {
            recs.add("影响面可控，变更后可结合实时拓扑与审计日志核查上下游状态");
        }

        return BlastRadiusReport.builder()
                .targetNodeId(target.getId())
                .targetPlane(target.getPlane())
                .targetLabel(target.getLabel())
                .riskLevel(risk)
                .riskScore(score)
                .impactedServiceCount(svcCnt)
                .impactedFrontendCount(feCnt)
                .impactedAiAssetCount(aiCnt)
                .impactedInstanceCount(instCnt)
                .directlyImpacted(direct)
                .transitivelyImpacted(transitive)
                .recommendations(recs)
                .build();
    }

    /**
     * 查询单个微服务的直接上游调用方、下游依赖节点及其实测调用链边（支撑统一上下文抽屉）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> serviceNeighbors(String namespaceId, String serviceName) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? "prod" : namespaceId.trim();
        String svc = serviceName == null ? "" : serviceName.trim();
        if (svc.isEmpty()) {
            return Map.of("upstreamNodes", List.of(), "downstreamNodes", List.of(), "traceEdges", List.of());
        }
        String targetNodeId = "svc:" + svc;
        Map<String, Object> graph = buildTopologyGraph(ns);
        List<TopologyNode> nodes = (List<TopologyNode>) graph.get("nodes");
        List<TopologyEdge> edges = (List<TopologyEdge>) graph.get("edges");
        Map<String, TopologyNode> byId = new HashMap<>();
        for (TopologyNode n : nodes) byId.put(n.getId(), n);

        Map<String, TopologyNode> upstream = new LinkedHashMap<>();
        Map<String, TopologyNode> downstream = new LinkedHashMap<>();
        List<Map<String, Object>> traceList = new ArrayList<>();

        for (TopologyEdge e : edges) {
            if ("TRACE_CALLS".equals(e.getRelation())
                    && (targetNodeId.equals(e.getSource()) || targetNodeId.equals(e.getTarget()))) {
                Map<String, Object> te = new LinkedHashMap<>();
                te.put("sourceService", stripPrefix(e.getSource()));
                te.put("targetService", stripPrefix(e.getTarget()));
                te.put("direction", targetNodeId.equals(e.getTarget()) ? "INBOUND" : "OUTBOUND");
                if (e.getMeta() != null) te.putAll(e.getMeta());
                traceList.add(te);
            }
            if ("CALLS".equals(e.getRelation()) || "TRACE_CALLS".equals(e.getRelation())) {
                if (targetNodeId.equals(e.getTarget())) {
                    TopologyNode srcNode = byId.get(e.getSource());
                    if (srcNode != null && !targetNodeId.equals(srcNode.getId())) {
                        upstream.putIfAbsent(srcNode.getId(), srcNode);
                    }
                } else if (targetNodeId.equals(e.getSource())) {
                    TopologyNode dstNode = byId.get(e.getTarget());
                    if (dstNode != null && !targetNodeId.equals(dstNode.getId())) {
                        downstream.putIfAbsent(dstNode.getId(), dstNode);
                    }
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("upstreamNodes", new ArrayList<>(upstream.values()));
        out.put("downstreamNodes", new ArrayList<>(downstream.values()));
        out.put("traceEdges", traceList);
        return out;
    }

    private static String stripPrefix(String nodeId) {
        if (nodeId == null) return "";
        int idx = nodeId.indexOf(':');
        return idx >= 0 ? nodeId.substring(idx + 1) : nodeId;
    }

    private void ensurePlaceholderService(Map<String, TopologyNode> nodeMap, String ns, String svcName) {
        String nid = "svc:" + svcName;
        nodeMap.computeIfAbsent(nid, k -> TopologyNode.builder()
                .id(nid).label(svcName).plane("SERVICE").subType("MICROSERVICE").namespaceId(ns)
                .health("DOWN").meta(Map.of("healthy", 0, "total", 0)).build());
    }
}
