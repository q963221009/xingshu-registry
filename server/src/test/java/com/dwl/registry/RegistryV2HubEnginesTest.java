package com.dwl.registry;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.controller.RegistrySelfMcpController;
import com.dwl.registry.core.*;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.HubModels.*;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.security.RegistryPqcSpiffeCaService;
import com.dwl.registry.security.RegistryPqcTransportService;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 星枢 v2.0 新一代全域枢纽核心引擎集成单元测试：
 * 1. 配置灰度双轨（IP / 泳道 / 百分比命中 + 一键转全量）+ 监听客户端 MD5 一致性矩阵；
 * 2. AI 平面 MCP Server & A2A Agent 注册、按能力标签与租户灰度发现、SSRF 元数据拦截；
 * 3. CNCF OpenFeature 特性开关条件规则与 SHA-256 确定性放量分桶；
 * 4. 实时流量策略与 Envoy xDS v3 (CDS/EDS/RDS) 快照编译；
 * 5. 四维全域依赖拓扑与 BFS 爆炸半径推演；
 * 6. PQC-SPIFFE 后量子 ML-DSA-65 SVID 签发、验签、篡改拦截与瞬时吊销；
 * 7. 控制面时间机器 + CloudEvents 1.0 + 自托管标准 MCP Server JSON-RPC 2.0 工具调用。
 */
class RegistryV2HubEnginesTest {

