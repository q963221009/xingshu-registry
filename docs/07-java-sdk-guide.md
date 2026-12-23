# 07 · 客户端 SDK 接入指南（`xingshu-registry-spring-boot-starter`）

> 完整 11 章实战配置、8 格式示例、多语言接入与 Nacos 迁移指南请参阅：[10 · 全栈详细接入手册](./10-integration-manual.md)。

## 1. 直接从 Maven 中央仓库引入（已正式发布）

`cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0` 已发布至 **Maven Central**（`repo1.maven.org`）与阿里云公共镜像（`maven.aliyun.com`），无需额外配置仓库：

### Maven

```xml
<dependency>
    <groupId>cn.duowanglian</groupId>
    <artifactId>xingshu-registry-spring-boot-starter</artifactId>
    <version>1.1.0</version>
</dependency>
```

### Gradle（Kotlin DSL）

```kotlin
dependencies {
    implementation("cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0")
}
```

> **Spring Cloud Gateway 5.0 特别说明**：若接入方为 WebFlux 网关服务，需额外声明 `<artifactId>grpc-netty</artifactId>`（跟随 Spring Boot 4 BOM，不手写 `<version>`）以满足 Gateway 内置 `GrpcSslConfigurer` 的类检查。

## 2. 标准 `application.yml` 模板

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
    server-http-addr: ${DWL_REGISTRY_HTTP_ADDR:http://localhost:9008}
    grpc-addrs: ${DWL_REGISTRY_GRPC_ADDRS:}
    grpc-host: ${DWL_REGISTRY_GRPC_HOST:localhost}
    grpc-port: ${DWL_REGISTRY_GRPC_PORT:9009}
    auto-discover-nodes: ${DWL_REGISTRY_AUTO_DISCOVER_NODES:true}
    token: ${DWL_REGISTRY_TOKEN:}
    namespace-id: ${DWL_REGISTRY_NAMESPACE:${SPRING_PROFILES_ACTIVE:dev}}
    group-name: ${DWL_REGISTRY_GROUP:DEFAULT_GROUP}
    lane: ${APP_LANE:}
    depends-on: ${APP_DEPENDS_ON:}
```

## 3. 核心能力一览

- **服务注册与发现**：`DiscoveryClient`、`ReactiveDiscoveryClient`、自动集群节点发现、优雅下线、断连即时摘流。
- **8 种配置格式与热刷新**：`yaml` / `properties` / `json` / `xml`（禁用 DOCTYPE 防 XXE）/ `toml` / `ini` / `html` / `text`，自动驱动 `@RefreshScope`（`EnvironmentChangeEvent`）与 `@RegistryConfigListener`。
- **双层快照容灾**：内存 + 本地磁盘（`${user.home}/.dwl-registry-cache`）。
- **OpenFeature 特性开关**：`DwlOpenFeatureClient`（15s 本地缓存，fail-open 安全回落）。
- **全链路泳道染色与调用链边采集**：`DwlLaneServletFilter` + `DwlRegistryFeignInterceptor` + `DwlTraceEdgeReporter`。

## 4. 编程式 API 示例

```java
// 1. 拉取并监听配置
ConfigPayload initial = client.getConfig("DEFAULT_GROUP", "gateway-routes.json");
client.watchConfig("DEFAULT_GROUP", "gateway-routes.json", payload -> reload(payload.getContent()));

// 2. 发布配置（默认分组）
boolean ok = client.publishConfig("runtime-rule.json", "{\"qps\":300}", "json");

// 3. 声明式监听
@RegistryConfigListener(dataId = "feature-rules.toml")
public void onTomlChanged(String content) {
    // 毫秒推送自动回调
}

// 4. OpenFeature 本地缓存求值
boolean enabled = featureClient.getBoolean("order.checkout_v2", userId, Map.of("region", "cn-east"), false);

// 5. 拉取前端微应用灰度 Manifest
List<Map<String, Object>> manifest = client.fetchFrontendManifest("QIANKUN_MICRO_APP", tenantCode);
```

完整 24 项配置属性说明与常见问题排查见 [10 · 全栈详细接入手册](./10-integration-manual.md)。
