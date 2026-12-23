package com.dwl.registry.client.core;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import com.dwl.registry.client.model.DwlRegistryModels;
import com.dwl.registry.client.model.DwlRegistryModels.ClientFrame;
import com.dwl.registry.client.model.DwlRegistryModels.ClientInstance;
import com.dwl.registry.client.model.DwlRegistryModels.ClientSnapshot;
import com.dwl.registry.client.model.DwlRegistryModels.ConfigPayload;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ClientInterceptors;
import io.grpc.ForwardingClientCall;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * DWL Registry 真 gRPC HTTP/2 双向流客户端。
 * <p>负责：长连接保活、指数退避断线重连与自动重注册/重订阅、内存+本地磁盘双层快照容灾、60s 配置 MD5 对账。</p>
 */
public class DwlRegistryGrpcClient implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DwlRegistryGrpcClient.class);

    private final DwlRegistryClientProperties props;
    private final ObjectMapper mapper;
    private final DwlRegistryHttpClient httpClient;
    private final LocalDiskSnapshotCache diskCache;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempt = new AtomicInteger(0);
    private final AtomicInteger targetCursor = new AtomicInteger(0);
    private volatile List<String> grpcEndpoints = new CopyOnWriteArrayList<>();

    private volatile ManagedChannel channel;
    private volatile String activeGrpcTarget;
    private volatile StreamObserver<byte[]> outbound;
    private final Object sendLock = new Object();

    private final Set<String> subscribedServices = ConcurrentHashMap.newKeySet();
    private final Set<String> watchedConfigs = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, ClientSnapshot> serviceCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConfigPayload> configCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<Consumer<ConfigPayload>>> configListeners = new ConcurrentHashMap<>();

    private volatile ClientInstance selfInstance;
    private ScheduledExecutorService scheduler;

    public DwlRegistryGrpcClient(DwlRegistryClientProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
        this.httpClient = new DwlRegistryHttpClient(props.getServerHttpAddr(), props.getToken(), mapper);
        this.diskCache = new LocalDiskSnapshotCache(props.getCacheDir(), mapper);
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        this.scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "dwl-registry-grpc-client");
            t.setDaemon(true);
            return t;
        });
        initStaticGrpcEndpoints();
        if (props.isAutoDiscoverNodes()) {
            refreshClusterEndpoints();
        }
        rebuildChannelForNextTarget();

        if (props.isRegisterEnabled() && props.getServiceName() != null && !props.getServiceName().isBlank() && props.getInstancePort() > 0) {
            this.selfInstance = buildSelfInstance();
        }
        openStream();

        long hbMs = Math.max(3_000L, props.getHeartbeatIntervalMs());
        scheduler.scheduleAtFixedRate(this::sendHeartbeatSafe, hbMs, hbMs, TimeUnit.MILLISECONDS);
        long recMs = Math.max(15_000L, props.getReconcileIntervalMs());
        scheduler.scheduleAtFixedRate(this::reconcileConfigsMd5, recMs, recMs, TimeUnit.MILLISECONDS);
        if (props.isAutoDiscoverNodes()) {
            scheduler.scheduleAtFixedRate(this::refreshClusterEndpoints, 30_000L, 30_000L, TimeUnit.MILLISECONDS);
        }
    }

    private void initStaticGrpcEndpoints() {
        List<String> list = new ArrayList<>();
        if (props.getGrpcAddrs() != null && !props.getGrpcAddrs().isBlank()) {
            for (String s : props.getGrpcAddrs().split(",")) {
                String t = s.trim();
                if (!t.isEmpty()) list.add(t);
            }
        }
        if (list.isEmpty()) {
            list.add(props.getGrpcHost() + ":" + props.getGrpcPort());
        }
        grpcEndpoints.clear();
        grpcEndpoints.addAll(list);
    }

    private void refreshClusterEndpoints() {
        try {
            List<Map<String, Object>> nodes = httpClient.fetchClusterNodes();
            if (nodes == null || nodes.isEmpty()) return;
            List<String> discovered = new ArrayList<>();
            for (Map<String, Object> n : nodes) {
                String addr = n.get("grpcAddr") == null ? "" : String.valueOf(n.get("grpcAddr")).trim();
                if (!addr.isEmpty() && addr.contains(":")) {
                    discovered.add(addr);
                }
            }
            if (!discovered.isEmpty()) {
                grpcEndpoints.clear();
                grpcEndpoints.addAll(discovered);
            }
        } catch (Exception ignored) {
        }
    }

    private void rebuildChannelForNextTarget() {
        List<String> list = grpcEndpoints;
        if (list.isEmpty()) {
            initStaticGrpcEndpoints();
            list = grpcEndpoints;
        }
        String target = list.get(Math.floorMod(targetCursor.getAndIncrement(), list.size()));
        if (target.equals(activeGrpcTarget) && channel != null && !channel.isShutdown()) {
            return;
        }
        ManagedChannel old = this.channel;
        String host = props.getGrpcHost();
        int port = props.getGrpcPort();
        int idx = target.lastIndexOf(':');
        if (idx > 0 && idx < target.length() - 1) {
            host = target.substring(0, idx).trim();
            try { port = Integer.parseInt(target.substring(idx + 1).trim()); } catch (NumberFormatException ignored) {}
        }
        this.channel = NettyChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .keepAliveTime(20, TimeUnit.SECONDS)
                .keepAliveTimeout(8, TimeUnit.SECONDS)
                .keepAliveWithoutCalls(true)
                .maxInboundMessageSize(16 * 1024 * 1024)
                .build();
        this.activeGrpcTarget = target;
        if (old != null && !old.isShutdown()) {
            old.shutdown();
        }
    }

    public boolean isConnected() {
        return connected.get();
    }

    public DwlRegistryClientProperties getProperties() {
        return props;
    }

    /**
     * 获取当前已连接的 gRPC 服务端地址（如 {@code 10.0.0.1:9009}）。
     */
    public String getActiveGrpcTarget() {
        return activeGrpcTarget;
    }

    /**
     * 返回当前已订阅的服务名称集合（只读视图）。
     */
    public Set<String> getSubscribedServices() {
        return Collections.unmodifiableSet(subscribedServices);
    }

    /**
     * 返回当前已监听的配置键集合（格式 {@code group@@dataId}，只读视图）。
     */
    public Set<String> getWatchedConfigs() {
        return Collections.unmodifiableSet(watchedConfigs);
    }

    public List<ClientInstance> getInstances(String serviceName) {
        if (serviceName == null || serviceName.isBlank()) return Collections.emptyList();
        String svc = serviceName.trim();
        if (subscribedServices.add(svc) && connected.get()) {
            sendFrame(ClientFrame.builder()
                    .type("SUBSCRIBE")
                    .namespaceId(props.getNamespaceId())
                    .groupName(props.getGroupName())
                    .serviceName(svc)
                    .build());
        }
        ClientSnapshot cached = serviceCache.get(svc);
        if (cached != null && cached.getInstances() != null) {
            return cached.getInstances();
        }
        ClientSnapshot remote = httpClient.fetchInstances(props.getNamespaceId(), props.getGroupName(), svc);
        if (remote != null) {
            serviceCache.put(svc, remote);
            diskCache.saveServiceSnapshot(props.getNamespaceId(), props.getGroupName(), svc, remote);
            return remote.getInstances() == null ? Collections.emptyList() : remote.getInstances();
        }
        ClientSnapshot disk = diskCache.loadServiceSnapshot(props.getNamespaceId(), props.getGroupName(), svc);
        if (disk != null && disk.getInstances() != null) {
            serviceCache.put(svc, disk);
            return disk.getInstances();
        }
        return Collections.emptyList();
    }

    public List<String> getServiceNames() {
        List<String> remote = httpClient.fetchServiceNames(props.getNamespaceId(), props.getGroupName());
        if (!remote.isEmpty()) return remote;
        return new ArrayList<>(serviceCache.keySet());
    }

    public ConfigPayload getConfig(String dataId) {
        return getConfig(props.getGroupName(), dataId);
    }

    public ConfigPayload getConfig(String groupName, String dataId) {
        if (dataId == null || dataId.isBlank()) return null;
        String grp = (groupName == null || groupName.isBlank()) ? props.getGroupName() : groupName.trim();
        String did = dataId.trim();
        String cacheKey = grp + "@@" + did;
        ConfigPayload cached = configCache.get(cacheKey);
        if (cached != null) return cached;
        ConfigPayload remote = httpClient.fetchConfig(
                props.getNamespaceId(), grp, did, resolveSelfIp(), props.getLane(), props.getServiceName());
        if (remote != null) {
            configCache.put(cacheKey, remote);
            diskCache.saveConfig(remote);
            return remote;
        }
        ConfigPayload disk = diskCache.loadConfig(props.getNamespaceId(), grp, did);
        if (disk != null) {
            configCache.put(cacheKey, disk);
        }
        return disk;
    }

    /**
     * 使用默认分组 {@code dwl.registry.group-name} 向星枢数据面发布配置。
     */
    public boolean publishConfig(String dataId, String content, String contentType) {
        return publishConfig(props.getGroupName(), dataId, content, contentType);
    }

    public boolean publishConfig(String groupName, String dataId, String content, String contentType) {
        String grp = (groupName == null || groupName.isBlank()) ? props.getGroupName() : groupName.trim();
        return httpClient.publishConfig(props.getNamespaceId(), grp, dataId, content, contentType);
    }

    public List<Map<String, Object>> fetchFrontendManifest(String appType, String tenantCode) {
        return httpClient.fetchFrontendManifest(props.getNamespaceId(), appType, tenantCode);
    }

    public void watchConfig(String dataId, Consumer<ConfigPayload> listener) {
        watchConfig(props.getGroupName(), dataId, listener);
    }

    public void watchConfig(String groupName, String dataId, Consumer<ConfigPayload> listener) {
        if (dataId == null || dataId.isBlank()) return;
        String grp = (groupName == null || groupName.isBlank()) ? props.getGroupName() : groupName.trim();
        String did = dataId.trim();
        String cacheKey = grp + "@@" + did;
        if (listener != null) {
            configListeners.computeIfAbsent(cacheKey, k -> new CopyOnWriteArrayList<>()).add(listener);
        }
        if (watchedConfigs.add(cacheKey) && connected.get()) {
            ConfigPayload cur = configCache.get(cacheKey);
            sendFrame(ClientFrame.builder()
                    .type("CONFIG_WATCH")
                    .namespaceId(props.getNamespaceId())
                    .groupName(grp)
                    .dataId(did)
                    .md5(cur == null ? null : cur.getMd5())
                    .build());
        }
    }

    public Map<String, Object> evaluateFeatureFlag(String flagKey, String targetingKey, Map<String, Object> context) {
        return httpClient.evaluateFeatureFlag(props.getNamespaceId(), flagKey, targetingKey, context);
    }

    public Map<String, Object> evaluateAllFeatureFlags(String targetingKey, Map<String, Object> context) {
        return httpClient.evaluateAllFeatureFlags(props.getNamespaceId(), targetingKey, context);
    }

    public Map<String, Object> registerAiAsset(Map<String, Object> asset, boolean probeNow) {
        return httpClient.registerAiAsset(asset, probeNow);
    }

    public boolean ingestTraceEdges(List<Map<String, Object>> edges) {
        return httpClient.ingestTraceEdges(props.getNamespaceId(), edges);
    }

    public List<Map<String, Object>> fetchClusterNodes() {
        return httpClient.fetchClusterNodes();
    }

    public List<Map<String, Object>> discoverAiAssets(String assetType, String capability, String tenantTag) {
        return httpClient.discoverAiAssets(props.getNamespaceId(), assetType, capability, tenantTag);
    }

    public List<Map<String, Object>> fetchTrafficPolicies(String serviceName) {
        return httpClient.fetchTrafficPolicies(props.getNamespaceId(), serviceName);
    }

    private void openStream() {
        if (!started.get() || channel == null || channel.isShutdown()) return;
        try {
            Channel authCh = ClientInterceptors.intercept(channel, new TokenClientInterceptor(props.getToken()));
            ClientCall<byte[], byte[]> call = authCh.newCall(DwlRegistryModels.CONNECT_METHOD, CallOptions.DEFAULT);
            StreamObserver<byte[]> reqObserver = ClientCalls.asyncBidiStreamingCall(call, new StreamObserver<>() {
                @Override
                public void onNext(byte[] bytes) {
                    handlePushFrame(bytes);
                }

                @Override
                public void onError(Throwable t) {
                    connected.set(false);
                    log.warn("[DWL-REG-SDK][gRPC] 双向流断开，准备重连: {}", t.getMessage());
                    scheduleReconnect();
                }

                @Override
                public void onCompleted() {
                    connected.set(false);
                    scheduleReconnect();
                }
            });
            synchronized (sendLock) {
                this.outbound = reqObserver;
            }
            connected.set(true);
            reconnectAttempt.set(0);
            replayRegistrationsAndSubscriptions();
        } catch (Exception e) {
            connected.set(false);
            log.warn("[DWL-REG-SDK][gRPC] 建连异常: {}", e.getMessage());
            scheduleReconnect();
        }
    }

    private void replayRegistrationsAndSubscriptions() {
        if (selfInstance != null) {
            sendFrame(ClientFrame.builder()
                    .type("REGISTER")
                    .requestId(UUID.randomUUID().toString())
                    .instance(selfInstance)
                    .build());
        }
        if (!subscribedServices.isEmpty()) {
            sendFrame(ClientFrame.builder()
                    .type("SUBSCRIBE")
                    .namespaceId(props.getNamespaceId())
                    .groupName(props.getGroupName())
                    .serviceNames(new ArrayList<>(subscribedServices))
                    .build());
        }
        if (!watchedConfigs.isEmpty()) {
            for (String ck : watchedConfigs) {
                String[] parts = ck.split("@@", 2);
                String grp = parts.length == 2 ? parts[0] : props.getGroupName();
                String did = parts.length == 2 ? parts[1] : ck;
                ConfigPayload cur = configCache.get(ck);
                sendFrame(ClientFrame.builder()
                        .type("CONFIG_WATCH")
                        .namespaceId(props.getNamespaceId())
                        .groupName(grp)
                        .dataId(did)
                        .md5(cur == null ? null : cur.getMd5())
                        .build());
            }
        }
    }

    private void handlePushFrame(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return;
        try {
            ClientFrame frame = mapper.readValue(bytes, ClientFrame.class);
            String type = frame.getType() == null ? "" : frame.getType();
            if ("PUSH_SERVICE".equals(type) && frame.getSnapshot() != null) {
                ClientSnapshot snap = frame.getSnapshot();
                serviceCache.put(snap.getServiceName(), snap);
                diskCache.saveServiceSnapshot(snap.getNamespaceId(), snap.getGroupName(), snap.getServiceName(), snap);
            } else if ("PUSH_CONFIG".equals(type) && frame.getDataId() != null) {
                refreshConfigAndNotify(frame.getGroupName(), frame.getDataId());
            } else if ("ACK".equals(type) && "NEED_REGISTER".equals(frame.getMessage()) && selfInstance != null) {
                sendFrame(ClientFrame.builder().type("REGISTER").instance(selfInstance).build());
            }
        } catch (Exception e) {
            log.debug("[DWL-REG-SDK][gRPC] 处理推送帧失败: {}", e.getMessage());
        }
    }

    private void refreshConfigAndNotify(String groupName, String dataId) {
        String grp = (groupName == null || groupName.isBlank()) ? props.getGroupName() : groupName.trim();
        String cacheKey = grp + "@@" + dataId;
        ConfigPayload latest = httpClient.fetchConfig(
                props.getNamespaceId(), grp, dataId, resolveSelfIp(), props.getLane(), props.getServiceName());
        if (latest == null) return;
        configCache.put(cacheKey, latest);
        diskCache.saveConfig(latest);
        if (connected.get()) {
            sendFrame(ClientFrame.builder()
                    .type("CONFIG_WATCH")
                    .namespaceId(props.getNamespaceId())
                    .groupName(grp)
                    .dataId(dataId)
                    .md5(latest.getMd5())
                    .build());
        }
        List<Consumer<ConfigPayload>> ls = configListeners.get(cacheKey);
        if (ls != null) {
            for (Consumer<ConfigPayload> c : ls) {
                try {
                    c.accept(latest);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void sendHeartbeatSafe() {
        if (!connected.get() || selfInstance == null) return;
        sendFrame(ClientFrame.builder().type("HEARTBEAT").instance(selfInstance).build());
    }

    private void reconcileConfigsMd5() {
        if (watchedConfigs.isEmpty()) return;
        List<Map<String, String>> req = new ArrayList<>();
        for (String ck : watchedConfigs) {
            String[] parts = ck.split("@@", 2);
            String grp = parts.length == 2 ? parts[0] : props.getGroupName();
            String did = parts.length == 2 ? parts[1] : ck;
            ConfigPayload cur = configCache.get(ck);
            Map<String, String> item = new LinkedHashMap<>();
            item.put("namespaceId", props.getNamespaceId());
            item.put("groupName", grp);
            item.put("dataId", did);
            item.put("md5", cur == null || cur.getMd5() == null ? "" : cur.getMd5());
            req.add(item);
        }
        List<Map<String, Object>> diffs = httpClient.checkConfigMd5(req);
        for (Map<String, Object> d : diffs) {
            String grp = String.valueOf(d.getOrDefault("groupName", props.getGroupName()));
            String did = String.valueOf(d.getOrDefault("dataId", ""));
            if (!did.isBlank()) {
                refreshConfigAndNotify(grp, did);
            }
        }
    }

    private void scheduleReconnect() {
        if (!started.get() || scheduler == null || scheduler.isShutdown()) return;
        int attempt = reconnectAttempt.incrementAndGet();
        long delaySec = Math.min(15L, 1L << Math.min(4, attempt - 1));
        scheduler.schedule(() -> {
            if (props.isAutoDiscoverNodes()) {
                refreshClusterEndpoints();
            }
            rebuildChannelForNextTarget();
            openStream();
        }, delaySec, TimeUnit.SECONDS);
    }

    private void sendFrame(ClientFrame frame) {
        synchronized (sendLock) {
            if (outbound == null) return;
            try {
                outbound.onNext(mapper.writeValueAsBytes(frame));
            } catch (Exception e) {
                connected.set(false);
            }
        }
    }

    private ClientInstance buildSelfInstance() {
        String ip = props.getInstanceIp();
        if (ip == null || ip.isBlank()) {
            ip = System.getenv("POD_IP");
        }
        if (ip == null || ip.isBlank()) {
            try {
                ip = InetAddress.getLocalHost().getHostAddress();
            } catch (Exception e) {
                ip = "127.0.0.1";
            }
        }
        String cluster = props.getClusterName() == null || props.getClusterName().isBlank() ? "DEFAULT" : props.getClusterName();
        Map<String, String> meta = new LinkedHashMap<>(props.getMetadata());
        if (props.getLane() != null && !props.getLane().isBlank()) {
            meta.putIfAbsent("lane", props.getLane().trim());
        }
        if (props.getDependsOn() != null && !props.getDependsOn().isBlank()) {
            meta.putIfAbsent("dependsOn", props.getDependsOn().trim());
        }
        return ClientInstance.builder()
                .namespaceId(props.getNamespaceId())
                .groupName(props.getGroupName())
                .serviceName(props.getServiceName().trim())
                .instanceId(ip + "#" + props.getInstancePort() + "#" + cluster)
                .ip(ip)
                .port(props.getInstancePort())
                .weight(props.getWeight() > 0 ? props.getWeight() : 1.0d)
                .clusterName(cluster)
                .ephemeral(true)
                .metadata(meta)
                .build();
    }

    private String resolveSelfIp() {
        if (selfInstance != null && selfInstance.getIp() != null && !selfInstance.getIp().isBlank()) {
            return selfInstance.getIp();
        }
        if (props.getInstanceIp() != null && !props.getInstanceIp().isBlank()) {
            return props.getInstanceIp().trim();
        }
        String podIp = System.getenv("POD_IP");
        return podIp == null ? "" : podIp.trim();
    }

    @Override
    public void close() {
        if (!started.compareAndSet(true, false)) return;
        if (selfInstance != null && connected.get()) {
            sendFrame(ClientFrame.builder().type("DEREGISTER").instance(selfInstance).build());
        }
        synchronized (sendLock) {
            if (outbound != null) {
                try {
                    outbound.onCompleted();
                } catch (Exception ignored) {
                }
                outbound = null;
            }
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (channel != null) {
            channel.shutdown();
            try {
                if (!channel.awaitTermination(3, TimeUnit.SECONDS)) {
                    channel.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                channel.shutdownNow();
            }
        }
    }

    private record TokenClientInterceptor(String token) implements ClientInterceptor {
        @Override
        public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
                MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
            return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
                @Override
                public void start(Listener<RespT> responseListener, Metadata headers) {
                    if (token != null && !token.isBlank()) {
                        headers.put(DwlRegistryModels.TOKEN_HEADER, token);
                    }
                    super.start(responseListener, headers);
                }
            };
        }
    }
}
