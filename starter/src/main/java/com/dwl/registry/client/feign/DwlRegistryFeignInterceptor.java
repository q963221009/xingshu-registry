package com.dwl.registry.client.feign;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import com.dwl.registry.client.core.DwlLaneContextHolder;
import com.dwl.registry.client.web.DwlLaneServletFilter;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.slf4j.MDC;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 星枢 v1.1.0 Feign 请求拦截器：
 * <p>自动透传 {@code X-Xingshu-Lane}、注入 {@code X-Xingshu-Caller} 并从 MDC 补齐 W3C {@code traceparent / X-Trace-Id}。</p>
 */
public class DwlRegistryFeignInterceptor implements RequestInterceptor {

    private final DwlRegistryClientProperties props;

    public DwlRegistryFeignInterceptor(DwlRegistryClientProperties props) {
        this.props = props;
    }

    @Override
    public void apply(RequestTemplate template) {
        if (template == null) return;
        String lane = DwlLaneContextHolder.getLane();
        if ((lane == null || lane.isBlank()) && props != null && props.getLane() != null && !props.getLane().isBlank()) {
            lane = props.getLane().trim();
        }
        if (lane != null && !lane.isBlank()) {
            injectIfAbsent(template, DwlLaneContextHolder.HEADER_LANE, lane);
        }
        String selfService = props == null ? "" : (props.getServiceName() == null ? "" : props.getServiceName().trim());
        if (!selfService.isEmpty()) {
            injectIfAbsent(template, DwlLaneServletFilter.HEADER_CALLER, selfService);
        }
        String traceId = MDC.get("traceId");
        if (traceId != null && !traceId.isBlank()) {
            String cleanTraceId = traceId.trim();
            injectIfAbsent(template, "X-Trace-Id", cleanTraceId);
            String spanId = MDC.get("spanId");
            if (spanId == null || spanId.isBlank()) {
                spanId = String.format("%016x", ThreadLocalRandom.current().nextLong());
            } else {
                spanId = spanId.trim();
            }
            if (cleanTraceId.length() == 32 && spanId.length() == 16) {
                injectIfAbsent(template, "traceparent", "00-" + cleanTraceId + "-" + spanId + "-01");
            }
        }
    }

    private static void injectIfAbsent(RequestTemplate template, String name, String value) {
        Map<String, Collection<String>> headers = template.headers();
        if (headers != null) {
            for (var e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)
                        && e.getValue() != null && !e.getValue().isEmpty()) {
                    return;
                }
            }
        }
        template.header(name, value);
    }
}
