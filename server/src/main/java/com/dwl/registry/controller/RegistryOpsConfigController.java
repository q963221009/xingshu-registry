package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.core.RegistryWsSessionHub;
import com.dwl.registry.model.ConfigEntry;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/ops/configs")
public class RegistryOpsConfigController {

    private final RegistryConfigStore configs;
    private final RegistryWsSessionHub sessionHub;
    private final RegistryAuditStore auditStore;

    public RegistryOpsConfigController(RegistryConfigStore configs,
                                       RegistryWsSessionHub sessionHub,
                                       RegistryAuditStore auditStore) {
        this.configs = configs;
        this.sessionHub = sessionHub;
        this.auditStore = auditStore;
    }

    @GetMapping
    public RegistryResult<List<ConfigEntry.Item>> list(
            @RequestParam(required = false) String namespaceId,
            @RequestParam(required = false) String groupName,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "true") boolean maskSensitive) {
        List<ConfigEntry.Item> items = configs.listConfigs(namespaceId, groupName, keyword, maskSensitive);
        for (ConfigEntry.Item it : items) {
            it.setWatcherCount(sessionHub.configWatcherCount(it.getNamespaceId(), it.getGroupName(), it.getDataId()));
            var gray = configs.getGrayConfig(it.getNamespaceId(), it.getGroupName(), it.getDataId());
            if (gray != null && gray.isEnabled()) {
                it.setHasGray(true);
                it.setGrayName(gray.getGrayName());
            }
        }
        return RegistryResult.ok(items);
    }

    @GetMapping("/detail")
    public RegistryResult<Map<String, Object>> detail(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId,
            @RequestParam(defaultValue = "false") boolean maskSensitive,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        boolean forceMask = maskSensitive || (p != null && !p.canWrite());
        ConfigEntry.Item item = configs.getConfig(namespaceId, groupName, dataId);
        if (item == null) {
            return RegistryResult.fail(404, "配置不存在: " + dataId);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", item.getId());
        out.put("namespaceId", item.getNamespaceId());
        out.put("groupName", item.getGroupName());
        out.put("dataId", item.getDataId());
        out.put("content", forceMask ? RegistryConfigStore.maskSensitiveText(item.getContent()) : item.getContent());
        out.put("contentType", item.getContentType());
        out.put("md5", item.getMd5());
        out.put("revision", item.getRevision());
        out.put("encrypted", item.isEncrypted());
        out.put("description", item.getDescription());
        out.put("updateBy", item.getUpdateBy());
        out.put("updateTime", item.getUpdateTime());
        out.put("watcherCount", sessionHub.configWatcherCount(namespaceId, groupName, dataId));
        return RegistryResult.ok(out);
    }

    @PostMapping("/publish")
    public RegistryResult<ConfigEntry.Item> publish(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.get("namespaceId"), "public");
        checkNamespace(p, ns);
        boolean encrypted = Boolean.TRUE.equals(body.get("encrypted"));
        ConfigEntry.Item saved = configs.publishConfig(
                ns,
                str(body.get("groupName"), "DEFAULT_GROUP"),
                str(body.get("dataId"), ""),
                str(body.get("content"), ""),
                str(body.get("contentType"), "yaml"),
                str(body.get("description"), ""),
                str(body.get("changeSummary"), ""),
                p.username(),
                encrypted
        );
        audit(ex, "CONFIG_PUBLISH", saved.getNamespaceId() + "/" + saved.getDataId(),
                encrypted ? "HIGH" : "MEDIUM",
                "发布配置 v" + saved.getRevision() + (encrypted ? " [ML-KEM-768 抗量子加密落库]" : ""));
        return RegistryResult.ok(saved);
    }

    @DeleteMapping
    public RegistryResult<Map<String, Object>> delete(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        checkNamespace(p, namespaceId);
        boolean ok = configs.deleteConfig(namespaceId, groupName, dataId, p.username());
        audit(ex, "CONFIG_DELETE", namespaceId + "/" + dataId, "HIGH", "删除配置 deleted=" + ok);
        return RegistryResult.ok(Map.of("deleted", ok));
    }

    @GetMapping("/history")
    public RegistryResult<List<ConfigEntry.History>> history(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId,
            @RequestParam(defaultValue = "30") int limit) {
        return RegistryResult.ok(configs.listHistory(namespaceId, groupName, dataId, limit));
    }

    @PostMapping("/rollback")
    public RegistryResult<ConfigEntry.Item> rollback(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.get("namespaceId"), "public");
        checkNamespace(p, ns);
        String grp = str(body.get("groupName"), "DEFAULT_GROUP");
        String did = str(body.get("dataId"), "");
        long rev = body.get("targetRevision") instanceof Number n ? n.longValue() : 0L;
        ConfigEntry.Item res = configs.rollbackConfig(ns, grp, did, rev, p.username());
        audit(ex, "CONFIG_ROLLBACK", ns + "/" + did, "HIGH", "回滚至历史版本 v" + rev + " -> 新版本 v" + res.getRevision());
        return RegistryResult.ok(res);
    }

    @PostMapping("/batch-import")
    public RegistryResult<Map<String, Object>> batchImport(
            @RequestBody List<Map<String, Object>> items, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        int imported = 0;
        if (items != null) {
            for (Map<String, Object> it : items) {
                String did = str(it.get("dataId"), "");
                if (did.isBlank()) continue;
                String ns = str(it.get("namespaceId"), "public");
                checkNamespace(p, ns);
                boolean enc = Boolean.TRUE.equals(it.get("encrypted"));
                configs.publishConfig(
                        ns,
                        str(it.get("groupName"), "DEFAULT_GROUP"),
                        did,
                        str(it.get("content"), ""),
                        str(it.get("contentType"), ""),
                        str(it.get("description"), "批量导入"),
                        "控制台批量导入",
                        p.username(),
                        enc
                );
                imported++;
            }
        }
        audit(ex, "CONFIG_BATCH_IMPORT", "count=" + imported, "MEDIUM", "批量导入并发布 " + imported + " 项配置");
        return RegistryResult.ok(Map.of("imported", imported));
    }

    @PostMapping("/clone")
    public RegistryResult<Map<String, Object>> cloneConfigs(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String targetNs = str(body.get("targetNamespaceId"), "public").trim();
        String targetGrp = str(body.get("targetGroupName"), "").trim();
        String policy = str(body.get("policy"), "SKIP").trim().toUpperCase();
        Boolean forceEncrypt = body.get("encrypted") instanceof Boolean b ? b : null;
        checkNamespace(p, targetNs);

        int cloned = 0;
        int skipped = 0;
        Object rawItems = body.get("items");
        if (rawItems instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) continue;
                String srcNs = str(m.get("namespaceId"), "public").trim();
                String srcGrp = str(m.get("groupName"), "DEFAULT_GROUP").trim();
                String did = str(m.get("dataId"), "").trim();
                if (did.isEmpty()) continue;
                ConfigEntry.Item src = configs.getConfig(srcNs, srcGrp, did);
                if (src == null) continue;
                String dstGrp = targetGrp.isEmpty() ? src.getGroupName() : targetGrp;
                ConfigEntry.Item existing = configs.getConfig(targetNs, dstGrp, did);
                if (existing != null && "SKIP".equals(policy)) {
                    skipped++;
                    continue;
                }
                boolean enc = forceEncrypt != null ? forceEncrypt : src.isEncrypted();
                configs.publishConfig(
                        targetNs, dstGrp, did,
                        src.getContent(), src.getContentType(),
                        src.getDescription(),
                        "从 " + srcNs + "/" + srcGrp + " 克隆",
                        p.username(), enc
                );
                cloned++;
            }
        }
        audit(ex, "CONFIG_CLONE", targetNs + " (cloned=" + cloned + ", skipped=" + skipped + ")", "HIGH",
                "跨空间克隆配置 targetNs=" + targetNs + ", policy=" + policy + ", cloned=" + cloned + ", skipped=" + skipped);
        return RegistryResult.ok(Map.of("cloned", cloned, "skipped", skipped));
    }

    @PostMapping("/batch-delete")
    public RegistryResult<Map<String, Object>> batchDelete(@RequestBody List<Map<String, Object>> items, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        int deleted = 0;
        if (items != null) {
            for (Map<String, Object> it : items) {
                String ns = str(it.get("namespaceId"), "public").trim();
                String grp = str(it.get("groupName"), "DEFAULT_GROUP").trim();
                String did = str(it.get("dataId"), "").trim();
                if (did.isEmpty()) continue;
                checkNamespace(p, ns);
                if (configs.deleteConfig(ns, grp, did, p.username())) {
                    deleted++;
                }
            }
        }
        audit(ex, "CONFIG_BATCH_DELETE", "count=" + deleted, "HIGH", "批量删除 " + deleted + " 项配置");
        return RegistryResult.ok(Map.of("deleted", deleted));
    }

    // ==================== v1.0.1 配置灰度双轨发布与实时监听一致性矩阵 ====================

    @GetMapping("/gray")
    public RegistryResult<com.dwl.registry.model.HubModels.ConfigGray> getGray(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        var gray = configs.getGrayConfig(namespaceId, groupName, dataId);
        if (gray != null && p != null && !p.canWrite()) {
            gray = gray.toBuilder().content(RegistryConfigStore.maskSensitiveText(gray.getContent())).build();
        }
        return RegistryResult.ok(gray);
    }

    @PostMapping("/gray")
    public RegistryResult<com.dwl.registry.model.HubModels.ConfigGray> publishGray(
            @RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.get("namespaceId"), "public");
        checkNamespace(p, ns);
        String grp = str(body.get("groupName"), "DEFAULT_GROUP");
        String did = str(body.get("dataId"), "");
        boolean enc = Boolean.TRUE.equals(body.get("encrypted"));
        var saved = configs.publishGrayConfig(
                ns, grp, did,
                str(body.get("grayName"), "canary"),
                str(body.get("grayRuleType"), "IP_OR_LANE"),
                str(body.get("grayRuleExpr"), ""),
                str(body.get("content"), ""),
                str(body.get("contentType"), "yaml"),
                p.username(), enc);
        audit(ex, "CONFIG_GRAY_PUBLISH", ns + "/" + did, "HIGH",
                "发布配置灰度 [" + saved.getGrayName() + "] rule=" + saved.getGrayRuleExpr());
        return RegistryResult.ok(saved);
    }

    @PostMapping("/gray/promote")
    public RegistryResult<ConfigEntry.Item> promoteGray(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String ns = str(body.get("namespaceId"), "public");
        checkNamespace(p, ns);
        String grp = str(body.get("groupName"), "DEFAULT_GROUP");
        String did = str(body.get("dataId"), "");
        ConfigEntry.Item formal = configs.promoteGrayToFormal(ns, grp, did, p.username());
        audit(ex, "CONFIG_GRAY_PROMOTE", ns + "/" + did, "HIGH", "配置灰度一键转全量 -> v" + formal.getRevision());
        return RegistryResult.ok(formal);
    }

    @DeleteMapping("/gray")
    public RegistryResult<Map<String, Object>> stopGray(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId,
            ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        checkNamespace(p, namespaceId);
        boolean ok = configs.stopGrayConfig(namespaceId, groupName, dataId);
        audit(ex, "CONFIG_GRAY_STOP", namespaceId + "/" + dataId, "MEDIUM", "中止配置灰度 stopped=" + ok);
        return RegistryResult.ok(Map.of("stopped", ok));
    }

    @GetMapping("/watchers")
    public RegistryResult<Map<String, Object>> listWatchers(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId) {
        ConfigEntry.Item formal = configs.getConfig(namespaceId, groupName, dataId);
        String serverMd5 = formal == null ? "" : formal.getMd5();
        var watchers = sessionHub.listConfigWatchers(namespaceId, groupName, dataId, serverMd5);
        long synced = watchers.stream().filter(w -> "SYNCED".equals(w.getSyncState())).count();
        long drifted = watchers.stream().filter(w -> "DRIFTED".equals(w.getSyncState())).count();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dataId", dataId);
        out.put("serverMd5", serverMd5);
        out.put("revision", formal == null ? 0L : formal.getRevision());
        out.put("totalWatchers", watchers.size());
        out.put("syncedCount", synced);
        out.put("driftedCount", drifted);
        out.put("watchers", watchers);
        return RegistryResult.ok(out);
    }

    private static AuthPrincipal principal(ServerWebExchange ex) {
        return ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
    }

    private static void checkNamespace(AuthPrincipal p, String ns) {
        if (p != null && !p.allowsNamespace(ns)) {
            throw new IllegalArgumentException("当前账号无权操作命名空间: " + ns);
        }
    }

    private void audit(ServerWebExchange ex, String act, String tgt, String risk, String det) {
        AuthPrincipal p = principal(ex);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        auditStore.record(p == null ? "" : p.username(), p == null ? "" : p.roleCode(), ip, "CONFIG", act, tgt, risk, "SUCCESS", det);
    }

    private static String str(Object o, String fallback) {
        if (o == null) return fallback;
        return String.valueOf(o);
    }
}
