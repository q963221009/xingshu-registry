package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.ServiceSnapshot;
import com.dwl.registry.model.WsFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * 万级内存实时服务注册表引擎（微秒级无锁读视图 + 零拷贝预序列化快照 + 推空保护 + 断连毫秒摘流）。
 */
@Component
public class RegistryInstanceStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryInstanceStore.class);

    private final RegistryProperties properties;
    private final RegistryMetrics metrics;
    private final PushCoalescer pushCoalescer;
    private final ObjectMapper objectMapper;

    /** serviceKey -> 服务桶（支持万级实例 O(1) 并发分片读写） */
    private final ConcurrentHashMap<String, ServiceBucket> buckets = new ConcurrentHashMap<>(512);

    /** sessionId -> 绑定在此长连接上的实例引用集合（WebSocket 断开时毫秒级精确摘流） */
    private final ConcurrentHashMap<String, Set<InstanceRef>> sessionIndex = new ConcurrentHashMap<>(1024);

    /** 集群同步事件钩子（由 RegistryClusterSync 注入，避免循环依赖） */
    private volatile BiConsumer<String, RegistryInstance> clusterUpsertHook;
    private volatile BiConsumer<String, String> clusterRemoveHook;
    private volatile OrphanRemoveHook clusterOrphanRemoveHook;
    private volatile java.util.function.Predicate<String> ownerAliveChecker;

    /** 实例注册/变更监听器（如零配置 AI/MCP 资产自动发现） */
    private final List<java.util.function.Consumer<RegistryInstance>> registerListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public void addRegisterListener(java.util.function.Consumer<RegistryInstance> listener) {
        if (listener != null) {
            registerListeners.add(listener);
        }
    }

    /** 跨节点属主失联连续计数：要求连续 2 个巡检周期（≥10s）均判定失联才执行孤儿清理，杜绝瞬时抖动误摘引发脑裂 */
    private static final int OWNER_DEAD_STRIKE_THRESHOLD = 2;
    private final ConcurrentHashMap<String, Integer> ownerDeadStrikes = new ConcurrentHashMap<>();

    @FunctionalInterface
    public interface OrphanRemoveHook {
        void accept(String serviceKey, String instanceId, String deadOwnerNodeId);
    }

    public RegistryInstanceStore(RegistryProperties properties,
                                 RegistryMetrics metrics,
                                 PushCoalescer pushCoalescer,
                                 ObjectMapper objectMapper) {
        this.properties = properties;
        this.metrics = metrics;
        this.pushCoalescer = pushCoalescer;
        this.objectMapper = objectMapper;
    }

    public void setClusterHooks(BiConsumer<String, RegistryInstance> upsertHook,
                                BiConsumer<String, String> removeHook) {
        this.clusterUpsertHook = upsertHook;
        this.clusterRemoveHook = removeHook;
    }

    public void setOrphanRemoveHook(OrphanRemoveHook orphanRemoveHook) {
        this.clusterOrphanRemoveHook = orphanRemoveHook;
    }

    public void setOwnerAliveChecker(java.util.function.Predicate<String> checker) {
        this.ownerAliveChecker = checker;
    }

    /**
     * 注册或覆盖实例（支持 WS 绑定或 HTTP 临时/持久实例）。
     */
    public RegistryInstance register(RegistryInstance input, boolean fromClusterSync) {
        String ns = normalizeNs(input.getNamespaceId());
        String grp = normalizeGroup(input.getGroupName());
        String svc = input.getServiceName() == null ? "" : input.getServiceName().trim();
        if (svc.isEmpty()) {
            throw new IllegalArgumentException("serviceName 不能为空");
        }
        String ip = input.getIp() == null ? "" : input.getIp().trim();
        if (ip.isEmpty() || input.getPort() <= 0 || input.getPort() > 65535) {
            throw new IllegalArgumentException("ip 与合法端口 (1-65535) 不能为空");
        }
        String cluster = (input.getClusterName() == null || input.getClusterName().isBlank()) ? "DEFAULT" : input.getClusterName().trim();
        String instanceId = (input.getInstanceId() == null || input.getInstanceId().isBlank())
                ? RegistryInstance.buildInstanceId(ip, input.getPort(), cluster)
                : input.getInstanceId().trim();

        long now = System.currentTimeMillis();
        String serviceKey = RegistryInstance.buildServiceKey(ns, grp, svc);
        ServiceBucket bucket = buckets.computeIfAbsent(serviceKey,
                k -> new ServiceBucket(ns, grp, svc, properties.getDefaultProtectThreshold()));

        RegistryInstance prev = bucket.instances.get(instanceId);
        // 保留运维侧手动下线或调权的状态（当同名实例重新心跳/重连时不被覆盖，除非显式通过运维接口变更）
        boolean enabled = prev != null ? prev.isEnabled() : input.isEnabled();
        double weight = prev != null ? prev.getWeight() : (input.getWeight() > 0 ? input.getWeight() : 1.0d);

        RegistryInstance saved = RegistryInstance.builder()
                .namespaceId(ns)
                .groupName(grp)
                .serviceName(svc)
                .instanceId(instanceId)
                .ip(ip)
                .port(input.getPort())
                .weight(weight)
                .healthy(true)
                .enabled(enabled)
                .ephemeral(input.isEphemeral())
                .clusterName(cluster)
                .metadata(input.getMetadata() != null ? new LinkedHashMap<>(input.getMetadata()) : new LinkedHashMap<>())
                .registeredAtMs(prev != null ? prev.getRegisteredAtMs() : now)
                .lastBeatMs(now)
                .sessionId(input.getSessionId())
                .ownerNodeId(fromClusterSync ? input.getOwnerNodeId() : properties.resolveNodeId())
                .build();

        bucket.instances.put(instanceId, saved);
        if (prev != null && prev.getSessionId() != null && !prev.getSessionId().isBlank()
                && !prev.getSessionId().equals(saved.getSessionId())) {
            removeSessionIndexRef(prev.getSessionId(), new InstanceRef(serviceKey, instanceId));
        }
        if (saved.getSessionId() != null && !saved.getSessionId().isBlank()) {
            sessionIndex.computeIfAbsent(saved.getSessionId(), k -> ConcurrentHashMap.newKeySet())
                    .add(new InstanceRef(serviceKey, instanceId));
        }

        boolean topologyChanged = (prev == null)
                || !prev.isHealthy()
                || prev.isEnabled() != saved.isEnabled()
                || Double.compare(prev.getWeight(), saved.getWeight()) != 0
                || !prev.getMetadata().equals(saved.getMetadata())
                || !java.util.Objects.equals(prev.getOwnerNodeId(), saved.getOwnerNodeId());

        metrics.incRegister();
        if (topologyChanged) {
            rebuildSnapshot(bucket);
            pushCoalescer.scheduleServicePush(serviceKey);
            if (!fromClusterSync && clusterUpsertHook != null) {
                clusterUpsertHook.accept(serviceKey, saved);
            }
            for (var listener : registerListeners) {
                try {
                    listener.accept(saved);
                } catch (Exception ignored) {}
            }
        }
        return saved;
    }

    /**
     * 轻量心跳续约（仅更新 lastBeatMs，不触发快照重建与广播，万级 QPS 零 GC）。
     */
    public boolean heartbeat(String namespaceId, String groupName, String serviceName, String instanceId) {
        String serviceKey = RegistryInstance.buildServiceKey(namespaceId, groupName, serviceName);
        ServiceBucket bucket = buckets.get(serviceKey);
        if (bucket == null) {
            return false;
        }
        RegistryInstance inst = bucket.instances.get(instanceId);
        if (inst == null) {
            return false;
        }
        inst.setLastBeatMs(System.currentTimeMillis());
        metrics.incHeartbeat();
        if (!inst.isHealthy()) {
            inst.setHealthy(true);
            rebuildSnapshot(bucket);
            pushCoalescer.scheduleServicePush(serviceKey);
        }
        return true;
    }

    /**
     * 主动摘除实例。
     */
    public boolean deregister(String namespaceId, String groupName, String serviceName, String instanceId, boolean fromClusterSync) {
        String serviceKey = RegistryInstance.buildServiceKey(namespaceId, groupName, serviceName);
        return deregisterByKey(serviceKey, instanceId, fromClusterSync);
    }

    public boolean deregisterByKey(String serviceKey, String instanceId, boolean fromClusterSync) {
        return deregisterByKeyIfOwner(serviceKey, instanceId, null, fromClusterSync);
    }

    /**
     * 带属主校验的摘流（防止旧属主节点宕机/优雅关闭时的延迟 INST_REMOVE 误删已重连到新属主节点的活跃实例）。
     */
    public boolean deregisterByKeyIfOwner(String serviceKey, String instanceId, String expectedOwnerNodeId, boolean fromClusterSync) {
        ServiceBucket bucket = buckets.get(serviceKey);
        if (bucket == null) {
            return false;
        }
        if (expectedOwnerNodeId != null && !expectedOwnerNodeId.isBlank()) {
            RegistryInstance current = bucket.instances.get(instanceId);
            if (current == null) {
                return false;
            }
            if (current.getOwnerNodeId() != null && !current.getOwnerNodeId().isBlank()
                    && !expectedOwnerNodeId.equals(current.getOwnerNodeId())) {
                log.debug("[DWL-REG][CLUSTER] 忽略过期摘流事件 serviceKey={}, id={}, staleOwner={}, currentOwner={}",
                        serviceKey, instanceId, expectedOwnerNodeId, current.getOwnerNodeId());
                return false;
            }
        }
        RegistryInstance removed = bucket.instances.remove(instanceId);
        if (removed == null) {
            return false;
        }
        if (removed.getSessionId() != null) {
            removeSessionIndexRef(removed.getSessionId(), new InstanceRef(serviceKey, instanceId));
        }
        metrics.incDeregister();
        rebuildSnapshot(bucket);
        pushCoalescer.scheduleServicePush(serviceKey);
        if (!fromClusterSync && clusterRemoveHook != null) {
            clusterRemoveHook.accept(serviceKey, instanceId);
        }
        return true;
    }

    /**
     * WebSocket 断连回调：毫秒级摘除该会话绑定的全部临时实例。
     */
    public int deregisterBySession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return 0;
        }
        Set<InstanceRef> refs = sessionIndex.remove(sessionId);
        if (refs == null || refs.isEmpty()) {
            return 0;
        }
        int removed = 0;
        for (InstanceRef ref : refs) {
            ServiceBucket bucket = buckets.get(ref.serviceKey());
            if (bucket == null) continue;
            RegistryInstance inst = bucket.instances.get(ref.instanceId());
            if (inst != null && inst.isEphemeral() && sessionId.equals(inst.getSessionId())) {
                if (deregisterByKey(ref.serviceKey(), ref.instanceId(), false)) {
                    removed++;
                }
            }
        }
        return removed;
    }

    /**
     * 运维治理：动态修改实例上下线状态、权重或元数据（立即生效并广播推送）。
     */
    public RegistryInstance updateGovernance(String namespaceId, String groupName, String serviceName,
                                             String instanceId, Boolean enabled, Double weight, Map<String, String> metadata) {
        String serviceKey = RegistryInstance.buildServiceKey(namespaceId, groupName, serviceName);
        ServiceBucket bucket = buckets.get(serviceKey);
        if (bucket == null) {
            return null;
        }
        RegistryInstance inst = bucket.instances.get(instanceId);
        if (inst == null) {
            return null;
        }
        boolean newEnabled = enabled != null ? enabled : inst.isEnabled();
        double newWeight = (weight != null && weight >= 0d && weight <= 1000d) ? weight : inst.getWeight();
        Map<String, String> newMetadata = metadata != null
                ? new LinkedHashMap<>(metadata)
                : (inst.getMetadata() != null ? new LinkedHashMap<>(inst.getMetadata()) : new LinkedHashMap<>());
        // 构造不可变风格新副本原子替换，避免并发修改正在被无锁快照读取的实例对象
        RegistryInstance updated = RegistryInstance.builder()
                .namespaceId(inst.getNamespaceId())
                .groupName(inst.getGroupName())
                .serviceName(inst.getServiceName())
                .instanceId(inst.getInstanceId())
                .ip(inst.getIp())
                .port(inst.getPort())
                .weight(newWeight)
                .healthy(inst.isHealthy())
                .enabled(newEnabled)
                .ephemeral(inst.isEphemeral())
                .clusterName(inst.getClusterName())
                .metadata(newMetadata)
                .registeredAtMs(inst.getRegisteredAtMs())
                .lastBeatMs(inst.getLastBeatMs())
                .sessionId(inst.getSessionId())
                .ownerNodeId(inst.getOwnerNodeId())
                .build();
        bucket.instances.put(instanceId, updated);
        rebuildSnapshot(bucket);
        pushCoalescer.scheduleServicePush(serviceKey);
        if (clusterUpsertHook != null) {
            clusterUpsertHook.accept(serviceKey, updated);
        }
        return updated;
    }

    private void removeSessionIndexRef(String sessionId, InstanceRef ref) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        Set<InstanceRef> refs = sessionIndex.get(sessionId);
        if (refs != null) {
            refs.remove(ref);
            if (refs.isEmpty()) {
                sessionIndex.remove(sessionId, refs);
            }
        }
    }

    /**
     * 设置单个服务的保护阈值（0.0 ~ 1.0）。
     */
    public void setProtectThreshold(String namespaceId, String groupName, String serviceName, double threshold) {
        double safe = Math.max(0d, Math.min(1d, threshold));
        String serviceKey = RegistryInstance.buildServiceKey(namespaceId, groupName, serviceName);
        ServiceBucket bucket = buckets.computeIfAbsent(serviceKey,
                k -> new ServiceBucket(normalizeNs(namespaceId), normalizeGroup(groupName), serviceName, safe));
        bucket.protectThreshold = safe;
        rebuildSnapshot(bucket);
    }

    /**
     * 高并发服务发现读视图（100% 命中内存不可变快照，微秒级响应、零锁、零 Redis IO）。
     */
    public ServiceSnapshot getSnapshot(String namespaceId, String groupName, String serviceName, boolean healthyOnly) {
        metrics.incDiscoverRead();
        String ns = normalizeNs(namespaceId);
        String grp = normalizeGroup(groupName);
        String serviceKey = RegistryInstance.buildServiceKey(ns, grp, serviceName);
        ServiceBucket bucket = buckets.get(serviceKey);
        if (bucket == null) {
            return ServiceSnapshot.builder()
                    .namespaceId(ns)
                    .groupName(grp)
                    .serviceName(serviceName)
                    .revision(0L)
                    .updatedAtMs(System.currentTimeMillis())
                    .protectThreshold(properties.getDefaultProtectThreshold())
                    .instances(Collections.emptyList())
                    .build();
        }
        return healthyOnly ? bucket.routableSnapshot : bucket.fullSnapshot;
    }

    public ServiceSnapshot getSnapshotByKey(String serviceKey, boolean healthyOnly) {
        ServiceBucket bucket = buckets.get(serviceKey);
        if (bucket == null) {
            return null;
        }
        return healthyOnly ? bucket.routableSnapshot : bucket.fullSnapshot;
    }

    /**
     * 获取预序列化好的 WebSocket 推送帧 JSON 字符串（零拷贝广播给 N 个订阅者）。
     */
    public String getPreSerializedPushFrame(String serviceKey) {
        ServiceBucket bucket = buckets.get(serviceKey);
        return bucket == null ? null : bucket.cachedPushFrameJson;
    }

    /**
     * 查询某命名空间下的全部服务摘要列表（供 apps/ops 平台运营中心展示）。
     */
    public List<Map<String, Object>> listServices(String namespaceId, String keyword) {
        String nsFilter = (namespaceId == null || namespaceId.isBlank()) ? null : namespaceId.trim();
        String kw = (keyword == null || keyword.isBlank()) ? null : keyword.trim().toLowerCase();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ServiceBucket bucket : buckets.values()) {
            if (nsFilter != null && !nsFilter.equals(bucket.namespaceId)) continue;
            if (kw != null && !bucket.serviceName.toLowerCase().contains(kw) && !bucket.groupName.toLowerCase().contains(kw)) continue;
            ServiceSnapshot snap = bucket.fullSnapshot;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("namespaceId", bucket.namespaceId);
            row.put("groupName", bucket.groupName);
            row.put("serviceName", bucket.serviceName);
            row.put("serviceKey", RegistryInstance.buildServiceKey(bucket.namespaceId, bucket.groupName, bucket.serviceName));
            row.put("totalCount", snap.getTotalCount());
            row.put("healthyCount", snap.getHealthyCount());
            row.put("protectThreshold", bucket.protectThreshold);
            row.put("protectTriggered", bucket.routableSnapshot.isProtectTriggered());
            row.put("revision", snap.getRevision());
            row.put("updatedAtMs", snap.getUpdatedAtMs());
            rows.add(row);
        }
        rows.sort(Comparator.comparing(m -> String.valueOf(m.get("serviceName"))));
        return rows;
    }

    public List<String> listServiceNames(String namespaceId, String groupName) {
        String ns = normalizeNs(namespaceId);
        String grp = normalizeGroup(groupName);
        List<String> names = new ArrayList<>();
        for (ServiceBucket bucket : buckets.values()) {
            if (ns.equals(bucket.namespaceId) && grp.equals(bucket.groupName) && !bucket.instances.isEmpty()) {
                names.add(bucket.serviceName);
            }
        }
        Collections.sort(names);
        return names;
    }

    public int countServices() {
        int c = 0;
        for (ServiceBucket b : buckets.values()) {
            if (!b.instances.isEmpty()) c++;
        }
        return c;
    }

    public int countInstances() {
        int c = 0;
        for (ServiceBucket b : buckets.values()) {
            c += b.instances.size();
        }
        return c;
    }

    public int countHealthyInstances() {
        int c = 0;
        for (ServiceBucket b : buckets.values()) {
            c += b.fullSnapshot.getHealthyCount();
        }
        return c;
    }

    public int countServicesByNamespace(String namespaceId) {
        int c = 0;
        for (ServiceBucket b : buckets.values()) {
            if (namespaceId.equals(b.namespaceId) && !b.instances.isEmpty()) c++;
        }
        return c;
    }

    public boolean hasInstance(String serviceKey, String instanceId) {
        ServiceBucket bucket = buckets.get(serviceKey);
        return bucket != null && bucket.instances.containsKey(instanceId);
    }

    /**
     * 列出本节点自身持有的全部活跃实例（供反熵对账定期自愈，防止 Redis 抖动或误摘导致脑裂）。
     */
    public Map<String, List<RegistryInstance>> listOwnActiveInstances() {
        String selfNodeId = properties.resolveNodeId();
        Map<String, List<RegistryInstance>> result = new LinkedHashMap<>();
        for (Map.Entry<String, ServiceBucket> entry : buckets.entrySet()) {
            List<RegistryInstance> mine = null;
            for (RegistryInstance inst : entry.getValue().instances.values()) {
                if (selfNodeId.equals(inst.getOwnerNodeId())) {
                    if (mine == null) mine = new ArrayList<>();
                    mine.add(inst);
                }
            }
            if (mine != null && !mine.isEmpty()) {
                result.put(entry.getKey(), mine);
            }
        }
        return result;
    }

    /**
     * 定时心跳超时巡检（每 5 秒扫一次，仅处理超过 instanceTtlMs 的临时实例）。
     */
    @Scheduled(fixedDelay = 5000L)
    public void evictExpiredInstances() {
        long now = System.currentTimeMillis();
        long ttl = Math.max(5_000L, properties.getInstanceTtlMs());
        long hardEvictTtl = ttl * 2L;
        String selfNodeId = properties.resolveNodeId();
        // 每个巡检周期对每个远端属主仅判定一次，累计连续失联次数达到阈值（2次）才收割，杜绝单次心跳抖动误摘引发脑裂
        Map<String, Boolean> tickOwnerConfirmedDead = new LinkedHashMap<>();
        for (Map.Entry<String, ServiceBucket> entry : buckets.entrySet()) {
            ServiceBucket bucket = entry.getValue();
            boolean changed = false;
            for (RegistryInstance inst : new ArrayList<>(bucket.instances.values())) {
                if (!inst.isEphemeral()) continue;
                String owner = inst.getOwnerNodeId();
                // 属主为其他节点时：若属主节点在线则跳过（由属主维护心跳）；若属主节点连续失联达阈值，由存活节点接管清理孤儿实例
                if (owner != null && !owner.isBlank() && !selfNodeId.equals(owner)) {
                    boolean confirmedDead = tickOwnerConfirmedDead.computeIfAbsent(owner, o -> {
                        if (ownerAliveChecker == null || ownerAliveChecker.test(o)) {
                            ownerDeadStrikes.remove(o);
                            return false;
                        }
                        int strikes = ownerDeadStrikes.merge(o, 1, Integer::sum);
                        if (strikes < OWNER_DEAD_STRIKE_THRESHOLD) {
                            log.warn("[DWL-REG][CLUSTER] 节点 {} 心跳疑似失联（第 {}/{} 次），暂缓孤儿收割观察中",
                                    o, strikes, OWNER_DEAD_STRIKE_THRESHOLD);
                            return false;
                        }
                        return true;
                    });
                    if (!confirmedDead) {
                        continue;
                    }
                    if (bucket.instances.remove(inst.getInstanceId()) != null) {
                        changed = true;
                        metrics.incDeregister();
                        log.warn("[DWL-REG][CLUSTER] 检测到确认宕机属主 {}，已自动清理孤儿实例 service={}, id={}",
                                owner, bucket.serviceName, inst.getInstanceId());
                        if (clusterOrphanRemoveHook != null) {
                            clusterOrphanRemoveHook.accept(entry.getKey(), inst.getInstanceId(), owner);
                        } else if (clusterRemoveHook != null) {
                            clusterRemoveHook.accept(entry.getKey(), inst.getInstanceId());
                        }
                    }
                    continue;
                }
                long idle = now - inst.getLastBeatMs();
                if (idle > hardEvictTtl) {
                    if (bucket.instances.remove(inst.getInstanceId()) != null) {
                        changed = true;
                        metrics.incDeregister();
                        if (clusterRemoveHook != null) {
                            clusterRemoveHook.accept(entry.getKey(), inst.getInstanceId());
                        }
                    }
                } else if (idle > ttl && inst.isHealthy()) {
                    inst.setHealthy(false);
                    changed = true;
                }
            }
            if (changed) {
                rebuildSnapshot(bucket);
                pushCoalescer.scheduleServicePush(entry.getKey());
            }
        }
    }

    /**
     * 重建不可变全量快照 + 路由快照（含推空保护阈值计算）+ 预序列化 WS 推送 JSON。
     */
    private void rebuildSnapshot(ServiceBucket bucket) {
        List<RegistryInstance> all = new ArrayList<>(bucket.instances.values());
        all.sort(Comparator.comparing(RegistryInstance::getInstanceId));

        List<RegistryInstance> routable = new ArrayList<>(all.size());
        int healthy = 0;
        for (RegistryInstance inst : all) {
            if (inst.isRoutable()) {
                healthy++;
                routable.add(inst);
            }
        }

        int total = all.size();
        boolean protectTriggered = false;
        List<RegistryInstance> effectiveRoutable = routable;
        // 保护阈值：当存在实例但健康比例低于阈值时，触发 Fail-Open 返回全量启用实例防止雪崩推空
        if (total > 0 && bucket.protectThreshold > 0d) {
            double ratio = (double) healthy / (double) total;
            if (ratio < bucket.protectThreshold) {
                protectTriggered = true;
                metrics.incProtectTriggered();
                List<RegistryInstance> fallback = new ArrayList<>(total);
                for (RegistryInstance inst : all) {
                    if (inst.isEnabled() && inst.getWeight() > 0d) {
                        fallback.add(inst);
                    }
                }
                effectiveRoutable = fallback.isEmpty() ? all : fallback;
            }
        }

        long rev = bucket.revisionGen.incrementAndGet();
        long now = System.currentTimeMillis();

        ServiceSnapshot fullSnap = ServiceSnapshot.builder()
                .namespaceId(bucket.namespaceId)
                .groupName(bucket.groupName)
                .serviceName(bucket.serviceName)
                .revision(rev)
                .updatedAtMs(now)
                .totalCount(total)
                .healthyCount(healthy)
                .protectThreshold(bucket.protectThreshold)
                .protectTriggered(protectTriggered)
                .instances(Collections.unmodifiableList(all))
                .build();

        ServiceSnapshot routeSnap = ServiceSnapshot.builder()
                .namespaceId(bucket.namespaceId)
                .groupName(bucket.groupName)
                .serviceName(bucket.serviceName)
                .revision(rev)
                .updatedAtMs(now)
                .totalCount(total)
                .healthyCount(healthy)
                .protectThreshold(bucket.protectThreshold)
                .protectTriggered(protectTriggered)
                .instances(Collections.unmodifiableList(effectiveRoutable))
                .build();

        bucket.fullSnapshot = fullSnap;
        bucket.routableSnapshot = routeSnap;

        try {
            WsFrame frame = WsFrame.builder()
                    .type("PUSH_SERVICE")
                    .namespaceId(bucket.namespaceId)
                    .groupName(bucket.groupName)
                    .serviceName(bucket.serviceName)
                    .revision(rev)
                    .snapshot(routeSnap)
                    .build();
            bucket.cachedPushFrameJson = objectMapper.writeValueAsString(frame);
        } catch (Exception e) {
            log.warn("[DWL-REG] 预序列化服务快照失败 service={}: {}", bucket.serviceName, e.getMessage());
        }
    }

    private static String normalizeNs(String ns) {
        return (ns == null || ns.isBlank()) ? "public" : ns.trim();
    }

    private static String normalizeGroup(String group) {
        return (group == null || group.isBlank()) ? "DEFAULT_GROUP" : group.trim();
    }

    private record InstanceRef(String serviceKey, String instanceId) {}

    static final class ServiceBucket {
        final String namespaceId;
        final String groupName;
        final String serviceName;
        final ConcurrentHashMap<String, RegistryInstance> instances = new ConcurrentHashMap<>();
        final AtomicLong revisionGen = new AtomicLong(0L);
        volatile double protectThreshold;
        volatile ServiceSnapshot fullSnapshot;
        volatile ServiceSnapshot routableSnapshot;
        volatile String cachedPushFrameJson;

        ServiceBucket(String namespaceId, String groupName, String serviceName, double protectThreshold) {
            this.namespaceId = namespaceId;
            this.groupName = groupName;
            this.serviceName = serviceName;
            this.protectThreshold = protectThreshold;
            ServiceSnapshot empty = ServiceSnapshot.builder()
                    .namespaceId(namespaceId)
                    .groupName(groupName)
                    .serviceName(serviceName)
                    .revision(0L)
                    .updatedAtMs(System.currentTimeMillis())
                    .protectThreshold(protectThreshold)
                    .instances(Collections.emptyList())
                    .build();
            this.fullSnapshot = empty;
            this.routableSnapshot = empty;
        }
    }
}
