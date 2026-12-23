# 星枢（XingShu）全栈详细接入手册（v2.1 / SDK 1.1.0）

本手册面向业务开发、架构师与 SRE，提供从 **Maven 中央仓库一键引入** 到 **生产级治理与多语言接入** 的端到端实战指南。

> **Maven Central 正式状态**：`cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0` 已在 Maven 中央仓库与阿里云公共镜像双线正式发布（`PUBLISHED`），无需配置任何私有仓库即可直接拉取。

---

## 第 1 章：1 分钟快速接入

### 1.1 Maven 引入

```xml
<dependency>
    <groupId>cn.duowanglian</groupId>
    <artifactId>xingshu-registry-spring-boot-starter</artifactId>
    <version>1.1.0</version>
</dependency>
```

### 1.2 Gradle 引入（Kotlin DSL）

```kotlin
dependencies {
    implementation("cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0")
}
```

### 1.3 版本兼容性矩阵

| 组件 | 支持版本 |
| --- | --- |
| JDK | 21 / 25 LTS（字节码目标 `--release 21`） |
| Spring Boot | 4.1.x |
| Spring Cloud | 2025.1.x（`spring-cloud-commons` / `spring-cloud-context`） |
| Spring Cloud Gateway | 5.0.x（WebFlux，见 3.3 特别说明） |
| OpenFeign | 可选依赖（类路径存在 `feign-core` 时自动启用泳道透传） |

---

## 第 2 章：三套标准 `application.yml` 模板与完整参数表

### 2.1 场景 A：本地开发 / 单节点体验

```yaml
server:
  port: 8081

spring:
  application:
    name: order-service
  profiles:
    active: dev
  config:
    import:
      - optional:dwl-registry:common-dev.yml
      - optional:dwl-registry:${spring.application.name}-dev.yml

dwl:
  registry:
    enabled: true
    server-http-addr: http://127.0.0.1:9008
    grpc-host: 127.0.0.1
    grpc-port: 9009
    token: ${DWL_REGISTRY_TOKEN:<YOUR_TOKEN>}
    namespace-id: dev
    group-name: DEFAULT_GROUP
```

### 2.2 场景 B：多节点物理机 / 虚拟机集群

```yaml
dwl:
  registry:
    enabled: true
    server-http-addr: http://10.0.1.11:9008,http://10.0.1.12:9008,http://10.0.1.13:9008
    grpc-addrs: 10.0.1.11:9009,10.0.1.12:9009,10.0.1.13:9009
    auto-discover-nodes: true
    token: ${DWL_REGISTRY_TOKEN:<YOUR_TOKEN>}
    namespace-id: prod
    group-name: DEFAULT_GROUP
    lane: ${APP_LANE:}
    depends-on: dwl-system,dwl-auth
```

### 2.3 场景 C：Kubernetes 生产环境

```yaml
dwl:
  registry:
    enabled: true
    server-http-addr: http://dwl-registry.dwl.svc.cluster.local:9008
    grpc-host: dwl-registry-headless.dwl.svc.cluster.local
    grpc-port: 9009
    auto-discover-nodes: true
    token: ${DWL_REGISTRY_TOKEN}
    namespace-id: ${DWL_REGISTRY_NAMESPACE:prod}
    group-name: ${DWL_REGISTRY_GROUP:DEFAULT_GROUP}
    # 避免与 K8s 自动注入的 DWL_REGISTRY_PORT=tcp://... 冲突，使用独立字段名
    instance-ip: ${POD_IP:}
    instance-port: ${SERVER_PORT:8080}
    lane: ${APP_LANE:}
    depends-on: ${APP_DEPENDS_ON:}
```

### 2.4 全量 24 项 `dwl.registry.*` 属性速查表

