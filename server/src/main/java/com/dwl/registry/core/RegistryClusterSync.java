package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.RegistryInstance;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 多副本集群增量同步引擎（Redis 分片 Hash + Redis Stream）。
 *
 * <p>设计要点：
 * <ul>
 *   <li>无 Raft 复杂度：每个 dwl-registry 副本完全无状态，可 3~5 副本水平扩容；</li>
 *   <li>读请求零打 Redis：仅在实例上下线 / 配置发布时写 Redis 分片 Hash 并追加 Stream 增量事件；</li>
 *   <li>冷启动预热：新副本上线时一次性从 Redis 恢复全量活跃实例到本机内存；</li>
 *   <li>单机容灾：若 Redis 不可用或关闭 cluster-sync，自动平滑退化为单机内存模式不阻塞启动。</li>
 * </ul>
 */
@Component
public class RegistryClusterSync {

    private static final Logger log = LoggerFactory.getLogger(RegistryClusterSync.class);

    private static final String STREAM_KEY = "dwl:reg:stream:events";
    private static final String SERVICE_INDEX_KEY = "dwl:reg:services";
    private static final String SERVICE_HASH_PREFIX = "dwl:reg:svc:";
    private static final String NODE_INDEX_KEY = "dwl:reg:nodes";
    private static final String NODE_KEY_PREFIX = "dwl:reg:node:";
    /** 节点心跳 TTL 提升至 45s（配合独立心跳线程每 5s 续约，9 倍冗余，彻底免疫慢任务饥饿） */
    private static final long NODE_HEARTBEAT_TTL_SEC = 45L;

    private final RegistryProperties properties;
    private final RegistryInstanceStore instanceStore;
    private final RegistryWsSessionHub sessionHub;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final long startedAtMs = System.currentTimeMillis();
    private volatile String lastStreamId = "$";
    private ExecutorService pollerExecutor;
    private java.util.concurrent.ScheduledExecutorService heartbeatScheduler;
    private volatile java.util.function.Consumer<String> configInvalidateHook;

    public RegistryClusterSync(RegistryProperties properties,
                               RegistryInstanceStore instanceStore,
                               RegistryWsSessionHub sessionHub,
                               ObjectMapper objectMapper,
                               ObjectProvider<StringRedisTemplate> redisProvider) {
        this.properties = properties;
        this.instanceStore = instanceStore;
        this.sessionHub = sessionHub;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisProvider.getIfAvailable();
    }

    public void setConfigInvalidateHook(java.util.function.Consumer<String> hook) {
        this.configInvalidateHook = hook;
    }

