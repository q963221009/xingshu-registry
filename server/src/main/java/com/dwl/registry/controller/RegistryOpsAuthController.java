package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAdminAuthService;
import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.RegistryClusterSync;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.core.RegistryFrontendStore;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryMetrics;
import com.dwl.registry.core.RegistryWsSessionHub;
import com.dwl.registry.grpc.RegistryGrpcServer;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.SecurityModels.RegistryUser;
import com.dwl.registry.security.RegistryAuditStore;
import com.dwl.registry.security.RegistryUserStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/ops")
public class RegistryOpsAuthController {

    private final RegistryProperties props;
    private final RegistryAdminAuthService adminAuth;
    private final RegistryUserStore userStore;
    private final RegistryAuditStore auditStore;
    private final RegistryInstanceStore instances;
    private final RegistryConfigStore configs;
    private final RegistryFrontendStore frontendStore;
    private final RegistryWsSessionHub sessionHub;
    private final RegistryClusterSync clusterSync;
    private final RegistryGrpcServer grpcServer;
    private final RegistryMetrics metrics;

    public RegistryOpsAuthController(RegistryProperties props,
                                     RegistryAdminAuthService adminAuth,
                                     RegistryUserStore userStore,
                                     RegistryAuditStore auditStore,
                                     RegistryInstanceStore instances,
                                     RegistryConfigStore configs,
                                     RegistryFrontendStore frontendStore,
                                     RegistryWsSessionHub sessionHub,
                                     RegistryClusterSync clusterSync,
                                     RegistryGrpcServer grpcServer,
                                     RegistryMetrics metrics) {
        this.props = props;
        this.adminAuth = adminAuth;
        this.userStore = userStore;
        this.auditStore = auditStore;
        this.instances = instances;
        this.configs = configs;
        this.frontendStore = frontendStore;
        this.sessionHub = sessionHub;
        this.clusterSync = clusterSync;
        this.grpcServer = grpcServer;
        this.metrics = metrics;
    }

    @PostMapping("/auth/login")
    public RegistryResult<Map<String, Object>> login(@RequestBody Map<String, String> body, ServerWebExchange ex) {
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        var out = adminAuth.loginWithAudit(body.get("username"), body.get("password"), ip);
        if (out.token() == null) {
            int code = out.lockedRemainingSec() > 0 ? 429 : 401;
            return RegistryResult.fail(code, out.error());
        }
        AuthPrincipal p = out.principal();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", out.token());
        data.put("username", p.username());
        data.put("displayName", p.displayName());
        data.put("roleCode", p.roleCode());
        data.put("allowedNamespaces", p.allowedNamespaces());
        data.put("pwdResetRequired", p.pwdResetRequired());
        data.put("expiresInSec", Math.max(300L, props.getAdminTokenTtlSec()));
        return RegistryResult.ok(data);
    }

    @GetMapping("/auth/me")
    public RegistryResult<Map<String, Object>> me(ServerWebExchange exchange) {
        AuthPrincipal p = exchange.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", p == null ? "" : p.username());
        m.put("displayName", p == null ? "" : p.displayName());
        m.put("roleCode", p == null ? "VIEWER" : p.roleCode());
        m.put("allowedNamespaces", p == null ? "" : p.allowedNamespaces());
        m.put("pwdResetRequired", p != null && p.pwdResetRequired());
        m.put("authSource", p == null ? "LOCAL" : p.authSource());
        m.put("appKey", p == null ? "" : p.appKey());
        m.put("nodeId", props.resolveNodeId());
        return RegistryResult.ok(m);
    }

    @PostMapping("/auth/change-password")
    public RegistryResult<Map<String, Object>> changePassword(@RequestBody Map<String, String> body, ServerWebExchange ex) {
        AuthPrincipal p = ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        RegistryUser updated = userStore.changeSelfPassword(p.username(), body.get("oldPassword"), body.get("newPassword"));
        String freshToken = adminAuth.issueToken(updated, null);
        auditStore.record(p.username(), p.roleCode(), ip, "AUTH", "CHANGE_PASSWORD", p.username(),
                "MEDIUM", "SUCCESS", "用户完成自主改密并刷新会话令牌");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", freshToken);
        data.put("pwdResetRequired", false);
        return RegistryResult.ok(data);
    }