| 属性名 | 默认值 | 说明 |
| --- | --- | --- |
| `dwl.registry.enabled` | `false` | SDK 总开关；单测设 `false` 时零网络开销跳过 |
| `dwl.registry.server-http-addr` | `http://dwl-registry:9008` | 数据面 HTTP 地址（支持逗号分隔多节点） |
| `dwl.registry.grpc-addrs` | `""` | 可选多节点 gRPC 列表（`host1:9009,host2:9009`） |
| `dwl.registry.grpc-host` | `dwl-registry` | 单节点或兜底 gRPC 主机名 |
| `dwl.registry.grpc-port` | `9009` | gRPC HTTP/2 双向长连接端口 |
| `dwl.registry.auto-discover-nodes` | `true` | 每 30s 自动拉取 `/v1/data/cluster/nodes` 刷新节点列表 |
| `dwl.registry.token` | `""` | 数据面令牌（对应服务端 `DWL_REGISTRY_CLIENT_TOKEN`） |
| `dwl.registry.namespace-id` | `public` | 命名空间标识（如 `prod` / `dev` / `public`） |
| `dwl.registry.group-name` | `DEFAULT_GROUP` | 服务与配置分组 |
| `dwl.registry.service-name` | `${spring.application.name}` | 注册服务名称 |
| `dwl.registry.instance-ip` | `${POD_IP}` / 本机 IP | 实例对外注册 IP |
| `dwl.registry.instance-port` | `${server.port:8080}` | 实例对外端口 |
| `dwl.registry.weight` | `1.0` | 负载均衡权重 |
| `dwl.registry.cluster-name` | `DEFAULT` | 逻辑集群名 |
| `dwl.registry.lane` | `""` | 灰度泳道标签（如 `canary` / `blue` / `green`） |
| `dwl.registry.depends-on` | `""` | 上游依赖服务列表（逗号分隔，自动绘制拓扑） |
| `dwl.registry.trace-telemetry-enabled` | `true` | 启用真实调用链边采集上报 |
| `dwl.registry.trace-flush-interval-ms` | `15000` | 调用链边批量上报间隔（ms） |
| `dwl.registry.traffic-policy-enabled` | `true` | 启用流量/泳道路由策略缓存拉取与决策 |
| `dwl.registry.policy-refresh-interval-ms` | `15000` | 流量策略刷新间隔（ms） |
| `dwl.registry.register-enabled` | `true` | 是否注册本实例（仅消费方设 `false`） |
| `dwl.registry.heartbeat-interval-ms` | `10000` | gRPC 心跳发送间隔（最小 3000ms） |
| `dwl.registry.reconcile-interval-ms` | `60000` | 配置 MD5 定时对账间隔（最小 15000ms） |
| `dwl.registry.cache-dir` | `${user.home}/.dwl-registry-cache` | 本地磁盘快照容灾目录 |
| `dwl.registry.metadata` | `{}` | 自定义实例元数据键值对 |

> **环境变量兜底顺序**：显式 YAML 属性 > 环境变量（`DWL_REGISTRY_HTTP_ADDR` / `DWL_REGISTRY_TOKEN` / `DWL_REGISTRY_NAMESPACE` / `DWL_REGISTRY_GROUP` / `DWL_REGISTRY_LANE`）> 代码默认值。

---

## 第 3 章：服务注册、发现与网关集成

### 3.1 自动装配的 Spring Cloud 能力

开启 `dwl.registry.enabled=true` 后自动注册：
- `DiscoveryClient`（`DwlDiscoveryClient`）— 适配 OpenFeign、`RestClient`、`@LoadBalanced`
- `ReactiveDiscoveryClient`（`DwlReactiveDiscoveryClient`）— 适配 WebFlux / Spring Cloud Gateway `lb://<service>`

### 3.2 编程式 API（`DwlRegistryGrpcClient`）

```java
@Resource
private DwlRegistryGrpcClient registryClient;

public void inspectAndPublish() {
    List<DwlRegistryModels.ClientInstance> list = registryClient.getInstances("dwl-system");
    boolean published = registryClient.publishConfig("runtime-rule.json", "{\"qps\":300}", "json");
    String activeTarget = registryClient.getActiveGrpcTarget();
    Set<String> subscribed = registryClient.getSubscribedServices();
    Set<String> watched = registryClient.getWatchedConfigs();
}
```

### 3.3 Spring Cloud Gateway 5 (WebFlux) 特别说明

若接入方为 Spring Cloud Gateway 5.0 网关服务，除引入本 Starter 外，建议显式补充与 Spring Boot 4 BOM 对齐的 `grpc-netty`（不手写 `<version>`），以满足网关内置 `GrpcSslConfigurer` 的类检查：