    @Test
    void fullNextGenHubLifecycle_configGray_aiMesh_openFeature_xds_blastRadius_spiffe_andSelfMcp() {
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
            RegistryTimelineStore timeline = new RegistryTimelineStore(props, emptyProvider(), mapper);
            RegistryConfigStore configs = new RegistryConfigStore(props, metrics, sessionHub, clusterSync, emptyProvider());
            RegistryFrontendStore frontends = new RegistryFrontendStore(props, instances, emptyProvider());
            RegistryAiAssetStore aiAssets = new RegistryAiAssetStore(props, instances, singleProvider(timeline), emptyProvider(), mapper);
            RegistryFeatureFlagStore flags = new RegistryFeatureFlagStore(props, singleProvider(timeline), emptyProvider(), mapper);
            RegistryTrafficPolicyStore traffic = new RegistryTrafficPolicyStore(props, instances, singleProvider(timeline), emptyProvider(), mapper);
            RegistryTopologyAndBlastRadiusService topology = new RegistryTopologyAndBlastRadiusService(
                    instances, configs, frontends, aiAssets, flags, traffic, sessionHub);

            RegistryPqcTransportService pqcTransport = new RegistryPqcTransportService(props, emptyProvider());
            pqcTransport.init();
            RegistryPqcSpiffeCaService spiffeCa = new RegistryPqcSpiffeCaService(
                    pqcTransport, emptyProvider(), singleProvider(timeline), mapper);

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

            // 2. 配置灰度发布：仅 lane:canary / ip:10.20.0.8 命中灰度，其余返回正式版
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

            // 灰度一键转全量
            ConfigEntry.Item promoted = configs.promoteGrayToFormal("prod", "DEFAULT_GROUP", "order-service-prod.yml", "admin");
            assertTrue(promoted.getContent().contains("canary"));
            assertNull(configs.getGrayConfig("prod", "DEFAULT_GROUP", "order-service-prod.yml"));

            // 3. AI MCP Server & A2A Agent 注册、按能力发现、灰度切流与 SSRF 防护
            assertEquals(3, aiAssets.seedDemoAssets("prod", "admin"));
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

            // 4. CNCF OpenFeature 特性开关规则匹配 + 确定性 SHA-256 分桶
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

            // 5. 实时流量治理策略 + Envoy xDS v3 快照编译
            traffic.upsert(TrafficPolicy.builder()
                    .namespaceId("prod").policyCode("order-canary-lane").policyName("订单泳道灰度路由")
                    .serviceName("order-service").policyType("ROUTE").priority(10)
                    .specJson("{\"header\":\"x-xingshu-lane\",\"value\":\"canary\",\"weight\":100}")
                    .enabled(true).build(), "admin");
            Map<String, Object> xds = traffic.buildEnvoyXdsSnapshot("prod");
            assertEquals("v3", xds.get("xdsVersion"));
            assertEquals(1, xds.get("clusterCount"));
            assertEquals(1, xds.get("policyCount"));

            // 6. 四维全域拓扑 & 变更爆炸半径推演
            frontends.seedDwlPanoramicCatalog("prod", "admin");
            BlastRadiusReport blast = topology.simulateBlastRadius("prod", "cfg:order-service-prod.yml");
            assertEquals("CONFIG", blast.getTargetPlane());
            assertTrue(blast.getImpactedServiceCount() >= 1);
            assertTrue(blast.getImpactedFrontendCount() >= 1);
            assertTrue(blast.getImpactedAiAssetCount() >= 1);
            assertTrue(blast.getRiskScore() >= 45);

            // 7. PQC-SPIFFE 后量子 ML-DSA-65 工作负载身份签发、验签、防篡改与瞬时吊销
            WorkloadSvid svid = spiffeCa.issueSvid("prod", "agent", "sre-commander", 3600L, "admin");
            assertTrue(svid.getSpiffeId().equals("spiffe://xingshu.local/ns/prod/agent/sre-commander"));
            assertTrue(svid.getToken().startsWith("XSPQC1."));
            Map<String, Object> verified = spiffeCa.verifySvid(svid.getToken());
            assertEquals(true, verified.get("valid"));
            assertEquals("spiffe://xingshu.local/ns/prod/agent/sre-commander", verified.get("spiffeId"));

            // 篡改签名必须失败
            String tampered = svid.getToken().substring(0, svid.getToken().length() - 4) + "AAAA";
            assertEquals(false, spiffeCa.verifySvid(tampered).get("valid"));

            // 吊销后即刻失效
            spiffeCa.revokeSvid(svid.getSvidId(), "admin");
            Map<String, Object> revokedCheck = spiffeCa.verifySvid(svid.getToken());
            assertEquals(false, revokedCheck.get("valid"));
            assertEquals("SVID_REVOKED", revokedCheck.get("reason"));

            // 8. 星枢自托管 MCP Server JSON-RPC 2.0 (initialize / tools/list / tools/call)
            RegistrySelfMcpController mcp = new RegistrySelfMcpController(
                    instances, configs, frontends, aiAssets, flags, traffic, topology, timeline, clusterSync, mapper);
            Map<String, Object> initRes = mcp.handleJsonRpc(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize"));
            assertNotNull(initRes.get("result"));

            Map<String, Object> listRes = mcp.handleJsonRpc(Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/list"));
            @SuppressWarnings("unchecked")
            List<?> tools = (List<?>) ((Map<?, ?>) listRes.get("result")).get("tools");
            assertEquals(7, tools.size());

            Map<String, Object> callRes = mcp.handleJsonRpc(Map.of(
                    "jsonrpc", "2.0", "id", 3, "method", "tools/call",
                    "params", Map.of("name", "simulate_blast_radius",
                            "arguments", Map.of("namespaceId", "prod", "targetNodeId", "svc:order-service"))
            ));
            @SuppressWarnings("unchecked")
            Map<String, Object> callResult = (Map<String, Object>) callRes.get("result");
            assertEquals(false, callResult.get("isError"));

            // 9. 控制面时间机器 + CloudEvents 1.0
            List<TimelineEvent> evts = timeline.query("prod", null, null, 20);
            assertFalse(evts.isEmpty());
            Map<String, Object> ce = timeline.toCloudEvent(evts.get(0));
            assertEquals("1.0", ce.get("specversion"));
        } finally {
            coalescer.shutdown();
        }
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return singleProvider(null);
    }

    private static <T> ObjectProvider<T> singleProvider(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) throws BeansException { return instance; }
            @Override public T getIfAvailable() throws BeansException { return instance; }
            @Override public T getIfUnique() throws BeansException { return instance; }
            @Override public T getObject() throws BeansException { return instance; }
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
