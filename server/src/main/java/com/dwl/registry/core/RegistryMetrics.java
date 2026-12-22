package com.dwl.registry.core;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 万级注册与配置中心实时观测指标（无锁 LongAdder，零并发争用）。
 */
@Component
public class RegistryMetrics {

    private final LongAdder registerTotal = new LongAdder();
    private final LongAdder deregisterTotal = new LongAdder();
    private final LongAdder heartbeatTotal = new LongAdder();
    private final LongAdder discoverReadTotal = new LongAdder();
    private final LongAdder pushEventsRequested = new LongAdder();
    private final LongAdder pushEventsCoalesced = new LongAdder();
    private final LongAdder pushFramesDelivered = new LongAdder();
    private final LongAdder protectTriggeredTotal = new LongAdder();
    private final LongAdder configPublishTotal = new LongAdder();
    private final LongAdder configReadTotal = new LongAdder();
    private final AtomicLong startedAtMs = new AtomicLong(System.currentTimeMillis());

    public void incRegister() { registerTotal.increment(); }
    public void incDeregister() { deregisterTotal.increment(); }
    public void incHeartbeat() { heartbeatTotal.increment(); }
    public void incDiscoverRead() { discoverReadTotal.increment(); }
    public void incPushRequested() { pushEventsRequested.increment(); }
    public void incPushCoalesced() { pushEventsCoalesced.increment(); }
    public void addPushDelivered(long count) { pushFramesDelivered.add(count); }
    public void incProtectTriggered() { protectTriggeredTotal.increment(); }
    public void incConfigPublish() { configPublishTotal.increment(); }
    public void incConfigRead() { configReadTotal.increment(); }

    public Map<String, Object> snapshot(int activeWsSessions, int serviceCount, int instanceCount, int healthyCount, int configCount) {
        long req = pushEventsRequested.sum();
        long coal = pushEventsCoalesced.sum();
        double coalesceRatio = req == 0 ? 0d : Math.round(((double) Math.max(0, req - coal) / req) * 10000d) / 100d;

        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("uptimeSec", (System.currentTimeMillis() - startedAtMs.get()) / 1000L);
        m.put("activeWsSessions", activeWsSessions);
        m.put("serviceCount", serviceCount);
        m.put("instanceCount", instanceCount);
        m.put("healthyInstanceCount", healthyCount);
        m.put("configCount", configCount);
        m.put("registerTotal", registerTotal.sum());
        m.put("deregisterTotal", deregisterTotal.sum());
        m.put("heartbeatTotal", heartbeatTotal.sum());
        m.put("discoverReadTotal", discoverReadTotal.sum());
        m.put("pushEventsRequested", req);
        m.put("pushBatchesEmitted", coal);
        m.put("pushCoalesceSavedPct", coalesceRatio);
        m.put("pushFramesDelivered", pushFramesDelivered.sum());
        m.put("protectTriggeredTotal", protectTriggeredTotal.sum());
        m.put("configPublishTotal", configPublishTotal.sum());
        m.put("configReadTotal", configReadTotal.sum());
        m.put("heapUsedMb", usedMb);
        m.put("heapMaxMb", maxMb);
        return m;
    }
}
