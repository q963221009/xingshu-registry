package com.dwl.registry.client;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import com.dwl.registry.client.core.DwlLaneContextHolder;
import com.dwl.registry.client.core.DwlTraceEdgeReporter;
import com.dwl.registry.client.core.DwlTrafficGovernanceEngine;
import com.dwl.registry.client.core.DwlTrafficRouter;
import com.dwl.registry.client.feign.DwlRegistryFeignInterceptor;
import com.dwl.registry.client.web.DwlLaneServletFilter;
import feign.RequestTemplate;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DwlPlatformAdapterTest {

    @Test
    void traceEdgeReporterAggregatesAndFiltersSelfLoops() {
        DwlRegistryClientProperties props = new DwlRegistryClientProperties();
        props.setTraceTelemetryEnabled(true);
        DwlTraceEdgeReporter reporter = new DwlTraceEdgeReporter(null, props);

        reporter.recordEdge("dwl-gateway", "dwl-system", "SERVICE", "HTTP", 20, false, "trace-1");
        reporter.recordEdge("dwl-gateway", "dwl-system", "SERVICE", "HTTP", 60, true, "trace-2");
        reporter.recordEdge("dwl-system", "dwl-system", "SERVICE", "HTTP", 10, false, "self");
        reporter.recordEdge("", "dwl-system", "SERVICE", "HTTP", 10, false, "empty");

        List<Map<String, Object>> batch = reporter.drainSnapshot();
        assertEquals(1, batch.size());
        Map<String, Object> edge = batch.get(0);
        assertEquals("dwl-gateway", edge.get("sourceService"));
        assertEquals("dwl-system", edge.get("targetService"));
        assertEquals(2L, edge.get("calls"));
        assertEquals(1L, edge.get("errorCount"));
        assertEquals(40.0, edge.get("avgLatencyMs"));
        assertEquals(60.0, edge.get("p95LatencyMs"));
        assertEquals("trace-2", edge.get("traceId"));
        assertEquals(0, reporter.pendingBucketCount());
    }

    @Test
    void trafficGovernanceEngineResolvesRouteLane() {
        DwlRegistryClientProperties props = new DwlRegistryClientProperties();
        DwlTrafficGovernanceEngine engine = new DwlTrafficGovernanceEngine(null, props, new ObjectMapper());
        engine.updatePoliciesSnapshot(List.of(
                Map.of(
                        "policyCode", "r-canary",
                        "policyType", "ROUTE",
                        "serviceName", "dwl-system",
                        "enabled", true,
                        "specJson", "{\"headerName\":\"X-Tenant-Tier\",\"headerValue\":\"beta\",\"targetLane\":\"canary\"}"
                ),
                Map.of(
                        "policyCode", "r-pct",
                        "policyType", "ROUTE",
                        "serviceName", "dwl-finance",
                        "enabled", true,
                        "specJson", "{\"percentage\":100,\"targetLane\":\"blue\"}"
                )
        ));

        assertEquals("canary", engine.resolveEffectiveLane("dwl-system", "", Map.of("x-tenant-tier", "beta"), "u1"));
        assertEquals("", engine.resolveEffectiveLane("dwl-system", "", Map.of("x-tenant-tier", "prod"), "u1"));
        assertEquals("override", engine.resolveEffectiveLane("dwl-system", "override", Map.of(), "u1"));
        assertEquals("blue", engine.resolveEffectiveLane("dwl-finance", "", Map.of(), "u1"));
    }

    @Test
    void filterServiceInstancesByLaneMatchesExactOrFallsBackToBaseline() {
        ServiceInstance stable = new DefaultServiceInstance("s1", "dwl-system", "10.0.0.1", 9001, false, Map.of());
        ServiceInstance canary = new DefaultServiceInstance("c1", "dwl-system", "10.0.0.2", 9001, false, Map.of("lane", "canary"));

        assertEquals(List.of(canary), DwlTrafficRouter.filterServiceInstancesByLane(List.of(stable, canary), "canary"));
        assertEquals(List.of(stable), DwlTrafficRouter.filterServiceInstancesByLane(List.of(stable, canary), "blue"));
        assertEquals(List.of(stable), DwlTrafficRouter.filterServiceInstancesByLane(List.of(stable, canary), ""));
        assertEquals(List.of(canary), DwlTrafficRouter.filterServiceInstancesByLane(List.of(canary), ""));
    }

    @Test
    void feignInterceptorPropagatesLaneCallerAndW3cTraceFromMdc() {
        DwlRegistryClientProperties props = new DwlRegistryClientProperties();
        props.setServiceName("dwl-finance");
        DwlRegistryFeignInterceptor interceptor = new DwlRegistryFeignInterceptor(props);

        String traceId = "0123456789abcdef0123456789abcdef";
        String spanId = "0123456789abcdef";
        DwlLaneContextHolder.setLane("canary");
        MDC.put("traceId", traceId);
        MDC.put("spanId", spanId);
        try {
            RequestTemplate tpl = new RequestTemplate();
            interceptor.apply(tpl);
            assertEquals("canary", tpl.headers().get(DwlLaneContextHolder.HEADER_LANE).iterator().next());
            assertEquals("dwl-finance", tpl.headers().get(DwlLaneServletFilter.HEADER_CALLER).iterator().next());
            assertEquals(traceId, tpl.headers().get("X-Trace-Id").iterator().next());
            assertEquals("00-" + traceId + "-" + spanId + "-01", tpl.headers().get("traceparent").iterator().next());
        } finally {
            DwlLaneContextHolder.clear();
            MDC.clear();
        }
    }

    @Test
    void servletFilterCleansLaneContextAndReportsFeignEdgesOnly() throws Exception {
        DwlRegistryClientProperties props = new DwlRegistryClientProperties();
        props.setServiceName("dwl-system");
        props.setTraceTelemetryEnabled(true);

        DwlTraceEdgeReporter reporter = new DwlTraceEdgeReporter(null, props);
        DwlTrafficGovernanceEngine engine = new DwlTrafficGovernanceEngine(null, props, new ObjectMapper());
        DwlLaneServletFilter filter = new DwlLaneServletFilter(props, engine, reporter);

        AtomicReference<String> seenLane = new AtomicReference<>("");
        FilterChain chain = (req, res) -> seenLane.set(DwlLaneContextHolder.getLane());

        MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/internal/ping");
        req1.addHeader(DwlLaneContextHolder.HEADER_LANE, "canary");
        req1.addHeader(DwlLaneServletFilter.HEADER_CALLER, "dwl-ai");
        req1.addHeader("X-Trace-Id", "abc123");
        MockHttpServletResponse resp1 = new MockHttpServletResponse();

        filter.doFilter(req1, resp1, chain);
        assertEquals("canary", seenLane.get());
        assertEquals("", DwlLaneContextHolder.getLane());
        assertEquals("canary", resp1.getHeader(DwlLaneContextHolder.HEADER_LANE));

        // 来自 dwl-gateway 的请求不重复采集
        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/users");
        req2.addHeader(DwlLaneServletFilter.HEADER_CALLER, "dwl-gateway");
        filter.doFilter(req2, new MockHttpServletResponse(), chain);

        List<Map<String, Object>> batch = reporter.drainSnapshot();
        assertEquals(1, batch.size());
        assertEquals("dwl-ai", batch.get(0).get("sourceService"));
        assertEquals("dwl-system", batch.get(0).get("targetService"));
        assertEquals("FEIGN", batch.get(0).get("protocol"));
    }

    @Test
    void routePriority_filterAutoLane_andTraceBucketCap() throws Exception {
        DwlRegistryClientProperties props = new DwlRegistryClientProperties();
        props.setServiceName("dwl-order");
        props.setTraceTelemetryEnabled(true);

        // 1. 校验 priority 升序优先匹配
        DwlTrafficGovernanceEngine engine = new DwlTrafficGovernanceEngine(null, props, new ObjectMapper());
        engine.updatePoliciesSnapshot(List.of(
                Map.of(
                        "policyCode", "low-prio",
                        "policyType", "ROUTE",
                        "serviceName", "dwl-order",
                        "priority", 50,
                        "enabled", true,
                        "specJson", "{\"headerName\":\"X-Env\",\"headerValue\":\"vip\",\"targetLane\":\"slow-lane\"}"
                ),
                Map.of(
                        "policyCode", "high-prio",
                        "policyType", "ROUTE",
                        "serviceName", "dwl-order",
                        "priority", 5,
                        "enabled", true,
                        "specJson", "{\"headerName\":\"X-Env\",\"headerValue\":\"vip\",\"targetLane\":\"vip-lane\"}"
                )
        ));
        assertTrue(engine.hasRouteRules());
        assertEquals("vip-lane", engine.resolveEffectiveLane("dwl-order", "", Map.of("X-Env", "vip"), "u1"));

        // 2. 校验 DwlLaneServletFilter 在无显式 X-Xingshu-Lane 时自动应用 governanceEngine
        DwlTraceEdgeReporter reporter = new DwlTraceEdgeReporter(null, props);
        DwlLaneServletFilter filter = new DwlLaneServletFilter(props, engine, reporter);
        AtomicReference<String> seenLane = new AtomicReference<>("");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/orders");
        req.addHeader("X-Env", "vip");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        filter.doFilter(req, resp, (r, s) -> seenLane.set(DwlLaneContextHolder.getLane()));
        assertEquals("vip-lane", seenLane.get());
        assertEquals("vip-lane", resp.getHeader(DwlLaneContextHolder.HEADER_LANE));
        assertEquals("", DwlLaneContextHolder.getLane());

        // 3. 校验调用边聚合桶上限保护（<= 2048）
        for (int i = 0; i < 2200; i++) {
            reporter.recordEdge("svc-" + i, "target-svc", "SERVICE", "HTTP", 5, false, "");
        }
        assertTrue(reporter.pendingBucketCount() <= 2048);
    }
}
