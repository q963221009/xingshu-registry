package com.dwl.registry.client.core;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 星枢 v1.1.0 零阻塞真实调用链边采集与批量上报器：
 * <p>在内存中按 (sourceService, targetService, targetPlane, protocol) 无锁聚合调用数、错误数、累计耗时、
 * 最大耗时与最近 TraceId，后台守护线程定期批量上报至 {@code /v1/data/telemetry/edges}。</p>
 */
public class DwlTraceEdgeReporter implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DwlTraceEdgeReporter.class);
    /** 聚合桶基数上限，避免异常高基数或网络长期中断导致内存无界增长 */
    static final int MAX_BUCKETS = 2_048;

    public record EdgeKey(String sourceService, String targetService, String targetPlane, String protocol) {}

    private static final class EdgeAcc {
        final AtomicLong calls = new AtomicLong(0L);
        final AtomicLong errors = new AtomicLong(0L);
        final AtomicLong totalLatencyMs = new AtomicLong(0L);
        final AtomicLong maxLatencyMs = new AtomicLong(0L);
        final AtomicReference<String> lastTraceId = new AtomicReference<>("");

        void record(long latencyMs, boolean error, String traceId) {
            calls.incrementAndGet();
            if (error) {
                errors.incrementAndGet();
            }
            long lat = Math.max(0L, latencyMs);
            totalLatencyMs.addAndGet(lat);
            maxLatencyMs.accumulateAndGet(lat, Math::max);
            if (traceId != null && !traceId.isBlank()) {
                lastTraceId.set(traceId.trim());
            }
        }
    }

    private final DwlRegistryGrpcClient client;
    private final DwlRegistryClientProperties props;
    private final ConcurrentHashMap<EdgeKey, EdgeAcc> buckets = new ConcurrentHashMap<>();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private ScheduledExecutorService scheduler;

    public DwlTraceEdgeReporter(DwlRegistryGrpcClient client, DwlRegistryClientProperties props) {
        this.client = client;
        this.props = props;
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        if (props == null || !props.isTraceTelemetryEnabled()) {
            return;
        }
        long intervalMs = Math.max(5_000L, props.getTraceFlushIntervalMs());
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "dwl-registry-trace-reporter");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleAtFixedRate(this::flushSafely, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 无锁记录一条服务间调用观测边（自动忽略空名或自环）。
     */
    public void recordEdge(String sourceService, String targetService, String targetPlane,
                           String protocol, long latencyMs, boolean error, String traceId) {
        if (props != null && !props.isTraceTelemetryEnabled()) {
            return;
        }
        String src = sourceService == null ? "" : sourceService.trim();
        String dst = targetService == null ? "" : targetService.trim();
        if (src.isEmpty() || dst.isEmpty() || src.equals(dst)) {
            return;
        }
        String planeRaw = targetPlane == null ? "SERVICE" : targetPlane.trim().toUpperCase(Locale.ROOT);
        String plane = ("AI_ASSET".equals(planeRaw) || "FRONTEND".equals(planeRaw)) ? planeRaw : "SERVICE";
        String protoRaw = protocol == null ? "HTTP" : protocol.trim().toUpperCase(Locale.ROOT);
        String proto = protoRaw.isEmpty() ? "HTTP" : protoRaw;

        EdgeKey key = new EdgeKey(src, dst, plane, proto);
        EdgeAcc existing = buckets.get(key);
        if (existing != null) {
            existing.record(latencyMs, error, traceId);
            return;
        }
        if (buckets.size() >= MAX_BUCKETS) {
            return;
        }
        buckets.computeIfAbsent(key, k -> new EdgeAcc()).record(latencyMs, error, traceId);
    }

    /**
     * 原子摘取当前聚合窗口中的所有观测边快照（清空窗口计数器）。
     */
    public List<Map<String, Object>> drainSnapshot() {
        if (buckets.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        List<EdgeKey> keys = new ArrayList<>(buckets.keySet());
        for (EdgeKey key : keys) {
            EdgeAcc acc = buckets.remove(key);
            if (acc == null) continue;
            long calls = acc.calls.get();
            if (calls <= 0) continue;
            long errors = acc.errors.get();
            long totalLat = acc.totalLatencyMs.get();
            long maxLat = acc.maxLatencyMs.get();
            double avgLat = Math.round((totalLat * 100.0) / calls) / 100.0;
            String traceId = acc.lastTraceId.get();

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sourceService", key.sourceService());
            item.put("targetService", key.targetService());
            item.put("targetPlane", key.targetPlane());
            item.put("protocol", key.protocol());
            item.put("calls", calls);
            item.put("callCount", calls);
            item.put("errorCount", errors);
            item.put("avgLatencyMs", avgLat);
            item.put("p95LatencyMs", (double) Math.max(maxLat, Math.round(avgLat)));
            if (traceId != null && !traceId.isBlank()) {
                item.put("traceId", traceId);
            }
            out.add(item);
        }
        return out;
    }

    public boolean flushNow() {
        List<Map<String, Object>> batch = drainSnapshot();
        if (batch.isEmpty()) {
            return true;
        }
        try {
            return client != null && client.ingestTraceEdges(batch);
        } catch (Exception e) {
            log.debug("[DWL-REG-SDK][TRACE] 上报调用链边失败（静默忽略）: {}", e.getMessage());
            return false;
        }
    }

    private void flushSafely() {
        try {
            flushNow();
        } catch (Exception ignored) {
        }
    }

    public int pendingBucketCount() {
        return buckets.size();
    }

    @Override
    public void close() {
        if (!started.compareAndSet(true, false)) return;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        flushSafely();
    }
}
