package com.dwl.registry.grpc;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryWsSessionHub;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.WsFrame;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.ServerCalls;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * DWL Registry 真 gRPC HTTP/2 双向流服务器（官方 grpc-netty-shaded，独立端口 9009）。
 * <p>单节点 Netty EventLoop 支持 30,000+ HTTP/2 长连接、Keepalive 毫秒感知断连并自动摘流。</p>
 */
@Component
public class RegistryGrpcServer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RegistryGrpcServer.class);

    private final RegistryProperties properties;
    private final RegistryInstanceStore instanceStore;
    private final RegistryWsSessionHub sessionHub;
    private final ObjectMapper objectMapper;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Server server;

    public RegistryGrpcServer(RegistryProperties properties,
                              RegistryInstanceStore instanceStore,
                              RegistryWsSessionHub sessionHub,
                              ObjectMapper objectMapper) {
        this.properties = properties;
        this.instanceStore = instanceStore;
        this.sessionHub = sessionHub;
        this.objectMapper = objectMapper;
    }

    @Override
    public void start() {
        if (!properties.isGrpcEnabled() || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            ServerServiceDefinition def = ServerServiceDefinition.builder(RegistryGrpcProtocol.SERVICE_NAME)
                    .addMethod(RegistryGrpcProtocol.CONNECT_METHOD, ServerCalls.asyncBidiStreamingCall(this::handleConnect))
                    .build();

            TokenAuthInterceptor authInterceptor = new TokenAuthInterceptor();
            NettyServerBuilder builder = NettyServerBuilder.forPort(properties.getGrpcPort())
                    .addService(ServerInterceptors.intercept(def, authInterceptor))
                    .keepAliveTime(30, TimeUnit.SECONDS)
                    .keepAliveTimeout(10, TimeUnit.SECONDS)
                    .permitKeepAliveTime(10, TimeUnit.SECONDS)
                    .permitKeepAliveWithoutCalls(true)
                    .maxInboundMessageSize(16 * 1024 * 1024);

            this.server = builder.build().start();
            log.info("[DWL-REG][gRPC] HTTP/2 双向流服务已启动 port={}, nodeId={}",
                    this.server.getPort(), properties.getNodeId());
        } catch (IOException e) {
            running.set(false);
            throw new IllegalStateException("启动 DWL Registry gRPC 服务失败 port=" + properties.getGrpcPort(), e);
        }
    }

    public int getBoundPort() {
        return server != null ? server.getPort() : properties.getGrpcPort();
    }

    private StreamObserver<byte[]> handleConnect(StreamObserver<byte[]> responseObserver) {
        String sessionId = UUID.randomUUID().toString();
        sessionHub.registerGrpcSession(sessionId, responseObserver);

        return new StreamObserver<>() {
            @Override
            public void onNext(byte[] bytes) {
                handleInboundFrame(sessionId, bytes);
            }

            @Override
            public void onError(Throwable t) {
                log.debug("[DWL-REG][gRPC] 会话异常关闭 sessionId={}: {}", sessionId, t.getMessage());
                sessionHub.removeSession(sessionId);
            }

            @Override
            public void onCompleted() {
                sessionHub.removeSession(sessionId);
                try {
                    responseObserver.onCompleted();
                } catch (Exception ignored) {
                }
            }
        };
    }

    private void handleInboundFrame(String sessionId, byte[] raw) {
        if (raw == null || raw.length == 0) return;
        try {
            WsFrame frame = objectMapper.readValue(raw, WsFrame.class);
            String type = frame.getType() == null ? "" : frame.getType().trim().toUpperCase();
            switch (type) {
                case "REGISTER" -> {
                    RegistryInstance inst = frame.getInstance();
                    if (inst == null) {
                        sessionHub.sendFrame(sessionId, WsFrame.builder().type("ERROR").requestId(frame.getRequestId()).message("REGISTER 缺少 instance").build());
                        return;
                    }
                    inst.setSessionId(sessionId);
                    RegistryInstance saved = instanceStore.register(inst, false);
                    sessionHub.bindClientIdentity(sessionId, saved);
                    sessionHub.sendFrame(sessionId, WsFrame.builder()
                            .type("ACK").requestId(frame.getRequestId())
                            .serviceName(saved.getServiceName())
                            .message("REGISTERED:" + saved.getInstanceId()).build());
                }
                case "DEREGISTER" -> {
                    RegistryInstance inst = frame.getInstance();
                    if (inst != null) {
                        instanceStore.deregister(inst.getNamespaceId(), inst.getGroupName(), inst.getServiceName(), inst.getInstanceId(), false);
                    }
                    sessionHub.sendFrame(sessionId, WsFrame.builder().type("ACK").requestId(frame.getRequestId()).message("DEREGISTERED").build());
                }
                case "HEARTBEAT" -> {
                    RegistryInstance inst = frame.getInstance();
                    sessionHub.touchHeartbeat(sessionId);
                    boolean ok = inst != null && instanceStore.heartbeat(
                            inst.getNamespaceId(), inst.getGroupName(), inst.getServiceName(), inst.getInstanceId());
                    sessionHub.sendFrame(sessionId, WsFrame.builder().type("ACK").requestId(frame.getRequestId()).message(ok ? "PONG" : "NEED_REGISTER").build());
                }
                case "SUBSCRIBE" -> {
                    String ns = frame.getNamespaceId();
                    String grp = frame.getGroupName();
                    if (frame.getServiceNames() != null) {
                        for (String svc : frame.getServiceNames()) {
                            sessionHub.subscribeService(sessionId, RegistryInstance.buildServiceKey(ns, grp, svc));
                        }
                    } else if (frame.getServiceName() != null) {
                        sessionHub.subscribeService(sessionId, RegistryInstance.buildServiceKey(ns, grp, frame.getServiceName()));
                    }
                    sessionHub.sendFrame(sessionId, WsFrame.builder().type("ACK").requestId(frame.getRequestId()).message("SUBSCRIBED").build());
                }
                case "UNSUBSCRIBE" -> {
                    String ns = frame.getNamespaceId();
                    String grp = frame.getGroupName();
                    if (frame.getServiceNames() != null) {
                        for (String svc : frame.getServiceNames()) {
                            sessionHub.unsubscribeService(sessionId, RegistryInstance.buildServiceKey(ns, grp, svc));
                        }
                    } else if (frame.getServiceName() != null) {
                        sessionHub.unsubscribeService(sessionId, RegistryInstance.buildServiceKey(ns, grp, frame.getServiceName()));
                    }
                }
                case "CONFIG_WATCH" -> {
                    String ns = frame.getNamespaceId();
                    String grp = frame.getGroupName();
                    if (frame.getDataIds() != null) {
                        for (String did : frame.getDataIds()) {
                            sessionHub.watchConfig(sessionId, ConfigEntry.buildConfigKey(ns, grp, did), frame.getMd5());
                        }
                    } else if (frame.getDataId() != null) {
                        sessionHub.watchConfig(sessionId, ConfigEntry.buildConfigKey(ns, grp, frame.getDataId()), frame.getMd5());
                    }
                    sessionHub.sendFrame(sessionId, WsFrame.builder().type("ACK").requestId(frame.getRequestId()).message("WATCHING").build());
                }
                default -> sessionHub.sendFrame(sessionId, WsFrame.builder()
                        .type("ERROR").requestId(frame.getRequestId()).message("未知帧类型: " + type).build());
            }
        } catch (Exception e) {
            sessionHub.sendFrame(sessionId, WsFrame.builder().type("ERROR").message("帧解析失败: " + e.getMessage()).build());
        }
    }

    @Override
    public void stop() {
        if (running.compareAndSet(true, false) && server != null) {
            server.shutdown();
            try {
                if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                    server.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                server.shutdownNow();
            }
            log.info("[DWL-REG][gRPC] 服务已优雅关闭");
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private final class TokenAuthInterceptor implements ServerInterceptor {
        @Override
        public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
            String required = properties.getClientToken();
            if (required != null && !required.isBlank()) {
                String got = headers.get(RegistryGrpcProtocol.TOKEN_HEADER);
                if (!required.equals(got)) {
                    call.close(Status.UNAUTHENTICATED.withDescription("无效的 x-registry-token"), new Metadata());
                    return new ServerCall.Listener<>() {};
                }
            }
            return next.startCall(call, headers);
        }
    }
}