    @PostConstruct
    public void start() {
        instanceStore.setClusterHooks(this::publishInstanceUpsert, this::publishInstanceRemove);
        instanceStore.setOrphanRemoveHook(this::publishOrphanRemove);
        instanceStore.setOwnerAliveChecker(this::isOwnerNodeAlive);
        if (properties.isStandaloneForced() || redisTemplate == null) {
            log.info("[DWL-REG] 以独立单节点模式运行 (mode={}, nodeId={})",
                    properties.getClusterMode(), properties.resolveNodeId());
            return;
        }
        try {
            running.set(true);
            reportNodeHeartbeat();
            warmUpFromRedis();
            // 独立守护线程执行节点心跳（5s 周期 / 45s TTL）与反熵全量对账（20s 周期），绝不与前端探活等 @Scheduled 共享单线程
            heartbeatScheduler = Executors.newScheduledThreadPool(2, r -> {
                Thread t = new Thread(r, "dwl-reg-cluster-hb");
                t.setDaemon(true);
                return t;
            });
            heartbeatScheduler.scheduleWithFixedDelay(this::reportNodeHeartbeat, 5L, 5L, java.util.concurrent.TimeUnit.SECONDS);
            heartbeatScheduler.scheduleWithFixedDelay(this::reconcileWithRedis, 20L, 20L, java.util.concurrent.TimeUnit.SECONDS);
            pollerExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "dwl-reg-cluster-stream");
                t.setDaemon(true);
                return t;
            });
            pollerExecutor.submit(this::pollStreamLoop);
            log.info("[DWL-REG] Redis Stream 动态多节点集群同步+反熵自愈已启动 nodeId={}", properties.resolveNodeId());
        } catch (Exception e) {
            running.set(false);
            log.warn("[DWL-REG] Redis 不可达，AUTO 模式自动降级为单节点运行（不影响启动）: {}", e.getMessage());
        }
    }

    private void warmUpFromRedis() {
        Set<String> serviceKeys = redisTemplate.opsForSet().members(SERVICE_INDEX_KEY);
        if (serviceKeys == null || serviceKeys.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        long maxIdle = Math.max(10_000L, properties.getInstanceTtlMs() * 2L);
        int restored = 0;
        for (String sk : serviceKeys) {
            Map<Object, Object> entries = redisTemplate.opsForHash().entries(SERVICE_HASH_PREFIX + sk);
            if (entries == null || entries.isEmpty()) continue;
            for (Object val : entries.values()) {
                try {
                    RegistryInstance inst = objectMapper.readValue(String.valueOf(val), RegistryInstance.class);
                    boolean ownerAlive = inst.getOwnerNodeId() != null && !inst.getOwnerNodeId().isBlank()
                            && Boolean.TRUE.equals(redisTemplate.hasKey(NODE_KEY_PREFIX + inst.getOwnerNodeId()));
                    if (!inst.isEphemeral() || ownerAlive || (now - inst.getLastBeatMs()) < maxIdle) {
                        instanceStore.register(inst, true);
                        restored++;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        log.info("[DWL-REG] 冷启动从 Redis 恢复活跃实例 {} 个", restored);
    }

    public void reportNodeHeartbeat() {
        if (!running.get() || redisTemplate == null) return;
        try {
            String nodeId = properties.resolveNodeId();
            Map<String, Object> info = buildSelfNodeInfo();
            String json = objectMapper.writeValueAsString(info);
            redisTemplate.opsForSet().add(NODE_INDEX_KEY, nodeId);
            redisTemplate.opsForValue().set(NODE_KEY_PREFIX + nodeId, json, Duration.ofSeconds(NODE_HEARTBEAT_TTL_SEC));
        } catch (Exception e) {
            log.debug("[DWL-REG][CLUSTER] 节点心跳上报失败: {}", e.getMessage());
        }
    }

    /**
     * 多节点反熵全量自愈对账（每 20 秒执行一次）：
     * <ol>
     *   <li>本节点持有的活跃实例若在 Redis Hash 缺失则自动补写并广播，自愈 Redis 重启或误摘；</li>
     *   <li>其他存活属主在 Redis Hash 中存在但本机内存缺失的实例自动补全到本地，彻底消灭跨节点脑裂。</li>
     * </ol>
     */
    public void reconcileWithRedis() {
        if (!running.get() || redisTemplate == null) return;
        try {
            String selfNodeId = properties.resolveNodeId();
            // 1. 确保本节点持有的全部活跃实例在 Redis 中完整存在
            Map<String, List<RegistryInstance>> ownInstances = instanceStore.listOwnActiveInstances();
            int republished = 0;
            for (Map.Entry<String, List<RegistryInstance>> entry : ownInstances.entrySet()) {
                String sk = entry.getKey();
                for (RegistryInstance inst : entry.getValue()) {
                    Object existing = redisTemplate.opsForHash().get(SERVICE_HASH_PREFIX + sk, inst.getInstanceId());
                    if (existing == null) {
                        publishInstanceUpsert(sk, inst);
                        republished++;
                    }
                }
            }
            // 2. 补齐其他存活节点持有但本机缺失的实例（反熵自愈脑裂）
            Set<String> serviceKeys = redisTemplate.opsForSet().members(SERVICE_INDEX_KEY);
            int healed = 0;
            if (serviceKeys != null) {
                for (String sk : serviceKeys) {
                    Map<Object, Object> entries = redisTemplate.opsForHash().entries(SERVICE_HASH_PREFIX + sk);
                    if (entries == null || entries.isEmpty()) continue;
                    for (Object val : entries.values()) {
                        try {
                            RegistryInstance inst = objectMapper.readValue(String.valueOf(val), RegistryInstance.class);
                            String owner = inst.getOwnerNodeId();
                            if (owner == null || owner.isBlank() || selfNodeId.equals(owner)) {
                                continue;
                            }
                            if (instanceStore.hasInstance(sk, inst.getInstanceId())) {
                                continue;
                            }
                            if (!inst.isEphemeral() || Boolean.TRUE.equals(redisTemplate.hasKey(NODE_KEY_PREFIX + owner))) {
                                instanceStore.register(inst, true);
                                healed++;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            if (republished > 0 || healed > 0) {
                log.info("[DWL-REG][RECONCILE] 反熵自愈完成 nodeId={}, republishedOwn={}, healedPeer={}",
                        selfNodeId, republished, healed);
            }
        } catch (Exception e) {
            log.debug("[DWL-REG][RECONCILE] 反熵对账周期跳过: {}", e.getMessage());
        }
    }

    public boolean isOwnerNodeAlive(String ownerNodeId) {
        if (ownerNodeId == null || ownerNodeId.isBlank() || properties.resolveNodeId().equals(ownerNodeId)) {
            return true;
        }
        // 启动前 45 秒宽限期不做跨节点孤儿收割，避免滚动发版窗口误判
        if (System.currentTimeMillis() - startedAtMs < 45_000L) {
            return true;
        }
        if (!running.get() || redisTemplate == null) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(NODE_KEY_PREFIX + ownerNodeId));
        } catch (Exception e) {
            return true; // Redis 抖动时 Fail-Open 不误摘
        }
    }

    public List<Map<String, Object>> listClusterNodes() {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        if (!running.get() || redisTemplate == null) {
            out.add(buildSelfNodeInfo());
            return out;
        }
        try {
            Set<String> ids = redisTemplate.opsForSet().members(NODE_INDEX_KEY);
            if (ids != null) {
                for (String nid : ids) {
                    String raw = redisTemplate.opsForValue().get(NODE_KEY_PREFIX + nid);
                    if (raw == null || raw.isBlank()) {
                        redisTemplate.opsForSet().remove(NODE_INDEX_KEY, nid);
                        continue;
                    }
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> m = objectMapper.readValue(raw, Map.class);
                        m.put("self", properties.resolveNodeId().equals(nid));
                        out.add(m);
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception e) {
            log.debug("[DWL-REG][CLUSTER] 读取节点成员表失败: {}", e.getMessage());
        }
        if (out.isEmpty()) {
            out.add(buildSelfNodeInfo());
        }
        out.sort(java.util.Comparator.comparing(m -> String.valueOf(m.getOrDefault("nodeId", ""))));
        return out;
    }

    private Map<String, Object> buildSelfNodeInfo() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        String host = properties.getAdvertiseHost();
        if (host == null || host.isBlank()) {
            host = System.getenv("POD_IP");
        }
        if (host == null || host.isBlank()) {
            try { host = java.net.InetAddress.getLocalHost().getHostAddress(); } catch (Exception e) { host = "127.0.0.1"; }
        }
        int httpPort = properties.getAdvertiseHttpPort() > 0 ? properties.getAdvertiseHttpPort() : 9008;
        int grpcPort = properties.resolveAdvertiseGrpcPort();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nodeId", properties.resolveNodeId());
        m.put("podIp", host.trim());
        m.put("httpPort", httpPort);
        m.put("grpcPort", grpcPort);
        m.put("httpAddr", "http://" + host.trim() + ":" + httpPort);
        m.put("grpcAddr", host.trim() + ":" + grpcPort);
        m.put("activeGrpcStreams", sessionHub.activeSessionCount());
        m.put("serviceCount", instanceStore.countServices());
        m.put("instanceCount", instanceStore.countInstances());
        m.put("healthyInstanceCount", instanceStore.countHealthyInstances());
        m.put("heapUsedMb", usedMb);
        m.put("heapMaxMb", maxMb);
        m.put("uptimeSec", (System.currentTimeMillis() - startedAtMs) / 1000L);
        m.put("lastHeartbeatMs", System.currentTimeMillis());
        m.put("status", "UP");
        m.put("self", true);
        return m;
    }

    public List<Map<String, Object>> listClusterEndpoints() {
        List<Map<String, Object>> nodes = listClusterNodes();
        List<Map<String, Object>> out = new java.util.ArrayList<>(nodes.size());
        for (Map<String, Object> n : nodes) {
            Map<String, Object> ep = new LinkedHashMap<>();
            ep.put("nodeId", n.get("nodeId"));
            ep.put("httpAddr", n.getOrDefault("httpAddr", "http://" + n.get("podIp") + ":9008"));
            ep.put("grpcAddr", n.getOrDefault("grpcAddr", n.get("podIp") + ":" + n.getOrDefault("grpcPort", 9009)));
            ep.put("status", n.getOrDefault("status", "UP"));
            out.add(ep);
        }
        return out;
    }

    public void publishInstanceUpsert(String serviceKey, RegistryInstance inst) {
        if (!running.get() || redisTemplate == null) return;
        try {
            String json = objectMapper.writeValueAsString(inst);
            redisTemplate.opsForSet().add(SERVICE_INDEX_KEY, serviceKey);
            redisTemplate.opsForHash().put(SERVICE_HASH_PREFIX + serviceKey, inst.getInstanceId(), json);
            Map<String, String> event = new LinkedHashMap<>();
            event.put("op", "INST_UPSERT");
            event.put("node", properties.resolveNodeId());
            event.put("serviceKey", serviceKey);
            event.put("payload", json);
            appendStream(event);
        } catch (Exception e) {
            log.debug("[DWL-REG] 写入 Redis 实例事件失败（降级忽略）: {}", e.getMessage());
        }
    }

    public void publishInstanceRemove(String serviceKey, String instanceId) {
        if (!running.get() || redisTemplate == null) return;
        try {
            Object existingRaw = redisTemplate.opsForHash().get(SERVICE_HASH_PREFIX + serviceKey, instanceId);
            if (existingRaw != null) {
                RegistryInstance existing = objectMapper.readValue(String.valueOf(existingRaw), RegistryInstance.class);
                if (existing.getOwnerNodeId() != null && !existing.getOwnerNodeId().isBlank()
                        && !properties.resolveNodeId().equals(existing.getOwnerNodeId())) {
                    return; // Redis 中已由新属主节点接管，跳过过期删除
                }
            }
            redisTemplate.opsForHash().delete(SERVICE_HASH_PREFIX + serviceKey, instanceId);
            Map<String, String> event = new LinkedHashMap<>();
            event.put("op", "INST_REMOVE");
            event.put("node", properties.resolveNodeId());
            event.put("serviceKey", serviceKey);
            event.put("instanceId", instanceId);
            appendStream(event);
        } catch (Exception e) {
            log.debug("[DWL-REG] 删除 Redis 实例事件失败（降级忽略）: {}", e.getMessage());
        }
    }

    /**
     * 确认属主节点真实宕机后的孤儿清理：仅当 Redis 中当前属主仍为 {@code deadOwnerNodeId} 时才清理并广播，
     * 绝不误删已经重连到其他健康节点的新实例。
     */
    public void publishOrphanRemove(String serviceKey, String instanceId, String deadOwnerNodeId) {
        if (!running.get() || redisTemplate == null || deadOwnerNodeId == null || deadOwnerNodeId.isBlank()) return;
        try {
            Object existingRaw = redisTemplate.opsForHash().get(SERVICE_HASH_PREFIX + serviceKey, instanceId);
            if (existingRaw != null) {
                RegistryInstance existing = objectMapper.readValue(String.valueOf(existingRaw), RegistryInstance.class);
                if (!deadOwnerNodeId.equals(existing.getOwnerNodeId())) {
                    return; // 实例已切换至新属主，跳过过期清理
                }
            }
            redisTemplate.opsForHash().delete(SERVICE_HASH_PREFIX + serviceKey, instanceId);
            Map<String, String> event = new LinkedHashMap<>();
            event.put("op", "INST_REMOVE");
            event.put("node", deadOwnerNodeId);
            event.put("serviceKey", serviceKey);
            event.put("instanceId", instanceId);
            appendStream(event);
        } catch (Exception e) {
            log.debug("[DWL-REG] 清理宕机属主孤儿实例失败: {}", e.getMessage());
        }
    }

    public void publishConfigChanged(String namespaceId, String groupName, String dataId, String md5, long revision) {
        if (!running.get() || redisTemplate == null) return;
        try {
            Map<String, String> event = new LinkedHashMap<>();
            event.put("op", "CFG_CHANGED");
            event.put("node", properties.resolveNodeId());
            event.put("namespaceId", namespaceId);
            event.put("groupName", groupName);
            event.put("dataId", dataId);
            event.put("md5", md5);
            event.put("revision", String.valueOf(revision));
            appendStream(event);
        } catch (Exception e) {
            log.debug("[DWL-REG] 广播配置变更 Stream 事件失败: {}", e.getMessage());
        }
    }

    private void appendStream(Map<String, String> body) {
        redisTemplate.opsForStream().add(STREAM_KEY, body);
        // 裁剪 Stream 长度避免无限增长（保留最近 10,000 条增量事件）
        redisTemplate.opsForStream().trim(STREAM_KEY, 10_000L, true);
    }

    @SuppressWarnings("unchecked")
    private void pollStreamLoop() {
        while (running.get()) {
            try {
                List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                        StreamReadOptions.empty().count(200).block(Duration.ofSeconds(2)),
                        StreamOffset.create(STREAM_KEY, ReadOffset.from(lastStreamId))
                );
                if (records == null || records.isEmpty()) {
                    continue;
                }
                for (MapRecord<String, Object, Object> rec : records) {
                    lastStreamId = rec.getId().getValue();
                    Map<Object, Object> v = rec.getValue();
                    String originNode = String.valueOf(v.getOrDefault("node", ""));
                    if (properties.resolveNodeId().equals(originNode)) {
                        continue; // 跳过本节点自己发出的事件
                    }
                    String op = String.valueOf(v.getOrDefault("op", ""));
                    if ("INST_UPSERT".equals(op)) {
                        String payload = String.valueOf(v.getOrDefault("payload", ""));
                        if (!payload.isBlank()) {
                            RegistryInstance inst = objectMapper.readValue(payload, RegistryInstance.class);
                            instanceStore.register(inst, true);
                        }
                    } else if ("INST_REMOVE".equals(op)) {
                        String sk = String.valueOf(v.getOrDefault("serviceKey", ""));
                        String iid = String.valueOf(v.getOrDefault("instanceId", ""));
                        if (!sk.isBlank() && !iid.isBlank()) {
                            instanceStore.deregisterByKeyIfOwner(sk, iid, originNode, true);
                        }
                    } else if ("CFG_CHANGED".equals(op)) {
                        String ns = String.valueOf(v.getOrDefault("namespaceId", "public"));
                        String grp = String.valueOf(v.getOrDefault("groupName", "DEFAULT_GROUP"));
                        String did = String.valueOf(v.getOrDefault("dataId", ""));
                        String md5 = String.valueOf(v.getOrDefault("md5", ""));
                        long rev = Long.parseLong(String.valueOf(v.getOrDefault("revision", "0")));
                        if (configInvalidateHook != null) {
                            configInvalidateHook.accept(com.dwl.registry.model.ConfigEntry.buildConfigKey(ns, grp, did));
                        }
                        sessionHub.broadcastConfigChanged(ns, grp, did, md5, rev);
                    }
                }
            } catch (Exception e) {
                if (running.get()) {
                    try {
                        Thread.sleep(2000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    @PreDestroy
    public void shutdown() {
        running.set(false);
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(NODE_KEY_PREFIX + properties.resolveNodeId());
                redisTemplate.opsForSet().remove(NODE_INDEX_KEY, properties.resolveNodeId());
            } catch (Exception ignored) {}
        }
        if (heartbeatScheduler != null) {
            heartbeatScheduler.shutdownNow();
        }
        if (pollerExecutor != null) {
            pollerExecutor.shutdownNow();
        }
    }
}
