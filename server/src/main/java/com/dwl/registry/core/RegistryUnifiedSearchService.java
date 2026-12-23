package com.dwl.registry.core;

import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.HubModels.AiAsset;
import com.dwl.registry.model.HubModels.FeatureFlag;
import com.dwl.registry.model.HubModels.TrafficPolicy;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 星枢精简版 6 平面统一实时检索引擎（支撑 Ctrl+K 快速定位）。
 */
@Service
public class RegistryUnifiedSearchService {

    private final RegistryInstanceStore instanceStore;
    private final RegistryFrontendStore frontendStore;
    private final RegistryAiAssetStore aiAssetStore;
    private final RegistryConfigStore configStore;
    private final RegistryFeatureFlagStore flagStore;
    private final RegistryTrafficPolicyStore trafficStore;

    public RegistryUnifiedSearchService(RegistryInstanceStore instanceStore,
                                        RegistryFrontendStore frontendStore,
                                        RegistryAiAssetStore aiAssetStore,
                                        RegistryConfigStore configStore,
                                        RegistryFeatureFlagStore flagStore,
                                        RegistryTrafficPolicyStore trafficStore) {
        this.instanceStore = instanceStore;
        this.frontendStore = frontendStore;
        this.aiAssetStore = aiAssetStore;
        this.configStore = configStore;
        this.flagStore = flagStore;
        this.trafficStore = trafficStore;
    }

    public List<Map<String, Object>> search(String query, String namespaceId, int limit) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int cap = Math.max(1, Math.min(limit <= 0 ? 30 : limit, 100));
        String nsFilter = (namespaceId == null || namespaceId.isBlank()) ? "" : namespaceId.trim();
        List<Map<String, Object>> hits = new ArrayList<>();

        // 1. 后端微服务
        String effNs = nsFilter.isEmpty() ? "prod" : nsFilter;
        for (String svc : instanceStore.listServiceNames(effNs, "DEFAULT_GROUP")) {
            if (matches(q, svc)) {
                var snap = instanceStore.getSnapshot(effNs, "DEFAULT_GROUP", svc, false);
                String badge = snap == null ? "0/0" : snap.getHealthyCount() + "/" + snap.getTotalCount();
                hits.add(hit("SERVICE", "services", effNs, svc, svc, "后端微服务实时实例", badge));
                if (hits.size() >= cap) return hits;
            }
        }
        // 2. 前端微应用
        for (FrontendApp app : frontendStore.listApps(nsFilter, null, null)) {
            if (matches(q, app.getAppCode(), app.getAppName(), app.getEntryUrl())) {
                hits.add(hit("FRONTEND", "apps", app.getNamespaceId(), app.getAppCode(),
                        app.getAppName(), app.getAppCode() + " · " + app.getAppType(), app.getHealthStatus()));
                if (hits.size() >= cap) return hits;
            }
        }
        // 3. AI / MCP 资产
        for (AiAsset a : aiAssetStore.listAssets(nsFilter, null, null, null)) {
            if (matches(q, a.getAssetCode(), a.getAssetName(), a.getCapabilitiesJson(), a.getDescription())) {
                hits.add(hit("AI_ASSET", "apps", a.getNamespaceId(), a.getAssetCode(),
                        a.getAssetName(), a.getAssetType() + " · " + a.getProtocol(), a.getHealthStatus()));
                if (hits.size() >= cap) return hits;
            }
        }
        // 4. 动态配置
        for (ConfigEntry.Item c : configStore.listConfigs(nsFilter, null, null, true)) {
            if (matches(q, c.getDataId(), c.getGroupName(), c.getDescription())) {
                hits.add(hit("CONFIG", "configs", c.getNamespaceId(), c.getDataId(),
                        c.getDataId(), c.getNamespaceId() + "/" + c.getGroupName() + " · v" + c.getRevision(),
                        c.isEncrypted() ? "PQC" : "PLAIN"));
                if (hits.size() >= cap) return hits;
            }
        }
        // 5. 特性开关
        for (FeatureFlag f : flagStore.listFlags(nsFilter, null)) {
            if (matches(q, f.getFlagKey(), f.getFlagName(), f.getLinkedService())) {
                hits.add(hit("FLAG", "configs", f.getNamespaceId(), f.getFlagKey(),
                        f.getFlagName(), "特性开关 · " + f.getFlagKey(), f.getRolloutPercent() + "%"));
                if (hits.size() >= cap) return hits;
            }
        }
        // 6. 泳道/流量路由策略
        for (TrafficPolicy tp : trafficStore.listPolicies(nsFilter, null, null)) {
            if (matches(q, tp.getPolicyCode(), tp.getPolicyName(), tp.getServiceName(), tp.getPolicyType())) {
                hits.add(hit("TRAFFIC", "services", tp.getNamespaceId(), tp.getServiceName(),
                        tp.getPolicyName(), tp.getPolicyType() + " → " + tp.getServiceName(), "P" + tp.getPriority()));
                if (hits.size() >= cap) return hits;
            }
        }
        return hits;
    }

    private static boolean matches(String q, String... fields) {
        if (q.isEmpty()) return true;
        for (String f : fields) {
            if (f != null && f.toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    private static Map<String, Object> hit(String plane, String tab, String ns, String key,
                                           String title, String subtitle, String badge) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plane", plane);
        m.put("targetTab", tab);
        m.put("namespaceId", ns == null ? "" : ns);
        m.put("key", key);
        m.put("title", title);
        m.put("subtitle", subtitle);
        m.put("badge", badge == null ? "" : badge);
        return m;
    }
}