```xml
<dependency>
    <groupId>io.grpc</groupId>
    <artifactId>grpc-netty</artifactId>
</dependency>
```

### 3.4 优雅下线与雪崩推空保护

- **优雅下线**：容器停止（SIGTERM）时 `DwlRegistryGrpcClient.close()` 自动发送 `DEREGISTER` 帧，其余订阅者毫秒级摘除该实例；
- **异常断连**：gRPC HTTP/2 长连接异常断开时，服务端立即摘流并经 Redis Stream 同步全集群；
- **30% 推空保护（Fail-Open）**：当某服务健康实例比例跌破 `protectThreshold`（默认 `0.30`）时，自动返回全量启用实例，防止误摘雪崩。

---

## 第 4 章：8 种配置格式、热更新与灰度加密

### 4.1 8 种原生格式与读取方式

`DwlConfigPropertySourceParser` 与服务端校验器、控制台 CodeMirror 6 编辑器完全一致：

| 格式 | 推荐后缀 | 解析行为与读取方式 |
| --- | --- | --- |
| `yaml` | `.yml` / `.yaml` | 标准 YAML 展平为点分键（支持多文档） |
| `properties` | `.properties` | 标准 JDK Properties 键值对 |
| `json` | `.json` | JSON 无损展平为点分键 |
| `xml` | `.xml` | **禁用 DOCTYPE / 外部实体防 XXE**；属性与节点展平为点分键，同时保留 `dwl.registry.raw.<dataId>` |
| `toml` | `.toml` | 轻量零依赖解析（支持 `[section]`、数组、数字、布尔与 `#` 注释） |
| `ini` | `.ini` / `.conf` | 支持 `[section]`、`;`/`#` 注释，展平为 `section.key` |
| `html` | `.html` / `.htm` | 安全封装 `content` 与 `dwl.registry.raw.<dataId>` |
| `text` | `.txt` | 安全封装 `content` 与 `dwl.registry.raw.<dataId>` |

### 4.2 `spring.config.import` 多空间与分组参数

```yaml
spring:
  config:
    import:
      - optional:dwl-registry:common.yml
      - optional:dwl-registry:payment.toml?namespace=prod&group=PAY_GROUP
      - optional:dwl-registry:notice.html?group=PORTAL_GROUP
```

### 4.3 两种配置热更新模式

1. **零侵入自动热刷新**：凡经 `spring.config.import` 加载的配置源，服务端变更时自动通过 gRPC 毫秒推送，替换 `ConfigurableEnvironment` 中的 `PropertySource` 并发布 `EnvironmentChangeEvent`，原生驱动 `@RefreshScope` 与 `@ConfigurationProperties` 重载。
2. **声明式回调（`@RegistryConfigListener`）**：支持 0 参数、`String content`、`ConfigPayload payload` 三种签名：

```java
@Component
public class RuleReloadListener {

    @RegistryConfigListener(dataId = "rate-limit.json")
    public void onRateLimit(String json) {
        // 每次发布新版本自动触发
    }

    @RegistryConfigListener(group = "PAY_GROUP", dataId = "bank-config.xml")
    public void onXmlConfig(DwlRegistryModels.ConfigPayload payload) {
        long rev = payload.getRevision();
        String md5 = payload.getMd5();
        String rawXml = payload.getContent();
    }
}
```

### 4.4 灰度配置、加密落库与磁盘快照容灾

- **灰度规则**：控制台编辑抽屉 → `灰度发布` 页签支持按泳道/IP（如 `lane:canary,ip:10.0.0.12`）或百分比（`percentage:20`）下发双轨灰度，支持一键转全量；客户端自动上报当前 `md5` 形成监听者漂移矩阵。
- **抗量子加密存储（`enc:pqc1:`）**：勾选“加密落库”后，数据库仅存储 NIST FIPS 203 `ML-KEM-768` + `AES-256-GCM` 信封密文；AAD 强制绑定 `namespaceId@@groupName@@dataId`，防跨空间密文替换。
- **双层快照容灾**：每次成功拉取自动写入 `${user.home}/.dwl-registry-cache`，控制面不可达时冷启动自动兜底。

---

## 第 5 章：OpenFeature 特性开关（`DwlOpenFeatureClient`）

