package com.dwl.registry.client.web;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import com.dwl.registry.client.core.DwlLaneContextHolder;
import com.dwl.registry.client.core.DwlTraceEdgeReporter;
import com.dwl.registry.client.core.DwlTrafficGovernanceEngine;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;

import java.io.IOException;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 星枢零侵入 Servlet 泳道上下文与服务间调用链边采集过滤器。
 */
public class DwlLaneServletFilter implements Filter {

    public static final String HEADER_CALLER = "X-Xingshu-Caller";

    private final DwlRegistryClientProperties props;
    private final DwlTrafficGovernanceEngine governanceEngine;
    private final DwlTraceEdgeReporter traceReporter;

    public DwlLaneServletFilter(DwlRegistryClientProperties props,
                                DwlTrafficGovernanceEngine governanceEngine,
                                DwlTraceEdgeReporter traceReporter) {
        this.props = props;
        this.governanceEngine = governanceEngine;
        this.traceReporter = traceReporter;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest req) || !(response instanceof HttpServletResponse resp)) {
            chain.doFilter(request, response);
            return;
        }
        String lane = req.getHeader(DwlLaneContextHolder.HEADER_LANE);
        String caller = req.getHeader(HEADER_CALLER);
        String selfService = props == null ? "" : (props.getServiceName() == null ? "" : props.getServiceName().trim());
        long t0 = System.currentTimeMillis();
        int status = 200;

        try {
            String effectiveLane = (lane != null && !lane.isBlank()) ? lane.trim() : "";
            if (effectiveLane.isEmpty() && governanceEngine != null && governanceEngine.hasRouteRules() && !selfService.isEmpty()) {
                Map<String, String> headerMap = collectHeaders(req);
                String targetingKey = firstNonBlank(req.getHeader("X-Tenant-Id"), req.getHeader("X-User-Id"), req.getRemoteAddr());
                effectiveLane = governanceEngine.resolveEffectiveLane(selfService, "", headerMap, targetingKey);
            }
            if (effectiveLane != null && !effectiveLane.isBlank()) {
                DwlLaneContextHolder.setLane(effectiveLane);
                resp.setHeader(DwlLaneContextHolder.HEADER_LANE, effectiveLane);
            }
            chain.doFilter(request, response);
            status = resp.getStatus();
        } catch (Throwable ex) {
            status = 500;
            throw ex;
        } finally {
            DwlLaneContextHolder.clear();
            if (traceReporter != null && caller != null && !caller.isBlank() && !selfService.isEmpty()) {
                String cleanCaller = caller.trim();
                // 网关调用边由 dwl-gateway 自身 Filter 统一上报，避免双倍计数
                if (!cleanCaller.equalsIgnoreCase(selfService) && !"dwl-gateway".equalsIgnoreCase(cleanCaller)) {
                    String traceId = req.getHeader("X-Trace-Id");
                    if (traceId == null || traceId.isBlank()) {
                        traceId = MDC.get("traceId");
                    }
                    long elapsedMs = Math.max(0L, System.currentTimeMillis() - t0);
                    traceReporter.recordEdge(cleanCaller, selfService, "SERVICE", "FEIGN",
                            elapsedMs, status >= 500, traceId);
                }
            }
        }
    }

    private static Map<String, String> collectHeaders(HttpServletRequest req) {
        Map<String, String> map = new LinkedHashMap<>();
        Enumeration<String> names = req.getHeaderNames();
        if (names == null) return map;
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (name != null) {
                map.put(name, req.getHeader(name));
            }
        }
        return map;
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isBlank()) return c.trim();
        }
        return "";
    }
}
