package com.dwl.registry.controller;

import com.dwl.registry.core.RegistryClusterSync;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.core.RegistryFrontendStore;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import com.dwl.registry.model.ServiceSnapshot;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/data")
public class RegistryDataController {

    private final RegistryInstanceStore instances;
    private final RegistryConfigStore configs;
    private final RegistryFrontendStore frontendStore;
    private final RegistryClusterSync clusterSync;

    public RegistryDataController(RegistryInstanceStore instances,
                                  RegistryConfigStore configs,
                                  RegistryFrontendStore frontendStore,
                                  RegistryClusterSync clusterSync) {
        this.instances = instances;
        this.configs = configs;
        this.frontendStore = frontendStore;
        this.clusterSync = clusterSync;
    }

    @PostMapping("/instances/register")
    public RegistryResult<RegistryInstance> register(@RequestBody RegistryInstance body) {
        return RegistryResult.ok(instances.register(body, false));
    }

    @PostMapping("/instances/heartbeat")
    public RegistryResult<Map<String, Object>> heartbeat(@RequestBody RegistryInstance body) {
        boolean ok = instances.heartbeat(
                body.getNamespaceId(), body.getGroupName(), body.getServiceName(), body.getInstanceId());
        return RegistryResult.ok(Map.of("renewed", ok));
    }

    @DeleteMapping("/instances")
    public RegistryResult<Map<String, Object>> deregister(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String serviceName,
            @RequestParam String instanceId) {
        boolean ok = instances.deregister(namespaceId, groupName, serviceName, instanceId, false);
        return RegistryResult.ok(Map.of("removed", ok));
    }

    @GetMapping("/instances")
    public RegistryResult<ServiceSnapshot> discover(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String serviceName,
            @RequestParam(defaultValue = "true") boolean healthyOnly) {
        return RegistryResult.ok(instances.getSnapshot(namespaceId, groupName, serviceName, healthyOnly));
    }

    @GetMapping("/services")
    public RegistryResult<List<String>> serviceNames(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName) {
        return RegistryResult.ok(instances.listServiceNames(namespaceId, groupName));
    }

    @GetMapping("/configs")
    public RegistryResult<ConfigEntry.Item> fetchConfig(
            @RequestParam(defaultValue = "public") String namespaceId,
            @RequestParam(defaultValue = "DEFAULT_GROUP") String groupName,
            @RequestParam String dataId) {
        ConfigEntry.Item item = configs.getConfig(namespaceId, groupName, dataId);
        if (item == null) {
            return RegistryResult.fail(404, "配置不存在: " + dataId);
        }
        return RegistryResult.ok(item);
    }

    @PostMapping("/configs/publish")
    public RegistryResult<ConfigEntry.Item> publishConfig(@RequestBody Map<String, Object> body) {
        String ns = String.valueOf(body.getOrDefault("namespaceId", "prod"));
        String grp = String.valueOf(body.getOrDefault("groupName", "DEFAULT_GROUP"));
        String did = String.valueOf(body.getOrDefault("dataId", ""));
        String content = String.valueOf(body.getOrDefault("content", ""));
        String type = String.valueOf(body.getOrDefault("contentType", ""));
        String op = String.valueOf(body.getOrDefault("operator", "service-client"));
        boolean encrypted = Boolean.TRUE.equals(body.get("encrypted"));
        return RegistryResult.ok(configs.publishConfig(ns, grp, did, content, type, "服务数据面发布", "内部服务发布", op, encrypted));
    }

    @PostMapping("/configs/check")
    public RegistryResult<List<Map<String, Object>>> checkMd5(@RequestBody List<Map<String, String>> items) {
        List<Map<String, Object>> changed = new ArrayList<>();
        if (items != null) {
            for (Map<String, String> req : items) {
                String ns = req.getOrDefault("namespaceId", "public");
                String grp = req.getOrDefault("groupName", "DEFAULT_GROUP");
                String did = req.get("dataId");
                String clientMd5 = req.getOrDefault("md5", "");
                if (did == null || did.isBlank()) continue;
                ConfigEntry.Item cur = configs.getConfig(ns, grp, did);
                String serverMd5 = cur == null ? "" : cur.getMd5();
                if (!serverMd5.equals(clientMd5)) {
                    Map<String, Object> diff = new LinkedHashMap<>();
                    diff.put("namespaceId", ns);
                    diff.put("groupName", grp);
                    diff.put("dataId", did);
                    diff.put("md5", serverMd5);
                    diff.put("revision", cur == null ? 0L : cur.getRevision());
                    diff.put("deleted", cur == null);
                    changed.add(diff);
                }
            }
        }
        return RegistryResult.ok(changed);
    }

    @GetMapping("/frontend/manifest")
    public RegistryResult<List<Map<String, Object>>> frontendManifest(
            @RequestParam(defaultValue = "prod") String namespaceId,
            @RequestParam(required = false) String appType,
            @RequestParam(required = false) String tenantCode) {
        return RegistryResult.ok(frontendStore.resolveManifest(namespaceId, appType, tenantCode));
    }

    @PostMapping("/frontend/register")
    public RegistryResult<FrontendApp> registerFrontend(@RequestBody FrontendApp body) {
        return RegistryResult.ok(frontendStore.upsert(body, "ci-register"));
    }

    /**
     * 数据面集群节点自动发现端点：供集群内/外客户端动态识别当前所有在线 dwl-registry 节点（1/2/3/N 节点自适应）。
     */
    @GetMapping("/cluster/nodes")
    public RegistryResult<List<Map<String, Object>>> clusterNodes() {
        return RegistryResult.ok(clusterSync.listClusterEndpoints());
    }
}
