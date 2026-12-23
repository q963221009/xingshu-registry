package com.dwl.registry.core;

import com.dwl.registry.security.RegistryPqcTransportService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 星枢精简核心 Prometheus / Micrometer 遥测绑定器（12 项活跃核心指标）。
 */
@Component
public class RegistryTelemetryBinder {

    private static final int HISTORY_CAP = 24;

    private final MeterRegistry meterRegistry;
    private final RegistryInstanceStore instanceStore;
    private final RegistryWsSessionHub sessionHub;
    private final RegistryConfigStore configStore;
    private final RegistryFrontendStore frontendStore;
    private final RegistryAiAssetStore aiAssetStore;
    private final RegistryFeatureFlagStore flagStore;
    private final RegistryTrafficPolicyStore trafficStore;
    private final RegistryTraceTopologyService traceTopologyService;
    private final RegistryPqcTransportService pqcTransport;

    private final Deque<Map<String, Object>> history = new ConcurrentLinkedDeque<>();

    public RegistryTelemetryBinder(ObjectProvider<MeterRegistry> meterRegistryProvider,
                                   RegistryInstanceStore instanceStore,
                                   RegistryWsSessionHub sessionHub,
                                   RegistryConfigStore configStore,
                                   RegistryFrontendStore frontendStore,
                                   ObjectProvider<RegistryAiAssetStore> aiProvider,
                                   ObjectProvider<RegistryFeatureFlagStore> flagProvider,
                                   ObjectProvider<RegistryTrafficPolicyStore> trafficProvider,
                                   ObjectProvider<RegistryTraceTopologyService> traceProvider,
                                   ObjectProvider<RegistryPqcTransportService> pqcProvider) {
        this.meterRegistry = meterRegistryProvider == null ? null : meterRegistryProvider.getIfAvailable();
        this.instanceStore = instanceStore;
        this.sessionHub = sessionHub;
        this.configStore = configStore;
        this.frontendStore = frontendStore;
        this.aiAssetStore = aiProvider == null ? null : aiProvider.getIfAvailable();
        this.flagStore = flagProvider == null ? null : flagProvider.getIfAvailable();
        this.trafficStore = trafficProvider == null ? null : trafficProvider.getIfAvailable();
        this.traceTopologyService = traceProvider == null ? null : traceProvider.getIfAvailable();
        this.pqcTransport = pqcProvider == null ? null : pqcProvider.getIfAvailable();
    }

    @PostConstruct
    public void bindMeters() {
        if (meterRegistry == null) return;
        Gauge.builder("xingshu_services_total", instanceStore, RegistryInstanceStore::countServices)
                .description("Registered backend microservices").register(meterRegistry);
        Gauge.builder("xingshu_instances_total", instanceStore, RegistryInstanceStore::countInstances)
                .description("Total registered instances").register(meterRegistry);
        Gauge.builder("xingshu_instances_healthy", instanceStore, RegistryInstanceStore::countHealthyInstances)
                .description("Healthy registered instances").register(meterRegistry);
        Gauge.builder("xingshu_grpc_active_sessions", sessionHub, RegistryWsSessionHub::activeSessionCount)
                .description("Active gRPC HTTP/2 bidirectional streams on this node").register(meterRegistry);
        Gauge.builder("xingshu_configs_total", configStore, RegistryConfigStore::countConfigs)
                .description("Total managed configurations").register(meterRegistry);
        Gauge.builder("xingshu_frontends_total", frontendStore, RegistryFrontendStore::countApps)
                .description("Total registered frontend/micro-frontend apps").register(meterRegistry);
        Gauge.builder("xingshu_ai_assets_total", this, b -> b.aiAssetStore == null ? 0 : b.aiAssetStore.countAssets())
                .description("Total AI/MCP/A2A assets").register(meterRegistry);
        Gauge.builder("xingshu_feature_flags_total", this, b -> b.flagStore == null ? 0 : b.flagStore.listFlags(null, null).size())
                .description("Total OpenFeature flags").register(meterRegistry);
        Gauge.builder("xingshu_traffic_policies_total", this, b -> b.trafficStore == null ? 0 : b.trafficStore.listPolicies(null, null, null).size())
                .description("Total traffic policies").register(meterRegistry);
        Gauge.builder("xingshu_observed_trace_edges", this, b -> b.traceTopologyService == null ? 0 : b.traceTopologyService.countEdges())
                .description("Total live observed trace topology edges").register(meterRegistry);
        Gauge.builder("xingshu_pqc_encrypted_requests_total", this, b -> b.pqcTransport == null ? 0 : b.pqcTransport.getEncryptedReqCount())
                .description("PQC encrypted control-plane requests").register(meterRegistry);
        Gauge.builder("xingshu_pqc_encrypted_responses_total", this, b -> b.pqcTransport == null ? 0 : b.pqcTransport.getEncryptedRespCount())
                .description("PQC encrypted control-plane responses").register(meterRegistry);
        sampleTick();
    }

    @Scheduled(fixedDelay = 30_000L, initialDelay = 30_000L)
    public void sampleTick() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = Math.max(1L, rt.maxMemory() / (1024 * 1024));
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("ts", Instant.now().toString());
        point.put("services", instanceStore.countServices());
        point.put("instances", instanceStore.countInstances());
        point.put("healthyInstances", instanceStore.countHealthyInstances());
        point.put("grpcSessions", sessionHub.activeSessionCount());
        point.put("heapUsedMb", usedMb);
        point.put("heapMaxMb", maxMb);
        history.addLast(point);
        while (history.size() > HISTORY_CAP) history.pollFirst();
    }

    public Map<String, Object> currentSnapshot() {
        if (history.isEmpty()) sampleTick();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("prometheusEndpoint", "/actuator/prometheus");
        out.put("metricPrefix", "xingshu_*");
        out.put("registeredGaugeCount", 12);
        out.put("latest", history.peekLast());
        out.put("series", new ArrayList<>(history));
        return out;
    }
}
