# 03 · 动态多节点高可用集群与容灾机制

## 1. 不写死节点数：集群内外自适应模式

星枢通过 `DWL_REGISTRY_CLUSTER_MODE` 实现单节点与动态多节点的零代码切换：

| 模式 | 适用场景 | 行为特征 |
| :--- | :--- | :--- |
| **`AUTO`（默认）** | K8s 集群 / 通用部署 | 启动时自动探测 Redis：连通则加入动态多节点集群并按实际在线节点数自动识别（1/2/3/5/N 节点自适应）；Redis 不可达则无感降级为单节点内存模式 |
| **`STANDALONE`** | 集群外单机 / 边缘 / 本地联调 | 强制关闭 Redis 同步，零 Redis 依赖，单容器即可独立承载服务发现与配置中心 |
| **`CLUSTER`** | 集群外多机 / Docker Compose 多节点 | 显式声明多节点集群模式，各节点通过 `DWL_REGISTRY_ADVERTISE_HOST`、`ADVERTISE_HTTP_PORT`、`ADVERTISE_GRPC_PORT` 广播对外可达地址 |

## 2. 无状态多节点同步架构（Redis Sharded Hash + Redis Stream）

摒弃复杂的 Raft 选主运维负担，每个节点均为对等无状态副本，可任意水平扩缩容：

- **独立守护节点心跳注册表**：每节点在独立守护线程池（`dwl-reg-cluster-hb`）每 `5s` 向 Redis 写入 `dwl:reg:node:{nodeId}`（TTL `45s`，9 倍冗余，彻底隔离前端探活与常规 `@Scheduled` 任务），包含 `podIp`、`httpAddr`、`grpcAddr`、`activeGrpcStreams`、`serviceCount`、`instanceCount`、`heapUsedMb` 与 `uptimeSec`；
- **动态节点发现接口**：数据面暴露 `GET /v1/data/cluster/nodes`（需 `X-Registry-Token`），客户端每 30s 自动拉取全部在线节点，新增/下线节点无需修改客户端配置；
- **增量事件广播 + 20s 反熵全量自愈对账**：仅在实例上下线、治理变更、配置发布时写入分片 Hash `dwl:reg:svc:{serviceKey}` 并追加 Redis Stream `dwl:reg:stream:events`（自动裁剪保留最近 10,000 条），读流量与心跳零打 Redis；每 `20s` 执行一次 `reconcileWithRedis()` 自动补写本节点丢失的 Redis 记录并拉回其他存活属主节点缺失的本地实例，从机制上根绝多节点脑裂；
- **冷启动活属主预热**：新扩容节点启动时扫描 Redis Hash，仅恢复持久实例或属主节点仍持有有效心跳的临时实例，瞬时对齐全集群状态。

## 3. 故障切换防竞态与宕机孤儿接管

```mermaid
sequenceDiagram
    participant App as 业务微服务
    participant N1 as 节点 1（即将宕机/重启）
    participant Redis as Redis Hash + Stream
    participant N2 as 节点 2（存活）

    Note over N1: 收到 SIGTERM 或突发宕机
    App->>N2: gRPC 1s 自动重连并发送 REGISTER
    N2->>Redis: INST_UPSERT (ownerNodeId = N2)
    N1-->>Redis: 延迟到达的 INST_REMOVE (originNode = N1)
    Note over Redis,N2: 双重属主校验：current.ownerNodeId (N2) != originNode (N1)
    Redis-->>Redis: 丢弃旧属主 N1 的过期删除，保护 N2 新注册实例
    N2-->>N2: 忽略过期 INST_REMOVE，全集群 100% 保持零实例丢失
```

关键工程保证：
1. **`ownerNodeId` 变更必广播**：`RegistryInstanceStore.register()` 将 `ownerNodeId` 变化纳入 `topologyChanged`，确保重连后第一时间覆盖更新 Redis 与对端属主；
2. **内存 + Redis 双重属主校验**：`deregisterByKeyIfOwner()` 与 `publishInstanceRemove()` 严格核验 `expectedOwnerNodeId == current.ownerNodeId`，彻底根治故障切换期延迟摘流误删重连实例的竞态；
3. **双次确认宕机属主孤儿收割**：`evictExpiredInstances()` 对其他存活节点持有的实例跳过本地超时误判；当远端属主心跳超过 `45s` TTL 消失后，还须经**连续 2 个巡检周期（≥10s）**按属主去重二次确认失联（带 45s 启动宽限期），方才通过 `publishOrphanRemove(serviceKey, instanceId, deadOwnerNodeId)` 清理本地与 Redis 孤儿实例；
4. **前端探活虚拟线程隔离**：`RegistryFrontendStore.scheduledHealthCheck()` 采用 JDK 25 虚拟线程并行探活，配合 `spring.task.scheduling.pool.size=6`，彻底杜绝慢 HTTP 探活饿死集群心跳与超时巡检。

## 4. 生产 Kubernetes 高可用配置要点

- `replicas: 3` + `TopologySpreadConstraints(maxSkew=1, topologyKey=kubernetes.io/hostname)` + `PodAntiAffinity`（跨节点分散调度）；
- `PodDisruptionBudget(minAvailable=2)`：保障节点维护排空时至少 2 节点持续在线；
- `Service/dwl-registry`（ClusterIP `9008`/`9009`）+ `Service/dwl-registry-headless`（`clusterIP: None` 支持客户端 DNS 直连全部 Pod）；
- 独立控制台 `dwl-registry-console` 同步采用 `replicas: 2` 跨节点部署。