内置亚毫秒本地缓存（默认 TTL 15s）与 fail-open 兜底，网络异常或开关不存在时安全返回调用方默认值：

```java
@Resource
private DwlOpenFeatureClient featureClient;

public void run(String tenantId, String userId) {
    Map<String, Object> ctx = Map.of("tenantId", tenantId, "region", "cn-east");
    boolean useV2 = featureClient.getBoolean("order.checkout_v2", userId, ctx, false);
    String theme = featureClient.getString("ui.theme", userId, ctx, "light");
    int maxRetry = featureClient.getInt("rpc.max_retry", userId, ctx, 2);
}
```

单元测试中可通过 `featureClient.putLocalCache(...)` 直接打桩，无需启动注册中心。

---

## 第 6 章：全链路泳道染色与流量路由

1. **后端泳道标记**：设置 `dwl.registry.lane: canary`（环境变量 `APP_LANE=canary`），实例自动携带 `metadata.lane=canary`。
2. **入站透传**：Servlet 应用自动装配 `DwlLaneServletFilter`，提取 `X-Xingshu-Lane` 与 `X-Caller-Service` 写入 `DwlLaneContextHolder`。
3. **出站透传**：存在 `feign-core` 时自动装配 `DwlRegistryFeignInterceptor`，将泳道与调用方透传至下游。
4. **前端联动**：浏览器侧通过 `?lane=canary` 写入 `sessionStorage`，全局 `fetch` 拦截器自动附加 `X-Xingshu-Lane` 请求头。
5. **策略治理**：在控制台 `服务` → 点击任意服务 → 右侧上下文抽屉 → `泳道路由` 页签配置权重、Header 与泳道规则，SDK 每 15s 自动同步生效。

---

## 第 7 章：实测调用链拓扑与爆炸半径

- **声明依赖**：配置 `dwl.registry.depends-on: dwl-system,dwl-auth`；
- **实测采集**：开启 `dwl.registry.trace-telemetry-enabled: true`（默认），`DwlTraceEdgeReporter` 按 15s 聚合上报调用边至 `POST /v1/data/telemetry/edges`；
- **爆炸半径推演**：在控制台 `拓扑` 页切换 `星团总览` / `节点聚焦` / `全量明细`，选中任意服务或配置节点即可执行 BFS 影响面分析。

---

## 第 8 章：前端微应用 Manifest 与 AI/MCP 资产接入

### 8.1 拉取微前端灰度 Manifest

```bash
curl -fsS -H "X-Dwl-Registry-Token: <YOUR_TOKEN>" \
  "http://dwl-registry:9008/v1/data/frontend/manifest?namespaceId=prod&appType=QIANKUN_MICRO_APP&tenantCode=t001"
```

### 8.2 AI / MCP 资产自注册（含自动探活）

```bash
curl -fsS -X POST "http://dwl-registry:9008/v1/data/ai/register?probeNow=true" \
  -H "Content-Type: application/json" \
  -H "X-Dwl-Registry-Token: <YOUR_TOKEN>" \
  -d '{
    "namespaceId": "prod",
    "assetCode": "finance-mcp",
    "assetName": "财务 MCP 工具服务",
    "assetType": "MCP_HTTP",
    "endpointUrl": "http://dwl-finance:8080/mcp",
    "upstreamServices": "dwl-finance"
  }'
```

### 8.3 发现 AI / MCP 资产

```bash
curl -fsS -H "X-Dwl-Registry-Token: <YOUR_TOKEN>" \
  "http://dwl-registry:9008/v1/data/ai/discover?namespaceId=prod&assetType=MCP_HTTP"
```

---

## 第 9 章：多语言接入（Go / Python / curl）

数据面 `/v1/data/**` 统一使用 JSON 包络（`{code, message, data}`）与请求头 `X-Dwl-Registry-Token: <YOUR_TOKEN>`。

### 9.1 Python 示例（注册 + 拉取配置 + 特性开关）

