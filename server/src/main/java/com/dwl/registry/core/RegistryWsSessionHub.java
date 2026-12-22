package com.dwl.registry.core;

import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.HubModels.ConfigWatcherInfo;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.WsFrame;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 万级 gRPC 双向流长连接会话中心（按需订阅倒排索引 + 零拷贝 byte[] 广播推送 + 断连毫秒级摘流）。
 */
@Component
public class RegistryWsSessionHub {

    private static final Logger log = LoggerFactory.getLogger(RegistryWsSessionHub.class);

    private final RegistryInstanceStore instanceStore;
    private final PushCoalescer pushCoalescer;
    private final RegistryMetrics metrics;
    private final ObjectMapper objectMapper;

    /** sessionId -> gRPC 双向流会话状态 */
    private final ConcurrentHashMap<String, SessionState> sessions = new ConcurrentHashMap<>(2048);

    /** serviceKey -> 订阅了该服务的 sessionId 集合（按需精准推送） */
    private final ConcurrentHashMap<String, Set<String>> serviceSubscribers = new ConcurrentHashMap<>(512);

    /** configKey -> 监听了该配置的 sessionId 集合 */
    private final ConcurrentHashMap<String, Set<String>> configWatchers = new ConcurrentHashMap<>(256);

    public RegistryWsSessionHub(RegistryInstanceStore instanceStore,
                                PushCoalescer pushCoalescer,
                                RegistryMetrics metrics,
                                ObjectMapper objectMapper) {
        this.instanceStore = instanceStore;
        this.pushCoalescer = pushCoalescer;
        this.metrics = metrics;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void bindCoalescer() {
        pushCoalescer.setFlushHandler(this::broadcastServiceSnapshot);
    }

    public void registerGrpcSession(String sessionId, StreamObserver<byte[]> responseObserver) {
        sessions.put(sessionId, new SessionState(sessionId, responseObserver));
    }

    /**
     * gRPC 长连接断开时：清理全部订阅索引 + 触发毫秒级实例摘流。
     */
    public void removeSession(String sessionId) {
        SessionState state = sessions.remove(sessionId);
        if (state != null) {
            for (String sk : state.subscribedServices) {
                Set<String> set = serviceSubscribers.get(sk);
                if (set != null) set.remove(sessionId);
            }
            for (String ck : state.watchedConfigs) {
                Set<String> set = configWatchers.get(ck);
                if (set != null) set.remove(sessionId);
            }
        }
        int evicted = instanceStore.deregisterBySession(sessionId);
        if (evicted > 0) {
            log.info("[DWL-REG][gRPC] 长连接断开毫秒摘流 sessionId={}, evicted={}", sessionId, evicted);
        }
    }

    public void subscribeService(String sessionId, String serviceKey) {
        SessionState state = sessions.get(sessionId);
        if (state == null || serviceKey == null || serviceKey.isBlank()) return;
        state.subscribedServices.add(serviceKey);
        serviceSubscribers.computeIfAbsent(serviceKey, k -> ConcurrentHashMap.newKeySet()).add(sessionId);
        String payload = instanceStore.getPreSerializedPushFrame(serviceKey);
        if (payload != null) {
            sendBytes(sessionId, payload.getBytes(StandardCharsets.UTF_8));
        }
    }

    public void unsubscribeService(String sessionId, String serviceKey) {
        SessionState state = sessions.get(sessionId);
        if (state != null) state.subscribedServices.remove(serviceKey);
        Set<String> set = serviceSubscribers.get(serviceKey);
        if (set != null) set.remove(sessionId);
    }

    public void bindClientIdentity(String sessionId, RegistryInstance inst) {
        SessionState state = sessions.get(sessionId);
        if (state == null || inst == null) return;
        state.serviceName = inst.getServiceName() == null ? "" : inst.getServiceName();
        state.clientIp = inst.getIp() == null ? "" : inst.getIp();
        if (inst.getMetadata() != null && inst.getMetadata().get("lane") != null) {
            state.lane = inst.getMetadata().get("lane");
        }
        state.lastHeartbeatMs = System.currentTimeMillis();
    }

    public void touchHeartbeat(String sessionId) {
        SessionState state = sessions.get(sessionId);
        if (state != null) state.lastHeartbeatMs = System.currentTimeMillis();
    }

    public void watchConfig(String sessionId, String configKey) {
        watchConfig(sessionId, configKey, null);
    }

    public void watchConfig(String sessionId, String configKey, String appliedMd5) {
        SessionState state = sessions.get(sessionId);
        if (state == null || configKey == null || configKey.isBlank()) return;
        state.watchedConfigs.add(configKey);
        if (appliedMd5 != null && !appliedMd5.isBlank()) {
            state.appliedConfigMd5.put(configKey, appliedMd5.trim());
        }
        configWatchers.computeIfAbsent(configKey, k -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    public List<ConfigWatcherInfo> listConfigWatchers(String namespaceId, String groupName, String dataId, String serverMd5) {
        String configKey = ConfigEntry.buildConfigKey(namespaceId, groupName, dataId);
        Set<String> set = configWatchers.get(configKey);
        if (set == null || set.isEmpty()) return List.of();
        List<ConfigWatcherInfo> out = new ArrayList<>();
        for (String sid : set) {
            SessionState st = sessions.get(sid);
            if (st == null || st.closed) continue;
            String applied = st.appliedConfigMd5.getOrDefault(configKey, "");
            String syncState = applied.isEmpty() ? "UNKNOWN"
                    : (applied.equals(serverMd5) ? "SYNCED" : "DRIFTED");
            out.add(ConfigWatcherInfo.builder()
                    .sessionId(sid)
                    .serviceName(st.serviceName)
                    .clientIp(st.clientIp)
                    .lane(st.lane)
                    .appliedMd5(applied)
                    .serverMd5(serverMd5 == null ? "" : serverMd5)
                    .syncState(syncState)
                    .connectedAtMs(st.connectedAtMs)
                    .lastHeartbeatMs(st.lastHeartbeatMs)
                    .build());
        }
        return out;
    }

    /**
     * 零拷贝广播服务变更：单次获取预序列化 byte[]，零重复序列化直推给 N 个订阅者。
     */
    public void broadcastServiceSnapshot(String serviceKey) {
        Set<String> subs = serviceSubscribers.get(serviceKey);
        if (subs == null || subs.isEmpty()) {
            return;
        }
        String payload = instanceStore.getPreSerializedPushFrame(serviceKey);
        if (payload == null) {
            return;
        }
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        long delivered = 0L;
        for (String sid : subs) {
            if (sendBytes(sid, bytes)) {
                delivered++;
            }
        }
        if (delivered > 0) {
            metrics.addPushDelivered(delivered);
        }
    }

    /**
     * 推送配置变更轻通知（~120B：dataId + md5 + revision）。
     */
    public long broadcastConfigChanged(String namespaceId, String groupName, String dataId, String md5, long revision) {
        String configKey = ConfigEntry.buildConfigKey(namespaceId, groupName, dataId);
        Set<String> watchers = configWatchers.get(configKey);
        if (watchers == null || watchers.isEmpty()) {
            return 0L;
        }
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(WsFrame.builder()
                    .type("PUSH_CONFIG")
                    .namespaceId(namespaceId)
                    .groupName(groupName)
                    .dataId(dataId)
                    .md5(md5)
                    .revision(revision)
                    .build());
            long delivered = 0L;
            for (String sid : watchers) {
                if (sendBytes(sid, bytes)) {
                    delivered++;
                }
            }
            if (delivered > 0) {
                metrics.addPushDelivered(delivered);
            }
            return delivered;
        } catch (Exception e) {
            log.warn("[DWL-REG][gRPC] 序列化配置推送帧失败 configKey={}: {}", configKey, e.getMessage());
            return 0L;
        }
    }

    public boolean sendFrame(String sessionId, WsFrame frame) {
        try {
            return sendBytes(sessionId, objectMapper.writeValueAsBytes(frame));
        } catch (Exception e) {
            return false;
        }
    }

    public boolean sendBytes(String sessionId, byte[] bytes) {
        SessionState state = sessions.get(sessionId);
        if (state == null || state.observer == null) return false;
        synchronized (state.sendLock) {
            if (state.closed) return false;
            try {
                state.observer.onNext(bytes);
                return true;
            } catch (Exception e) {
                state.closed = true;
                return false;
            }
        }
    }

    public int activeSessionCount() {
        return sessions.size();
    }

    public int configWatcherCount(String namespaceId, String groupName, String dataId) {
        Set<String> set = configWatchers.get(ConfigEntry.buildConfigKey(namespaceId, groupName, dataId));
        return set == null ? 0 : set.size();
    }

    private static final class SessionState {
        final String sessionId;
        final StreamObserver<byte[]> observer;
        final Object sendLock = new Object();
        final long connectedAtMs = System.currentTimeMillis();
        volatile long lastHeartbeatMs = connectedAtMs;
        volatile String serviceName = "";
        volatile String clientIp = "";
        volatile String lane = "";
        volatile boolean closed = false;
        final Set<String> subscribedServices = ConcurrentHashMap.newKeySet();
        final Set<String> watchedConfigs = ConcurrentHashMap.newKeySet();
        final ConcurrentHashMap<String, String> appliedConfigMd5 = new ConcurrentHashMap<>();

        SessionState(String sessionId, StreamObserver<byte[]> observer) {
            this.sessionId = sessionId;
            this.observer = observer;
        }
    }
}
