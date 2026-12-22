# 07 · 客户端 SDK 接入指南（dwl-registry-starter）

## 1. 概述

`dwl-registry-starter` 是零业务依赖的 Spring Boot 4 / Spring Cloud 2025 标准客户端 Starter，原生实现：

- **Spring Cloud `DiscoveryClient` & `ReactiveDiscoveryClient`**（无缝对接 OpenFeign、RestClient 与 Spring Cloud Gateway `lb://<service>` 路由）；
- **Spring Boot 4 `ConfigDataLocationResolver` & `ConfigDataLoader`**（支持 `spring.config.import: optional:dwl-registry:<dataId>` 原生配置导入）；
- **动态多节点自动发现与故障转移**（支持单节点、逗号多节点列表、以及每 30s 自动拉取 `/v1/data/cluster/nodes` 轮询容灾）；
- **本地磁盘原子快照容灾（`LocalDiskSnapshotCache`）**（默认落盘 `${user.home}/.dwl-registry-cache`，注册中心全不可达时冷启动仍可兜底恢复服务拓扑与配置）。

## 2. Maven 依赖引入

在仓库根目录执行 `mvn install -pl starter -am -DskipTests` 安装到本地仓库（或发布至私有 Maven 仓）后，在业务服务中引入：

```xml
<dependency>
    <groupId>com.dwl</groupId>
    <artifactId>dwl-registry-starter</artifactId>
    <version>1.0.0</version>
</dependency>
```

> **Spring Cloud Gateway 5.0 特别说明**：若接入方为 WebFlux 网关服务，需额外声明 `<artifactId>grpc-netty</artifactId>`（跟随 Spring Boot 4 BOM，不手写 `<version>`）以满足 Gateway 内置 `GrpcSslConfigurer` 的反射检查。

## 3. 标准 `application.yml` 配置模板

```yaml
server:
  port: 8081

spring:
  application:
    name: order-service
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:dev}
  config:
    import:
      - optional:dwl-registry:common-${spring.profiles.active}.yml
      - optional:dwl-registry:${spring.application.name}-${spring.profiles.active}.yml

dwl:
  registry:
    enabled: ${DWL_REGISTRY_ENABLED:true}
    # 集群内写 Service 地址；单节点写单个 URL；多节点写逗号分隔列表：
    # http://10.0.0.1:9008,http://10.0.0.2:9008,http://10.0.0.3:9008
    server-http-addr: ${DWL_REGISTRY_HTTP_ADDR:http://localhost:9008}
    # 可选多节点 gRPC 列表（host1:9009,host2:9009）；为空时回退 grpc-host:grpc-port
    grpc-addrs: ${DWL_REGISTRY_GRPC_ADDRS:}
    grpc-host: ${DWL_REGISTRY_GRPC_HOST:localhost}
    grpc-port: ${DWL_REGISTRY_GRPC_PORT:9009}
    auto-discover-nodes: ${DWL_REGISTRY_AUTO_DISCOVER_NODES:true}
    token: ${DWL_REGISTRY_TOKEN:}
    namespace-id: ${DWL_REGISTRY_NAMESPACE:${SPRING_PROFILES_ACTIVE:dev}}
    group-name: ${DWL_REGISTRY_GROUP:DEFAULT_GROUP}
```

## 4. 编程式配置监听与发布 API

对于需要动态监听或程序化发布 JSON 快照的业务场景（如 API 网关动态路由快照订阅与发布），直接注入 `ObjectProvider<DwlRegistryGrpcClient>`：

```java
// 1. 拉取并实时监听配置变更（gRPC 毫秒推送 + 60s MD5 对账双保险）
ConfigPayload initial = client.getConfig("DEFAULT_GROUP", "gateway-routes.json");
client.watchConfig("DEFAULT_GROUP", "gateway-routes.json", payload -> {
    reloadRoutes(payload.getContent());
});

// 2. 集群内数据面发布配置（需携带有效 X-Registry-Token）
boolean ok = client.publishConfig("DEFAULT_GROUP", dataId, snapshotJson, "json");

// 3. 拉取微前端动态 Manifest（支持按租户命中灰度）
List<Map<String, Object>> manifest = client.fetchFrontendManifest("QIANKUN_MICRO_APP", tenantCode);
```

## 5. 关键配置项速查

| 属性键 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `dwl.registry.enabled` | `false`（代码默认）/ `true`（业务 YAML） | 总开关；单测设 `false` 时 `ConfigDataLocationResolver` 零网络开销直接跳过 |
| `dwl.registry.instance-ip` | 自动取 `POD_IP` 或本机 IP | **注意**：刻意命名为 `instance-ip`/`instance-port`，规避 K8s 自动注入 `DWL_REGISTRY_PORT=tcp://...` 冲突 |
| `dwl.registry.instance-port` | 自动读取 `server.port` | 实例注册端口 |
| `dwl.registry.heartbeat-interval-ms` | `10000` | gRPC 心跳间隔（ms） |
| `dwl.registry.config-check-interval-ms` | `60000` | 配置 MD5 定时对账兜底周期（ms） |
| `dwl.registry.cache-dir` | `${user.home}/.dwl-registry-cache` | 本地磁盘原子快照容灾目录 |
