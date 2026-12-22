# 09. XingShu v2.0 新一代全域控制面枢纽架构指南

XingShu Registry v2.0 将传统「服务注册 + 配置中心」正式升维为 **新一代后量子云原生与 AI 控制面枢纽（Quantum-Safe Cloud & Agentic Control Plane Hub）**，围绕 **四维统一资产平面 + 实时治理控制面 + 零信任后量子身份 + AI 原生自托管协议** 构建完整的下一代基础设施底座。

---

## 一、六大代际跃升能力总览

| 支柱能力 | 核心价值 | 控制面端点 (`/v1/ops/**`) | 数据面端点 (`/v1/data/**`) |
| :--- | :--- | :--- | :--- |
| **1. 四维资产注册平面** | 统一纳管微服务、微前端/H5/小程序、**MCP Server / A2A Agent / 大模型端点池**、抗量子配置 | `/v1/ops/hub/ai-assets/**` | `GET /v1/data/ai/discover` |
| **2. 配置灰度双轨 + 真热更新** | IP/泳道/百分比灰度配置、一键转全量、监听客户端 MD5 一致性矩阵 + Spring `@RefreshScope` / `@RegistryConfigListener` | `/v1/ops/configs/gray/**`<br>`/v1/ops/configs/watchers` | `GET /v1/data/configs?clientIp=&lane=` |
| **3. CNCF OpenFeature 特性开关** | 多变体开关（Boolean/String/Number/JSON）、条件规则 + 确定性 SHA-256 百分比放量分桶 | `/v1/ops/hub/flags/**` | `POST /v1/data/flags/evaluate`<br>`POST /v1/data/flags/evaluate-all` |
| **4. 流量治理 & Envoy xDS v3** | 统一发布泳道染色、限流、熔断、混沌故障注入策略，并实时编译为标准 **Envoy xDS v3 (CDS/EDS/RDS)** 快照 | `/v1/ops/hub/traffic-policies`<br>`/v1/ops/hub/xds/snapshot` | `GET /v1/data/traffic/policies`<br>`GET /v1/data/xds/snapshot` |
| **5. 四维拓扑 · 爆炸半径 · 时间机器** | 自动聚合跨前端/AI/微服务/配置/开关/策略依赖图；BFS 变更前爆炸半径推演 + 不可变事件时间机器（支持 CloudEvents 1.0） | `/v1/ops/hub/topology`<br>`/v1/ops/hub/blast-radius`<br>`/v1/ops/hub/timeline/**` | 通过内置 MCP Server 工具查询 |
| **6. PQC-SPIFFE CA + 自托管 MCP Server** | 基于 **NIST FIPS 204 ML-DSA-65** 签发短期工作负载身份（`XSPQC1.*`）支持全集群毫秒吊销；内置标准 JSON-RPC 2.0 MCP Server 暴露 7 大安全运维工具 | `/v1/ops/hub/spiffe/**`<br>`POST /v1/ops/mcp` | `POST /v1/data/svid/issue`<br>`POST /v1/data/svid/verify`<br>`POST /v1/data/mcp` |

---

## 二、Spring Boot 4 真·热更新与 SDK 使用示例

### 1. `@RefreshScope` 自动热更新（零侵入）

凡是通过 `spring.config.import: dwl-registry:...` 导入的配置，`DwlRegistryConfigRefresher` 会在启动后自动注册 gRPC 实时监听；配置发布或灰度切换时热替换 `ConfigurableEnvironment` 中的 `PropertySource`，并自动发布 Spring Cloud `EnvironmentChangeEvent`：

```yaml
spring:
  config:
    import:
      - optional:dwl-registry:order-service-prod.yml
dwl:
  registry:
    enabled: true
    namespace-id: prod
    lane: canary   # 声明泳道标签，自动命中 lane:canary 灰度配置并上报至监听一致性矩阵
```

```java
@RefreshScope
@RestController
public class OrderConfigDemo {
    @Value("${app.rateLimit:100}")
    private int rateLimit;
}
```

### 2. `@RegistryConfigListener` 声明式热监听

```java
@Component
public class DynamicRuleHolder {

    @RegistryConfigListener(dataId = "risk-rules.json")
    public void onRuleChanged(String rawJson) {
        // 毫秒级收到最新配置内容（自动支持灰度命中与本地磁盘快照兜底）
    }
}
```

### 3. 直接调用 v2.0 枢纽 SDK（OpenFeature / AI 发现 / 流量策略 / PQC-SVID）

```java
@Service
public class HubSdkDemo {
    private final DwlRegistryGrpcClient hub;

    public HubSdkDemo(DwlRegistryGrpcClient hub) {
        this.hub = hub;
    }

    public void demo() {
        // 1. OpenFeature 实时求值
        Map<String, Object> flag = hub.evaluateFeatureFlag("ai_auto_reconcile", "user-10086", Map.of("tenant", "vip01"));

        // 2. 按语义能力标签动态发现健康 MCP Server / A2A Agent（支持按租户灰度切流）
        List<Map<String, Object>> mcps = hub.discoverAiAssets("MCP_HTTP", "order.audit", "vip01");

        // 3. 签发并验证后量子 ML-DSA-65 SPIFFE 工作负载身份
        Map<String, Object> svid = hub.issueWorkloadSvid("agent", "sre-commander", 3600L);
        Map<String, Object> verify = hub.verifyWorkloadSvid(String.valueOf(svid.get("token")));
    }
}
```

---

## 三、AI 运维智能体直连星枢自托管 MCP Server

星枢自身即是一个标准 **MCP Server（Model Context Protocol JSON-RPC 2.0）**，外部 AI 智能体（Claude / Cursor / OpenCode / 企业 SRE Agent）可通过 `POST /v1/data/mcp`（数据面 `X-Registry-Token`）或 `POST /v1/ops/mcp`（控制面后量子隧道 + RBAC）直接发现并调用 7 大只读与推演工具：

1. `inspect_cluster_overview` — 查询集群多节点健康态势与四维资产统计
2. `query_service_instances` — 查询指定微服务全部注册实例与推空保护状态
3. `simulate_blast_radius` — 对任意微服务/配置/AI 资产执行变更前四维拓扑爆炸半径推演
4. `evaluate_feature_flag` — 实时求值 CNCF OpenFeature 特性开关
5. `discover_ai_agents_and_mcp` — 按能力标签与租户灰度规则动态发现 AI 资产
6. `query_control_plane_timeline` — 回放控制面时间机器事件流辅助故障定位
7. `export_envoy_xds_snapshot` — 导出当前命名空间 Envoy xDS v3 (CDS/EDS/RDS) 快照

```bash
curl -X POST http://localhost:9008/v1/data/mcp \
  -H "Content-Type: application/json" \
  -H "X-Registry-Token: ${DWL_REGISTRY_CLIENT_TOKEN}" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}'
```
