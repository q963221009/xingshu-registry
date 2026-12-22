package com.dwl.registry;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.PushCoalescer;
import com.dwl.registry.core.RegistryClusterSync;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryMetrics;
import com.dwl.registry.core.RegistryWsSessionHub;
import com.dwl.registry.grpc.RegistryGrpcProtocol;
import com.dwl.registry.grpc.RegistryGrpcServer;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.WsFrame;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ClientInterceptors;
import io.grpc.ForwardingClientCall;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RegistryGrpcBidiStreamTest {

    private static final String TOKEN = "test-grpc-token-999";

    private ObjectMapper mapper;
    private PushCoalescer coalescer;
    private RegistryInstanceStore store;
    private RegistryWsSessionHub hub;
    private RegistryConfigStore configStore;
    private RegistryGrpcServer grpcServer;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper();
        RegistryProperties props = new RegistryProperties();
        props.setGrpcEnabled(true);
        props.setGrpcPort(0); // 随机空闲端口
        props.setClientToken(TOKEN);
        props.setClusterSyncEnabled(false);
        props.setPushCoalesceMs(50L);

        RegistryMetrics metrics = new RegistryMetrics();
        coalescer = new PushCoalescer(props, metrics);
        store = new RegistryInstanceStore(props, metrics, coalescer, mapper);
        hub = new RegistryWsSessionHub(store, coalescer, metrics, mapper);
        hub.bindCoalescer();
        RegistryClusterSync sync = new RegistryClusterSync(props, store, hub, mapper, emptyProvider());
        configStore = new RegistryConfigStore(props, metrics, hub, sync, emptyProvider());

        grpcServer = new RegistryGrpcServer(props, store, hub, mapper);
        grpcServer.start();

        channel = NettyChannelBuilder.forAddress("127.0.0.1", grpcServer.getBoundPort())
                .usePlaintext()
                .build();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (channel != null) {
            channel.shutdownNow().awaitTermination(3, TimeUnit.SECONDS);
        }
        if (grpcServer != null) grpcServer.stop();
        if (coalescer != null) coalescer.shutdown();
    }

    @Test
    void rejectsBadToken() throws Exception {
        CountDownLatch errLatch = new CountDownLatch(1);
        AtomicReference<Throwable> errRef = new AtomicReference<>();

        Channel badCh = ClientInterceptors.intercept(channel, tokenInterceptor("wrong-token"));
        ClientCall<byte[], byte[]> call = badCh.newCall(RegistryGrpcProtocol.CONNECT_METHOD, CallOptions.DEFAULT);
        StreamObserver<byte[]> out = ClientCalls.asyncBidiStreamingCall(call, new StreamObserver<>() {
            @Override public void onNext(byte[] value) {}
            @Override public void onError(Throwable t) { errRef.set(t); errLatch.countDown(); }
            @Override public void onCompleted() { errLatch.countDown(); }
        });
        out.onNext(mapper.writeValueAsBytes(WsFrame.builder().type("HEARTBEAT").build()));
        assertTrue(errLatch.await(5, TimeUnit.SECONDS));
        assertInstanceOf(StatusRuntimeException.class, errRef.get());
        assertEquals(Status.Code.UNAUTHENTICATED, ((StatusRuntimeException) errRef.get()).getStatus().getCode());
    }

    @Test
    void registerSubscribePushConfigWatchAndDisconnectEvict() throws Exception {
        Channel authCh = ClientInterceptors.intercept(channel, tokenInterceptor(TOKEN));
        BlockingQueue<WsFrame> subInbox = new LinkedBlockingQueue<>();
        BlockingQueue<WsFrame> pubInbox = new LinkedBlockingQueue<>();

        StreamObserver<byte[]> subOut = openStream(authCh, subInbox);
        StreamObserver<byte[]> pubOut = openStream(authCh, pubInbox);

        // 1. 订阅服务 & 监听配置
        subOut.onNext(mapper.writeValueAsBytes(WsFrame.builder()
                .type("SUBSCRIBE").namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system").build()));
        subOut.onNext(mapper.writeValueAsBytes(WsFrame.builder()
                .type("CONFIG_WATCH").namespaceId("prod").groupName("DEFAULT_GROUP").dataId("dwl-system.yml").build()));
        assertEquals("ACK", pollType(subInbox, "ACK").getType());
        assertEquals("ACK", pollType(subInbox, "ACK").getType());

        // 2. 另一条 gRPC 流注册实例 -> 订阅者收到 PUSH_SERVICE
        pubOut.onNext(mapper.writeValueAsBytes(WsFrame.builder()
                .type("REGISTER")
                .requestId("r1")
                .instance(RegistryInstance.builder()
                        .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system")
                        .ip("10.20.0.11").port(9001).ephemeral(true).build())
                .build()));
        assertEquals("ACK", pollType(pubInbox, "ACK").getType());

        WsFrame svcPush = pollType(subInbox, "PUSH_SERVICE");
        assertNotNull(svcPush, "订阅者应收到服务拓扑推送");
        assertEquals(1, svcPush.getSnapshot().getInstances().size());
        assertEquals("10.20.0.11", svcPush.getSnapshot().getInstances().get(0).getIp());

        // 3. 发布配置 -> 订阅者实时收到 PUSH_CONFIG
        configStore.publishConfig("prod", "DEFAULT_GROUP", "dwl-system.yml", "server:\n  port: 9001\n", "yaml", "", "init", "dwladmin");
        WsFrame cfgPush = pollType(subInbox, "PUSH_CONFIG");
        assertNotNull(cfgPush, "配置监听者应收到 PUSH_CONFIG 轻通知");
        assertEquals("dwl-system.yml", cfgPush.getDataId());
        assertEquals(1L, cfgPush.getRevision());

        // 4. 发布方流断连 -> 毫秒级自动摘流
        pubOut.onCompleted();
        long deadline = System.currentTimeMillis() + 3000L;
        while (store.countInstances() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(30L);
        }
        assertEquals(0, store.countInstances(), "gRPC 断连后应毫秒级摘除绑定临时实例");

        subOut.onCompleted();
    }

    private StreamObserver<byte[]> openStream(Channel ch, BlockingQueue<WsFrame> inbox) {
        ClientCall<byte[], byte[]> call = ch.newCall(RegistryGrpcProtocol.CONNECT_METHOD, CallOptions.DEFAULT);
        return ClientCalls.asyncBidiStreamingCall(call, new StreamObserver<>() {
            @Override
            public void onNext(byte[] value) {
                try {
                    inbox.offer(mapper.readValue(value, WsFrame.class));
                } catch (Exception ignored) {}
            }
            @Override public void onError(Throwable t) {}
            @Override public void onCompleted() {}
        });
    }

    private WsFrame pollType(BlockingQueue<WsFrame> q, String expectedType) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 4000L;
        while (System.currentTimeMillis() < deadline) {
            WsFrame f = q.poll(200, TimeUnit.MILLISECONDS);
            if (f != null && expectedType.equals(f.getType())) {
                return f;
            }
        }
        return null;
    }

    private static ClientInterceptor tokenInterceptor(String token) {
        return new ClientInterceptor() {
            @Override
            public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
                    MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
                return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
                    @Override
                    public void start(Listener<RespT> responseListener, Metadata headers) {
                        headers.put(RegistryGrpcProtocol.TOKEN_HEADER, token);
                        super.start(responseListener, headers);
                    }
                };
            }
        };
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return null; }
            @Override public T getIfAvailable() { return null; }
            @Override public T getIfUnique() { return null; }
            @Override public T getObject() { return null; }
        };
    }
}