```python
import requests

BASE = "http://dwl-registry:9008"
HEADERS = {"X-Dwl-Registry-Token": "<YOUR_TOKEN>"}

# 1. 注册实例
requests.post(f"{BASE}/v1/data/instances/register", headers=HEADERS, json={
    "namespaceId": "prod",
    "groupName": "DEFAULT_GROUP",
    "serviceName": "py-analytics",
    "instanceId": "10.0.0.21#8000#DEFAULT",
    "ip": "10.0.0.21",
    "port": 8000,
    "weight": 1.0,
    "clusterName": "DEFAULT",
    "ephemeral": True,
}).raise_for_status()

# 2. 拉取配置（带泳道灰度）
cfg = requests.get(f"{BASE}/v1/data/configs", headers=HEADERS, params={
    "namespaceId": "prod",
    "groupName": "DEFAULT_GROUP",
    "dataId": "py-analytics.toml",
    "lane": "canary",
}).json()
print(cfg["data"]["content"])

# 3. 求值 OpenFeature 开关
flag = requests.post(f"{BASE}/v1/data/flags/evaluate", headers=HEADERS, json={
    "namespaceId": "prod",
    "flagKey": "ml.model_v2",
    "targetingKey": "tenant-01",
    "context": {"region": "cn"},
}).json()
print(flag["data"]["value"])
```

### 9.2 gRPC 双向流帧协议（非 Java 长连）

- **Endpoint**：`/dwl.registry.v1.RegistryStream/Connect`（UTF-8 JSON 字节帧）
- **Metadata 鉴权头**：`x-dwl-registry-token: <YOUR_TOKEN>`
- **上行帧**：`REGISTER` / `HEARTBEAT` / `DEREGISTER` / `SUBSCRIBE` / `CONFIG_WATCH`
- **下行帧**：`PUSH_SERVICE` / `PUSH_CONFIG` / `ACK`

完整接口列表见 [HTTP & gRPC 协议参考](./09-nextgen-hub-v2.md)。

---

## 第 10 章：从 Nacos 平滑迁移对照表

| Nacos 概念 / 配置 | 星枢（XingShu）对应项 |
| --- | --- |
| `spring-cloud-starter-alibaba-nacos-discovery` + `config` | `cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0` |
| `spring.cloud.nacos.server-addr` | `dwl.registry.server-http-addr` + `grpc-host` / `grpc-port` |
| `spring.cloud.nacos.discovery.namespace` | `dwl.registry.namespace-id` |
| `spring.cloud.nacos.discovery.group` | `dwl.registry.group-name` |
| `spring.config.import=optional:nacos:app.yml` | `spring.config.import=optional:dwl-registry:app.yml` |
| `@NacosConfigListener` | `@RegistryConfigListener` |
| `@RefreshScope` | 原生兼容（自动触发 `EnvironmentChangeEvent`） |
| 敏感配置 KMS 插件 | 内置 NIST `ML-KEM-768` + `AES-256-GCM` 信封加密（`enc:pqc1:`） |

---

## 第 11 章：生产安全加固与高频排错 FAQ

1. **公网物理隔离**：务必在 Ingress / Nginx 层拦截 `/v1/data/**`（返回 `403`），仅向公网暴露管控台与 `/v1/ops/**`。
2. **控制面严格抗量子**：生产推荐设置 `DWL_REGISTRY_PQC_MODE=STRICT_PQC_ONLY`，自动拒绝任何未通过 `pqc-v1` 隧道加密的控制面请求。
3. **K8s 环境变量命名避坑**：切勿使用 `DWL_REGISTRY_PORT` 配置服务端口（会被 K8s ServiceLink 注入为 `tcp://...`），SDK 刻意采用 `dwl.registry.instance-port` / `dwl.registry.grpc-port`。
4. **启动报 `ConfigDataResourceNotFoundException`**：检查 `dwl.registry.enabled`、`token` 与目标 `namespaceId`/`groupName`/`dataId`；非强制配置请加 `optional:` 前缀。
5. **XML 配置被拒绝**：为防御 XXE 漏洞，解析器强制禁用 `<!DOCTYPE>` 与外部实体，请移除 DTD 声明。
6. **多节点数据不一致排查**：检查 `DWL_REGISTRY_CLUSTER_SYNC=true` 且所有节点连入同一 Redis DB 与 PostgreSQL Schema，在控制台总览页可实时查看各节点心跳时间、堆水位与 gRPC 长连分布。
