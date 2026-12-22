# 02 · 万级并发内存引擎与 gRPC 双向流协议

## 1. 设计目标与性能指标

面向 1,000 ~ 10,000+ 实例规模的高并发场景，星枢彻底放弃传统“定时 HTTP 轮询 + 每次请求全量序列化”模式，核心设计遵循四条铁律：

1. **读路径 100% 命中无锁内存快照**：服务发现读流量零锁竞争、零 Redis IO、零数据库 IO，单次读取耗时微秒级；
2. **预序列化零拷贝广播**：服务拓扑变动重建快照时，仅执行一次 UTF-8 `byte[]` 帧序列化缓存，向 N 个订阅者广播时直接复用同一份字节数组；
3. **180ms 窗口合并防推送风暴（`PushCoalescer`）**：大规模滚动发版或集中上下线时，同一服务的变更事件按 `push-coalesce-ms`（默认 `180ms`）合并为一个快照批次下发，显著降低网络与 CPU 尖峰；
4. **30% 推空保护（Fail-Open）**：当某服务健康实例占比低于 `protectThreshold`（默认 `0.30`）时，自动进入保护态返回全量启用实例，防止误判或抖动引发全链路推空雪崩。

> 实测基准（`RegistryHighConcurrencyAndConfigTest`）：8 线程并发注册 **10,000 实例（50 服务）** + 1,000 次快照读 + 180ms 合并推送 + 推空保护校验全流程耗时 **`< 1.3 秒`**；稳态单节点仅占用 `~140 MB` JVM 堆。

## 2. 原生 gRPC HTTP/2 双向流协议（`:9009`）

服务端基于官方 `io.grpc:grpc-netty-shaded`（跟随 Spring Boot 4 BOM 托管版本）构建原生 HTTP/2 全双工长连接，协议路径：

- **方法全名**：`/dwl.registry.v1.RegistryStreamService/Connect`（契约定义见 `server/src/main/proto/dwl_registry.proto`）
- **鉴权请求头**：gRPC Metadata `x-registry-token`（由 `TokenAuthInterceptor` 强制校验，非法令牌立即返回 `UNAUTHENTICATED`）
- **Keepalive 参数**：服务端 `keepAliveTime=30s`、`keepAliveTimeout=10s`、`permitKeepAliveWithoutCalls=true`、`maxInboundMessageSize=16MB`。

### 双向帧交互时序

```mermaid
sequenceDiagram
    participant C as 微服务客户端 (dwl-registry-starter)
    participant S as XingShu gRPC (:9009)
    participant M as RegistryInstanceStore & SessionHub

    C->>S: 建立 HTTP/2 Bidi Stream (Metadata: x-registry-token)
    C->>S: REGISTER {instance: ip, port, serviceName, weight}
    S->>M: register(inst) 绑定 sessionId 倒排索引
    M-->>S: ACK REGISTERED
    C->>S: SUBSCRIBE {serviceNames: [...]} / CONFIG_WATCH {dataIds: [...]}
    S-->>C: 立即下发当前预序列化 PUSH_SERVICE 快照
    loop 每 10 秒
        C->>S: HEARTBEAT (仅更新 lastBeatMs，零 GC 零广播)
        S-->>C: ACK PONG
    end
    Note over C,S: 当 Pod 优雅退出或 TCP 异常断连
    S->>M: removeSession(sessionId) -> deregisterBySession()
    M-->>C: 180ms 合并窗口后零拷贝广播 PUSH_SERVICE 给所有订阅者
```

## 3. 帧类型规范

| 方向 | 帧类型 (`type`) | 语义 |
| :--- | :--- | :--- |
| Client → Server | `REGISTER` | 注册实例并绑定至当前 gRPC `sessionId`（保留运维侧手动下线/调权状态） |
| Client → Server | `DEREGISTER` | 优雅关闭时主动摘除实例 |
| Client → Server | `HEARTBEAT` | 轻量心跳续约；若服务端返回 `NEED_REGISTER` 则客户端自动重注册 |
| Client → Server | `SUBSCRIBE` / `UNSUBSCRIBE` | 按需订阅/退订服务列表，避免全量广播带宽浪费 |
| Client → Server | `CONFIG_WATCH` | 按需监听配置 DataId，变更时接收 ~120B 轻信号 |
| Server → Client | `PUSH_SERVICE` | 预序列化后的路由快照推送（含 `revision`、`protectTriggered` 与健康实例列表） |
| Server → Client | `PUSH_CONFIG` | 轻量配置变更通知（`namespaceId`、`groupName`、`dataId`、`md5`、`revision`），客户端按需拉取最新配置 |
| Server → Client | `ACK` / `ERROR` | 操作确认或协议错误反馈 |