    @PostMapping("/auth/logout")
    public RegistryResult<Map<String, Object>> logout(ServerWebExchange ex) {
        AuthPrincipal p = ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        adminAuth.logout(p, ip);
        return RegistryResult.ok(Map.of("loggedOut", true));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.dwl.registry.core.RegistryAiAssetStore aiAssetStore;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.dwl.registry.core.RegistryFeatureFlagStore flagStore;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.dwl.registry.core.RegistryTrafficPolicyStore trafficStore;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.dwl.registry.core.RegistryTraceTopologyService traceTopologyService;

    @GetMapping("/overview")
    public RegistryResult<Map<String, Object>> overview() {
        Map<String, Object> snap = metrics.snapshot(
                sessionHub.activeSessionCount(),
                instances.countServices(),
                instances.countInstances(),
                instances.countHealthyInstances(),
                configs.countConfigs()
        );
        snap.put("nodeId", props.resolveNodeId());
        snap.put("grpcRunning", grpcServer.isRunning());
        snap.put("grpcPort", grpcServer.getBoundPort());
        snap.put("dbReady", configs.isDbReady());
        snap.put("clusterSyncActive", clusterSync.isRunning());
        snap.put("clusterMode", clusterSync.isRunning() ? "CLUSTER" : "STANDALONE");
        snap.put("pushCoalesceMs", props.getPushCoalesceMs());
        snap.put("defaultProtectThreshold", props.getDefaultProtectThreshold());
        snap.put("frontendAppCount", frontendStore.countApps());
        snap.put("frontendHealthyCount", frontendStore.countHealthyApps());
        snap.put("aiAssetCount", aiAssetStore == null ? 0 : aiAssetStore.countAssets());
        long aiHealthyCount = 0;
        if (aiAssetStore != null) {
            for (var a : aiAssetStore.listAssets(null, null, null, null)) {
                if (a.isEnabled() && "HEALTHY".equalsIgnoreCase(a.getHealthStatus())) {
                    aiHealthyCount++;
                }
            }
        }
        snap.put("aiHealthyCount", aiHealthyCount);
        snap.put("featureFlagCount", flagStore == null ? 0 : flagStore.listFlags(null, null).size());
        snap.put("trafficPolicyCount", trafficStore == null ? 0 : trafficStore.listPolicies(null, null, null).size());
        snap.put("observedTraceEdgeCount", traceTopologyService == null ? 0 : traceTopologyService.countEdges());
        long abnormalSvcCount = 0;
        for (Map<String, Object> svc : instances.listServices(null, null)) {
            int total = svc.get("totalCount") instanceof Number n ? n.intValue() : 0;
            int healthy = svc.get("healthyCount") instanceof Number n ? n.intValue() : 0;
            boolean prot = Boolean.TRUE.equals(svc.get("protectTriggered"));
            if (total == 0 || healthy < total || prot) {
                abnormalSvcCount++;
            }
        }
        snap.put("abnormalServiceCount", abnormalSvcCount);
        snap.put("userCount", userStore.countUsers());
        snap.put("encryptedConfigCount", configs.countEncryptedConfigs());
        snap.put("pqcEnabled", true);
        snap.put("pqcMode", props.isStrictPqcOnly() ? "STRICT_PQC_ONLY" : "DUAL_TRACK");
        List<Map<String, Object>> nodes = clusterSync.listClusterNodes();
        int totalStreams = 0;
        for (Map<String, Object> n : nodes) {
            Object v = n.get("activeGrpcStreams");
            if (v instanceof Number num) totalStreams += num.intValue();
        }
        snap.put("clusterNodes", nodes);
        snap.put("clusterNodeCount", nodes.size());
        snap.put("clusterTotalGrpcStreams", totalStreams);
        return RegistryResult.ok(snap);
    }

    @GetMapping("/cluster/nodes")
    public RegistryResult<List<Map<String, Object>>> clusterNodes() {
        return RegistryResult.ok(clusterSync.listClusterNodes());
    }

    @GetMapping("/namespaces")
    public RegistryResult<List<ConfigEntry.Namespace>> listNamespaces() {
        return RegistryResult.ok(configs.listNamespaces(instances));
    }

    @PostMapping("/namespaces")
    public RegistryResult<ConfigEntry.Namespace> createNamespace(@RequestBody Map<String, String> body, ServerWebExchange ex) {
        AuthPrincipal p = ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        ConfigEntry.Namespace created = configs.createNamespace(
                body.get("namespaceId"), body.get("namespaceName"), body.get("description"));
        auditStore.record(p.username(), p.roleCode(), ip, "CONFIG", "NAMESPACE_CREATE",
                created.getNamespaceId(), "MEDIUM", "SUCCESS", "保存命名空间 " + created.getNamespaceName());
        return RegistryResult.ok(created);
    }

    @DeleteMapping("/namespaces")
    public RegistryResult<Map<String, Object>> deleteNamespace(@RequestParam String namespaceId, ServerWebExchange ex) {
        AuthPrincipal p = ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        boolean deleted = configs.deleteNamespace(namespaceId, instances);
        auditStore.record(p.username(), p.roleCode(), ip, "CONFIG", "NAMESPACE_DELETE",
                namespaceId, "HIGH", "SUCCESS", "删除自定义命名空间 deleted=" + deleted);
        return RegistryResult.ok(Map.of("deleted", deleted));
    }
}
