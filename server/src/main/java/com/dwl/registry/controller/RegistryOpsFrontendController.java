package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.core.RegistryFrontendStore;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import com.dwl.registry.security.RegistryAuditStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/ops/frontend")
public class RegistryOpsFrontendController {

    private final RegistryFrontendStore frontendStore;
    private final RegistryAuditStore auditStore;

    public RegistryOpsFrontendController(RegistryFrontendStore frontendStore, RegistryAuditStore auditStore) {
        this.frontendStore = frontendStore;
        this.auditStore = auditStore;
    }

    @GetMapping("/apps")
    public RegistryResult<List<FrontendApp>> listApps(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String appType,
            @RequestParam(required = false) String keyword) {
        return RegistryResult.ok(frontendStore.listApps(namespaceId, appType, keyword));
    }

    @PostMapping("/apps")
    public RegistryResult<FrontendApp> upsertApp(@RequestBody FrontendApp body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        if (p != null && !p.allowsNamespace(body.getNamespaceId())) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + body.getNamespaceId());
        }
        FrontendApp saved = frontendStore.upsert(body, p == null ? "ops" : p.username());
        audit(ex, "FRONTEND_UPSERT", saved.getNamespaceId() + "/" + saved.getAppCode(), "MEDIUM",
                "注册/更新前端应用 version=" + saved.getVersion() + ", type=" + saved.getAppType());
        return RegistryResult.ok(saved);
    }

    @PutMapping("/apps/toggle")
    public RegistryResult<FrontendApp> toggleApp(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = String.valueOf(body.getOrDefault("namespaceId", "prod"));
        String code = String.valueOf(body.getOrDefault("appCode", ""));
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        if (p != null && !p.allowsNamespace(ns)) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + ns);
        }
        FrontendApp updated = frontendStore.setEnabled(ns, code, enabled, p == null ? "ops" : p.username());
        audit(ex, enabled ? "FRONTEND_ENABLE" : "FRONTEND_DISABLE", ns + "/" + code, "HIGH",
                enabled ? "恢复前端应用上线" : "摘流前端应用进入维护态");
        return RegistryResult.ok(updated);
    }

    @PostMapping("/apps/probe")
    public RegistryResult<FrontendApp> probeOne(@RequestBody Map<String, String> body) {
        String ns = body.getOrDefault("namespaceId", "prod");
        String code = body.getOrDefault("appCode", "");
        return RegistryResult.ok(frontendStore.probeNow(ns, code));
    }

    @PostMapping("/apps/probe-all")
    public RegistryResult<Map<String, Object>> probeAll(@RequestParam(required = false) String namespaceId) {
        List<FrontendApp> apps = frontendStore.listApps(namespaceId, null, null);
        int checked = 0;
        int healthy = 0;
        for (FrontendApp a : apps) {
            if (!a.isEnabled()) continue;
            FrontendApp res = frontendStore.probeNow(a.getNamespaceId(), a.getAppCode());
            checked++;
            if ("HEALTHY".equals(res.getHealthStatus())) healthy++;
        }
        return RegistryResult.ok(Map.of("checked", checked, "healthy", healthy));
    }

    @PostMapping("/apps/seed-dwl")
    public RegistryResult<Map<String, Object>> seedDwl(@RequestParam(defaultValue = "prod") String namespaceId,
                                                       ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        if (p != null && !p.allowsNamespace(namespaceId)) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + namespaceId);
        }
        int cnt = frontendStore.seedDwlPanoramicCatalog(namespaceId, p == null ? "ops" : p.username());
        audit(ex, "FRONTEND_SEED_DWL", namespaceId, "MEDIUM", "一键导入 DWL 全景前端名册 " + cnt + " 项");
        return RegistryResult.ok(Map.of("seeded", cnt));
    }

    @GetMapping("/manifest")
    public RegistryResult<List<Map<String, Object>>> previewManifest(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam(required = false) String appType,
            @RequestParam(required = false) String tenantCode) {
        return RegistryResult.ok(frontendStore.resolveManifest(namespaceId, appType, tenantCode));
    }

    @DeleteMapping("/apps")
    public RegistryResult<Map<String, Object>> deleteApp(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam String appCode,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        if (p != null && !p.allowsNamespace(namespaceId)) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + namespaceId);
        }
        boolean ok = frontendStore.delete(namespaceId, appCode);
        audit(ex, "FRONTEND_DELETE", namespaceId + "/" + appCode, "HIGH", "删除前端应用注册记录");
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    private static AuthPrincipal principal(ServerWebExchange ex) {
        return ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
    }

    private void audit(ServerWebExchange ex, String act, String tgt, String risk, String det) {
        AuthPrincipal p = principal(ex);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        auditStore.record(p == null ? "" : p.username(), p == null ? "" : p.roleCode(), ip, "FRONTEND", act, tgt, risk, "SUCCESS", det);
    }
}
