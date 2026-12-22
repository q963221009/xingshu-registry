package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.ServiceSnapshot;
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
@RequestMapping("/v1/ops/services")
public class RegistryOpsServiceController {

    private final RegistryInstanceStore instances;
    private final RegistryAuditStore auditStore;

    public RegistryOpsServiceController(RegistryInstanceStore instances, RegistryAuditStore auditStore) {
        this.instances = instances;
        this.auditStore = auditStore;
    }

    @GetMapping
    public RegistryResult<List<Map<String, Object>>> listServices(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String keyword) {
        return RegistryResult.ok(instances.listServices(namespaceId, keyword));
    }

    @GetMapping("/instances")
    public RegistryResult<ServiceSnapshot> listInstances(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String serviceName) {
        return RegistryResult.ok(instances.getSnapshot(namespaceId, groupName, serviceName, false));
    }

    @PutMapping("/instances/govern")
    public RegistryResult<RegistryInstance> governInstance(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        String ns = str(body.get("namespaceId"), "public");
        checkNs(ex, ns);
        String grp = str(body.get("groupName"), "DEFAULT_GROUP");
        String svc = str(body.get("serviceName"), "");
        String iid = str(body.get("instanceId"), "");
        Boolean enabled = body.get("enabled") instanceof Boolean b ? b : null;
        Double weight = body.get("weight") instanceof Number n ? n.doubleValue() : null;
        @SuppressWarnings("unchecked")
        Map<String, String> meta = body.get("metadata") instanceof Map<?, ?> m ? (Map<String, String>) m : null;

        RegistryInstance updated = instances.updateGovernance(ns, grp, svc, iid, enabled, weight, meta);
        if (updated == null) {
            return RegistryResult.fail(404, "实例不存在: " + iid);
        }
        audit(ex, "INSTANCE_GOVERN", ns + "/" + svc + "/" + iid, "MEDIUM",
                "实例治理 enabled=" + updated.isEnabled() + ", weight=" + updated.getWeight());
        return RegistryResult.ok(updated);
    }

    @PostMapping("/instances/batch-govern")
    public RegistryResult<Map<String, Object>> batchGovernInstances(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        String ns = str(body.get("namespaceId"), "public");
        checkNs(ex, ns);
        String grp = str(body.get("groupName"), "DEFAULT_GROUP");
        String svc = str(body.get("serviceName"), "");
        Boolean enabled = body.get("enabled") instanceof Boolean b ? b : null;
        Double weight = body.get("weight") instanceof Number n ? n.doubleValue() : null;
        int updated = 0;
        Object rawIds = body.get("instanceIds");
        if (rawIds instanceof List<?> list) {
            for (Object idObj : list) {
                String iid = str(idObj, "");
                if (iid.isEmpty()) continue;
                if (instances.updateGovernance(ns, grp, svc, iid, enabled, weight, null) != null) {
                    updated++;
                }
            }
        }
        audit(ex, "INSTANCE_BATCH_GOVERN", ns + "/" + svc + " (" + updated + ")", "HIGH",
                "批量治理实例 count=" + updated + ", enabled=" + enabled + ", weight=" + weight);
        return RegistryResult.ok(Map.of("updated", updated));
    }

    @DeleteMapping("/instances")
    public RegistryResult<Map<String, Object>> evictInstance(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String serviceName,
            @RequestParam String instanceId,
            ServerWebExchange ex) {
        checkNs(ex, namespaceId);
        boolean ok = instances.deregister(namespaceId, groupName, serviceName, instanceId, false);
        audit(ex, "INSTANCE_EVICT", namespaceId + "/" + serviceName + "/" + instanceId, "HIGH", "强制摘除实例 evicted=" + ok);
        return RegistryResult.ok(Map.of("evicted", ok));
    }

    @PostMapping("/protect-threshold")
    public RegistryResult<Map<String, Object>> updateProtectThreshold(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        String ns = str(body.get("namespaceId"), "public");
        checkNs(ex, ns);
        String grp = str(body.get("groupName"), "DEFAULT_GROUP");
        String svc = str(body.get("serviceName"), "");
        double threshold = body.get("threshold") instanceof Number n ? n.doubleValue() : 0.30d;
        instances.setProtectThreshold(ns, grp, svc, threshold);
        audit(ex, "SERVICE_PROTECT_THRESHOLD", ns + "/" + svc, "MEDIUM", "调整推空保护阈值 threshold=" + threshold);
        return RegistryResult.ok(Map.of("serviceName", svc, "threshold", threshold));
    }

    private static void checkNs(ServerWebExchange ex, String ns) {
        AuthPrincipal p = ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        if (p != null && !p.allowsNamespace(ns)) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + ns);
        }
    }

    private void audit(ServerWebExchange ex, String act, String tgt, String risk, String det) {
        AuthPrincipal p = ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        auditStore.record(p == null ? "" : p.username(), p == null ? "" : p.roleCode(), ip, "SERVICE", act, tgt, risk, "SUCCESS", det);
    }

    private static String str(Object v, String fallback) {
        if (v == null) return fallback;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? fallback : s;
    }
}
