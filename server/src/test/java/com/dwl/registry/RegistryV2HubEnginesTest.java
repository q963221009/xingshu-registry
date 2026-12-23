package com.dwl.registry;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.*;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.HubModels.*;
import com.dwl.registry.model.RegistryInstance;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 星枢精简核心引擎集成单元测试：
 * 1. 配置灰度双轨（IP / 泳道命中 + 一键转全量）+ 监听客户端 MD5 一致性矩阵；
 * 2. AI/MCP 资产注册、按能力标签与租户灰度发现、SSRF 拦截；
 * 3. OpenFeature 特性开关条件规则与 SHA-256 确定性放量分桶；
 * 4. 实时泳道/流量路由策略；
 * 5. 四维全域依赖拓扑与 BFS 爆炸半径推演。
 */
class RegistryV2HubEnginesTest {

    @Test
    void coreHubLifecycle_configGray_aiAssets_flags_traffic_andBlastRadius() {
        RegistryProperties props = new RegistryProperties();
        props.setAdminJwtSecret("xingshu-v2-hub-test-master-secret-32bytes!");
        props.setClusterSyncEnabled(false);

        ObjectMapper mapper = new ObjectMapper();
        RegistryMetrics metrics = new RegistryMetrics();
        PushCoalescer coalescer = new PushCoalescer(props, metrics);

        try {
            RegistryInstanceStore instances = new RegistryInstanceStore(props, metrics, coalescer, mapper);
            RegistryWsSessionHub sessionHub = new RegistryWsSessionHub(instances, coalescer, metrics, mapper);
            RegistryClusterSync clusterSync = new RegistryClusterSync(props, instances, sessionHub, mapper, emptyProvider());
            RegistryConfigStore configs = new RegistryConfigStore(props, metrics, sessionHub, clusterSync, emptyProvider());
            RegistryFrontendStore frontends = new RegistryFrontendStore(props, instances, emptyProvider());
            RegistryAiAssetStore aiAssets = new RegistryAiAssetStore(props, instances, emptyProvider(), mapper);
            RegistryFeatureFlagStore flags = new RegistryFeatureFlagStore(props, emptyProvider(), mapper);
            RegistryTrafficPolicyStore traffic = new RegistryTrafficPolicyStore(props, instances, emptyProvider(), mapper);
            RegistryTopologyAndBlastRadiusService topology = new RegistryTopologyAndBlastRadiusService(
                    instances, configs, frontends, aiAssets, flags, traffic, sessionHub);

            // 1. 注册微服务实例 + 绑定 gRPC 会话与配置 MD5 一致性追踪
            RegistryInstance inst = instances.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("order-service")
                    .ip("10.20.0.8").port(8080).metadata(Map.of("lane", "canary")).build(), false);
            sessionHub.registerGrpcSession("sess-1", noopObserver());
            sessionHub.bindClientIdentity("sess-1", inst);

            ConfigEntry.Item formal = configs.publishConfig("prod", "DEFAULT_GROUP", "order-service-prod.yml",
                    "app:\n  mode: formal\n", "yaml", "订单服务配置", "init", "admin");
            sessionHub.watchConfig("sess-1", ConfigEntry.buildConfigKey("prod", "DEFAULT_GROUP", "order-service-prod.yml"), formal.getMd5());

            List<ConfigWatcherInfo> watchers = sessionHub.listConfigWatchers("prod", "DEFAULT_GROUP", "order-service-prod.yml", formal.getMd5());
            assertEquals(1, watchers.size());
            assertEquals("SYNCED", watchers.get(0).getSyncState());
            assertEquals("10.20.0.8", watchers.get(0).getClientIp());

            // 2. 配置灰度发布
            ConfigGray gray = configs.publishGrayConfig("prod", "DEFAULT_GROUP", "order-service-prod.yml",
                    "canary-v2", "IP_OR_LANE", "lane:canary,ip:10.20.0.8",
                    "app:\n  mode: canary\n", "yaml", "admin", false);
            assertNotNull(gray);

            ConfigEntry.Item hitGray = configs.getConfigForClient("prod", "DEFAULT_GROUP", "order-service-prod.yml", "10.20.0.8", "canary");
            assertTrue(hitGray.isGrayHit());
            assertTrue(hitGray.getContent().contains("canary"));

            ConfigEntry.Item missGray = configs.getConfigForClient("prod", "DEFAULT_GROUP", "order-service-prod.yml", "10.20.0.99", "stable");
            assertFalse(missGray.isGrayHit());
            assertTrue(missGray.getContent().contains("formal"));

            ConfigEntry.Item promoted = configs.promoteGrayToFormal("prod", "DEFAULT_GROUP", "order-service-prod.yml", "admin");
            assertTrue(promoted.getContent().contains("canary"));
            assertNull(configs.getGrayConfig("prod", "DEFAULT_GROUP", "order-service-prod.yml"));

            // 3. AI MCP Server & A2A Agent 注册、按能力发现、灰度切流与 SSRF 防护
            aiAssets.upsert(AiAsset.builder()
                    .namespaceId("prod").assetCode("mcp-order-tools").assetName("订单履约 MCP 工具集")
                    .assetType("MCP_HTTP").endpointUrl("http://order-mcp:9100/mcp")
                    .grayVersion("v2.0-canary").grayEndpointUrl("http://order-mcp-canary:9100/mcp")
                    .grayRules("tenant:vip01").capabilitiesJson("[\"order.audit\",\"order.refund\"]")
                    .upstreamServices("order-service").enabled(true).build(), "admin");

            var discovered = aiAssets.discoverDirectory("prod", "MCP_HTTP", "order.audit", "vip01");
            assertEquals(1, discovered.size());
            assertEquals(true, discovered.get(0).get("grayHit"));
            assertEquals("http://order-mcp-canary:9100/mcp", discovered.get(0).get("endpointUrl"));

            assertThrows(IllegalArgumentException.class, () -> aiAssets.upsert(AiAsset.builder()
                    .namespaceId("prod").assetCode("evil-ssrf").assetName("Bad")
                    .endpointUrl("http://169.254.169.254/latest/meta-data/").build(), "admin"));

            // 4. OpenFeature 特性开关规则匹配
            flags.upsert(FeatureFlag.builder()
                    .namespaceId("prod").flagKey("ai_auto_reconcile").flagName("AI 自动对账引擎")
                    .valueType("BOOLEAN").defaultVariant("off").variantsJson("{\"on\":true,\"off\":false}")
                    .rulesJson("[{\"attribute\":\"tenant\",\"operator\":\"IN\",\"value\":\"vip01,beta\",\"variant\":\"on\"}]")
                    .rolloutPercent(0).linkedService("order-service").enabled(true).build(), "admin");

            FlagEvaluationResult vipRes = flags.evaluate("prod", "ai_auto_reconcile", "u1", Map.of("tenant", "vip01"));
            assertEquals("RULE_MATCH", vipRes.getReason());
            assertEquals(Boolean.TRUE, vipRes.getValue());

            FlagEvaluationResult normalRes = flags.evaluate("prod", "ai_auto_reconcile", "u2", Map.of("tenant", "normal"));
            assertEquals("DEFAULT", normalRes.getReason());
            assertEquals(Boolean.FALSE, normalRes.getValue());

            // 5. 实时泳道/流量路由策略
            traffic.upsert(TrafficPolicy.builder()
                    .namespaceId("prod").policyCode("order-canary-lane").policyName("订单泳道灰度路由")
                    .serviceName("order-service").policyType("ROUTE").priority(10)
                    .specJson("{\"header\":\"x-xingshu-lane\",\"value\":\"canary\",\"weight\":100}")
                    .enabled(true).build(), "admin");
            assertEquals(1, traffic.listPolicies("prod", "order-service", "ROUTE").size());

            // 6. 四维全域拓扑 & 变更爆炸半径推演
            frontends.upsert(com.dwl.registry.model.SecurityModels.FrontendApp.builder()
                    .namespaceId("prod").appCode("app-order-web").appName("订单管理前端")
                    .appType("QIANKUN_MICRO_APP").entryUrl("https://admin.example.local/app-order")
                    .upstreamServices("order-service").enabled(true).build(), "admin");
            BlastRadiusReport blast = topology.simulateBlastRadius("prod", "cfg:order-service-prod.yml");
            assertEquals("CONFIG", blast.getTargetPlane());
            assertTrue(blast.getImpactedServiceCount() >= 1);
            assertTrue(blast.getImpactedFrontendCount() >= 1);
            assertTrue(blast.getImpactedAiAssetCount() >= 1);
            assertTrue(blast.getRiskScore() >= 45);
        } finally {
            coalescer.shutdown();
        }
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public T getObject() throws BeansException { return null; }
            @Override public T getObject(Object... args) throws BeansException { return null; }
            @Override public T getIfAvailable() throws BeansException { return null; }
            @Override public T getIfUnique() throws BeansException { return null; }
        };
    }

    private static StreamObserver<byte[]> noopObserver() {
        return new StreamObserver<>() {
            @Override public void onNext(byte[] value) {}
            @Override public void onError(Throwable t) {}
            @Override public void onCompleted() {}
        };
    }
}
