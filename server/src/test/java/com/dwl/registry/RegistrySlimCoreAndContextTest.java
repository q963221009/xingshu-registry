package com.dwl.registry;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.controller.RegistryOpsServiceController;
import com.dwl.registry.core.*;
import com.dwl.registry.model.HubModels.FeatureFlag;
import com.dwl.registry.model.HubModels.TrafficPolicy;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import com.dwl.registry.security.RegistryAuditStore;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 星枢精简版核心能力测试：
 * 1. GET /v1/ops/services/context 对象中心上下文聚合（实例 + 关联配置 + 泳道策略 + 特性开关 + 上下游依赖与实测调用边）；
 * 2. 配置语法 Lint 与跨环境键级 Diff；
 * 3. 6 平面统一检索（tab 名与新菜单对齐：services / configs / apps）；
 * 4. Prometheus 精简核心指标（12 项活跃 Gauge，无废除指标）。
 */
class RegistrySlimCoreAndContextTest {

    @Test
    @SuppressWarnings("unchecked")
    void serviceContext_lint_crossDiff_search_andSlimMetrics() {
        RegistryProperties props = new RegistryProperties();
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
            RegistryTraceTopologyService traceTopo = new RegistryTraceTopologyService(props, emptyProvider());
            RegistryTopologyAndBlastRadiusService topology = new RegistryTopologyAndBlastRadiusService(
                    instances, configs, frontends, aiAssets, flags, traffic, sessionHub);
            ReflectionTestUtils.setField(topology, "traceTopologyService", traceTopo);

            RegistryConfigGovernanceService gov = new RegistryConfigGovernanceService(configs, mapper);
            RegistryUnifiedSearchService search = new RegistryUnifiedSearchService(
                    instances, frontends, aiAssets, configs, flags, traffic);
            RegistryAuditStore audit = new RegistryAuditStore(props, emptyProvider());

            // 准备数据
            instances.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system")
                    .ip("10.0.0.10").port(9200).metadata(Map.of("dependsOn", "dwl-auth")).build(), false);
            instances.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-auth")
                    .ip("10.0.0.11").port(9000).build(), false);
            configs.publishConfig("prod", "DEFAULT_GROUP", "dwl-system-prod.yml",
                    "server:\n  port: 9200\n", "yaml", "系统服务配置", "init", "admin");
            configs.publishConfig("dev", "DEFAULT_GROUP", "dwl-system-prod.yml",
                    "server:\n  port: 9201\ndebug: true\n", "yaml", "开发环境", "init", "admin");
            configs.publishConfig("prod", "DEFAULT_GROUP", "dwl-common-prod.yml",
                    "spring:\n  threads:\n    virtual:\n      enabled: true\n", "yaml", "公共配置", "init", "admin");
            traffic.upsert(TrafficPolicy.builder()
                    .namespaceId("prod").policyCode("sys-canary").policyName("系统灰度泳道")
                    .serviceName("dwl-system").policyType("ROUTE").priority(10)
                    .specJson("{\"headerName\":\"X-Xingshu-Lane\",\"headerValue\":\"canary\",\"targetLane\":\"canary\"}")
                    .enabled(true).build(), "admin");
            flags.upsert(FeatureFlag.builder()
                    .namespaceId("prod").flagKey("new_menu").flagName("新版菜单")
                    .linkedService("dwl-system").rolloutPercent(50).enabled(true).build(), "admin");
            frontends.upsert(FrontendApp.builder()
                    .namespaceId("prod").appCode("app-system").appName("系统管理")
                    .appType("QIANKUN_MICRO_APP").entryUrl("https://admin.example.local/app-system")
                    .upstreamServices("dwl-system").enabled(true).build(), "admin");
            traceTopo.ingestEdges("prod", List.of(Map.of(
                    "sourceService", "dwl-gateway",
                    "targetService", "dwl-system",
                    "targetPlane", "SERVICE",
                    "protocol", "HTTP",
                    "calls", 12,
                    "errorCount", 0,
                    "avgLatencyMs", 18.5
            )));

            // 1. 验证 serviceContext 聚合接口
            RegistryOpsServiceController svcCtrl = new RegistryOpsServiceController(instances, audit);
            ReflectionTestUtils.setField(svcCtrl, "configStore", configs);
            ReflectionTestUtils.setField(svcCtrl, "trafficStore", traffic);
            ReflectionTestUtils.setField(svcCtrl, "flagStore", flags);
            ReflectionTestUtils.setField(svcCtrl, "topologyService", topology);
            ReflectionTestUtils.setField(svcCtrl, "sessionHub", sessionHub);

            Map<String, Object> ctx = svcCtrl.serviceContext("prod", "DEFAULT_GROUP", "dwl-system", null).getData();
            assertNotNull(ctx);
            assertEquals("dwl-system", ctx.get("serviceName"));
            List<?> relCfgs = (List<?>) ctx.get("relatedConfigs");
            assertEquals(2, relCfgs.size());
            assertEquals(1, ((List<?>) ctx.get("trafficPolicies")).size());
            assertEquals(1, ((List<?>) ctx.get("featureFlags")).size());
            assertTrue(((List<?>) ctx.get("upstreamNodes")).size() >= 2);
            assertEquals(1, ((List<?>) ctx.get("downstreamNodes")).size());
            assertEquals(1, ((List<?>) ctx.get("traceEdges")).size());

            // 2. 验证语法 Lint 与跨环境 Diff
            Map<String, Object> lintBad = gov.lintConfig("db:\n  password: plaintext_password123\n", "yaml", false);
            assertTrue(((Number) lintBad.get("secretFindingCount")).intValue() >= 1);
            Map<String, Object> diff = gov.diffAcrossNamespaces("dev", "prod", "DEFAULT_GROUP", "dwl-system-prod.yml", true);
            assertEquals("SINGLE_CONFIG_KEYS", diff.get("mode"));
            assertTrue(((Number) diff.get("drifted")).intValue() >= 1);
            assertTrue(((Number) diff.get("extraInTarget")).intValue() + ((Number) diff.get("missingInTarget")).intValue() >= 1);

            // 3. 验证 6 平面统一快搜 targetTab 映射
            List<Map<String, Object>> feHits = search.search("app-system", "prod", 10);
            assertEquals(1, feHits.size());
            assertEquals("apps", feHits.get(0).get("targetTab"));

            List<Map<String, Object>> flagHits = search.search("new_menu", "prod", 10);
            assertEquals(1, flagHits.size());
            assertEquals("configs", flagHits.get(0).get("targetTab"));

            // 4. 验证精简 Prometheus 指标（无废除指标）
            PrometheusMeterRegistry prom = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
            RegistryTelemetryBinder binder = new RegistryTelemetryBinder(
                    singleProvider(prom), instances, sessionHub, configs, frontends,
                    singleProvider(aiAssets), singleProvider(flags), singleProvider(traffic),
                    singleProvider(traceTopo), emptyProvider());
            binder.bindMeters();
            String scrape = prom.scrape();
            assertTrue(scrape.contains("xingshu_services"));
            assertTrue(scrape.contains("xingshu_observed_trace_edges"));
            assertFalse(scrape.contains("xingshu_active_chaos_drills"));
            assertFalse(scrape.contains("xingshu_active_locks"));
            assertFalse(scrape.contains("xingshu_vault_secrets_total"));
            assertFalse(scrape.contains("xingshu_prompt_templates"));
            assertFalse(scrape.contains("xingshu_xds_ads_active_streams"));
            assertEquals(12, binder.currentSnapshot().get("registeredGaugeCount"));
        } finally {
            coalescer.shutdown();
        }
    }

    @Test
    void multiFormat_lint_xxe_flatten_andInfer() {
        RegistryProperties props = new RegistryProperties();
        props.setClusterSyncEnabled(false);
        ObjectMapper mapper = new ObjectMapper();
        RegistryMetrics metrics = new RegistryMetrics();
        PushCoalescer coalescer = new PushCoalescer(props, metrics);
        try {
            RegistryInstanceStore instances = new RegistryInstanceStore(props, metrics, coalescer, mapper);
            RegistryWsSessionHub sessionHub = new RegistryWsSessionHub(instances, coalescer, metrics, mapper);
            RegistryClusterSync clusterSync = new RegistryClusterSync(props, instances, sessionHub, mapper, emptyProvider());
            RegistryConfigStore configs = new RegistryConfigStore(props, metrics, sessionHub, clusterSync, emptyProvider());
            RegistryConfigGovernanceService gov = new RegistryConfigGovernanceService(configs, mapper);

            // 1. inferContentType 全后缀覆盖
            assertEquals("yaml", RegistryConfigStore.inferContentType("app.yml"));
            assertEquals("yaml", RegistryConfigStore.inferContentType("app.yaml"));
            assertEquals("json", RegistryConfigStore.inferContentType("rules.json"));
            assertEquals("properties", RegistryConfigStore.inferContentType("app.properties"));
            assertEquals("properties", RegistryConfigStore.inferContentType("service.env"));
            assertEquals("xml", RegistryConfigStore.inferContentType("logback.xml"));
            assertEquals("toml", RegistryConfigStore.inferContentType("config.toml"));
            assertEquals("ini", RegistryConfigStore.inferContentType("my.ini"));
            assertEquals("html", RegistryConfigStore.inferContentType("notice.html"));
            assertEquals("html", RegistryConfigStore.inferContentType("index.htm"));
            assertEquals("text", RegistryConfigStore.inferContentType("banner.txt"));

            // 2. XML 合法、语法错误、XXE 拦截、扁平化
            Map<String, Object> xmlOk = gov.lintConfig("<app env=\"prod\"><port>8080</port></app>", "xml", false);
            assertEquals("PASS", xmlOk.get("verdict"));
            assertTrue(Boolean.TRUE.equals(xmlOk.get("syntaxValid")));
            Map<String, Object> xmlBad = gov.lintConfig("<app>\n  <port>8080</app>", "xml", false);
            assertEquals("BLOCKED", xmlBad.get("verdict"));
            assertFalse(Boolean.TRUE.equals(xmlBad.get("syntaxValid")));
            Map<String, Object> xmlXxe = gov.lintConfig("<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><r>&xxe;</r>", "xml", false);
            assertEquals("BLOCKED", xmlXxe.get("verdict"));
            Map<String, String> xmlFlat = gov.flattenConfig("<app env=\"prod\"><port>8080</port></app>", "xml");
            assertEquals("prod", xmlFlat.get("app@env"));
            assertEquals("8080", xmlFlat.get("app.port"));

            // 3. TOML 合法、错误、重复键及扁平化
            Map<String, Object> tomlOk = gov.lintConfig("[server]\nhost = \"0.0.0.0\"\nport = 8080\n", "toml", false);
            assertEquals("PASS", tomlOk.get("verdict"));
            Map<String, Object> tomlDup = gov.lintConfig("[server]\nport = 8080\nport = 9090\n", "toml", false);
            assertEquals("BLOCKED", tomlDup.get("verdict"));
            Map<String, String> tomlFlat = gov.flattenConfig("[server]\nport = 8080 # comment\n", "toml");
            assertEquals("8080", tomlFlat.get("server.port"));

            // 4. INI 合法、错误及扁平化
            Map<String, Object> iniOk = gov.lintConfig("; comment\n[db]\nhost = localhost\n", "ini", false);
            assertEquals("PASS", iniOk.get("verdict"));
            Map<String, Object> iniBad = gov.lintConfig("[db\nhost = localhost\n", "ini", false);
            assertEquals("BLOCKED", iniBad.get("verdict"));
            assertEquals("localhost", gov.flattenConfig("[db]\nhost = localhost\n", "ini").get("db.host"));

            // 5. HTML 合法与标签错配提示
            Map<String, Object> htmlOk = gov.lintConfig("<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body><br><div>ok</div></body></html>", "html", false);
            assertEquals("PASS", htmlOk.get("verdict"));
            Map<String, Object> htmlWarn = gov.lintConfig("<div><span>oops</div>", "html", false);
            assertEquals("WARN", htmlWarn.get("verdict"));

            // 6. TEXT 跳过语法校验，YAML 错误返回准确行号
            Map<String, Object> txtOk = gov.lintConfig("not: [valid yaml {{{", "text", false);
            assertEquals("PASS", txtOk.get("verdict"));
            Map<String, Object> yamlErr = gov.lintConfig("a: 1\nb: [unclosed\n", "yaml", false);
            assertEquals("BLOCKED", yamlErr.get("verdict"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> yIssues = (List<Map<String, Object>>) yamlErr.get("issues");
            assertTrue(((Number) yIssues.get(0).get("line")).intValue() >= 2);
        } finally {
            coalescer.shutdown();
        }
    }

    @Test
    void grayLifecycle_deleteCleansGray_andSessionRebindHasNoStaleEviction() {
        RegistryProperties props = new RegistryProperties();
        props.setClusterSyncEnabled(false);
        ObjectMapper mapper = new ObjectMapper();
        RegistryMetrics metrics = new RegistryMetrics();
        PushCoalescer coalescer = new PushCoalescer(props, metrics);
        try {
            RegistryInstanceStore instances = new RegistryInstanceStore(props, metrics, coalescer, mapper);
            RegistryWsSessionHub sessionHub = new RegistryWsSessionHub(instances, coalescer, metrics, mapper);
            RegistryClusterSync clusterSync = new RegistryClusterSync(props, instances, sessionHub, mapper, emptyProvider());
            RegistryConfigStore configs = new RegistryConfigStore(props, metrics, sessionHub, clusterSync, emptyProvider());

            // 1. 灰度发布 -> 正式读取返回副本(hasGray=true)不污染 L1 缓存 -> 停止灰度后 hasGray 立即恢复 false
            configs.publishConfig("prod", "DEFAULT_GROUP", "svc.yml", "mode: stable\n", "yaml", "", "init", "admin");
            configs.publishGrayConfig("prod", "DEFAULT_GROUP", "svc.yml", "canary", "IP_OR_LANE", "lane:canary",
                    "mode: canary\n", "yaml", "admin", false);

            var baseline = configs.getConfigForClient("prod", "DEFAULT_GROUP", "svc.yml", "10.0.0.1", "");
            assertTrue(baseline.isHasGray());
            assertFalse(baseline.isGrayHit());
            // L1 缓存本身未被原地污染
            assertFalse(configs.getConfig("prod", "DEFAULT_GROUP", "svc.yml").isHasGray());

            configs.stopGrayConfig("prod", "DEFAULT_GROUP", "svc.yml");
            var afterStop = configs.getConfigForClient("prod", "DEFAULT_GROUP", "svc.yml", "10.0.0.1", "canary");
            assertFalse(afterStop.isHasGray());
            assertEquals("mode: stable\n", afterStop.getContent());

            // 2. 删除正式配置时同步清理活跃灰度，避免幽灵灰度继续下发
            configs.publishGrayConfig("prod", "DEFAULT_GROUP", "svc.yml", "canary", "IP_OR_LANE", "lane:canary",
                    "mode: ghost\n", "yaml", "admin", false);
            assertTrue(configs.deleteConfig("prod", "DEFAULT_GROUP", "svc.yml", "admin"));
            assertNull(configs.getGrayConfig("prod", "DEFAULT_GROUP", "svc.yml"));
            assertNull(configs.getConfigForClient("prod", "DEFAULT_GROUP", "svc.yml", "10.0.0.1", "canary"));

            // 3. 实例换新 sessionId 重连后，旧 session 断开不会误摘且 sessionIndex 无空集合残留
            instances.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("svc-a")
                    .ip("10.0.0.8").port(8080).sessionId("sess-1").build(), false);
            instances.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("svc-a")
                    .ip("10.0.0.8").port(8080).sessionId("sess-2").build(), false);
            assertEquals(0, instances.deregisterBySession("sess-1"));
            assertEquals(1, instances.getSnapshot("prod", "DEFAULT_GROUP", "svc-a", true).getHealthyCount());
            @SuppressWarnings("unchecked")
            var idx = (Map<String, ?>) ReflectionTestUtils.getField(instances, "sessionIndex");
            assertFalse(idx.containsKey("sess-1"));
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

    private static <T> ObjectProvider<T> singleProvider(T value) {
        return new ObjectProvider<>() {
            @Override public T getObject() throws BeansException { return value; }
            @Override public T getObject(Object... args) throws BeansException { return value; }
            @Override public T getIfAvailable() throws BeansException { return value; }
            @Override public T getIfUnique() throws BeansException { return value; }
        };
    }
}
