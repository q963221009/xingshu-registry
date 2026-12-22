# 06 · 前端微应用与多端统一纳管

## 1. 为什么将前端纳入服务注册与发现

在多微前端（如 qiankun 3.0 子应用矩阵）+ 多独立客户端（官网门户、H5、小程序）并存的全栈体系下，仅靠静态代码写死子应用入口地址存在三大痛点：

1. 无法统一感知前端 Nginx 容器是否异常、静态资源是否 502 或响应缓慢；
2. 无法按租户灰度切流前端新版本，也无法在故障时一键摘流进入维护态；
3. 前后端拓扑割裂，排障时难以一眼看出某个微前端所依赖的后端微服务在线健康态。

星枢将前端应用建模为一等公民（`dwl_registry.reg_frontend_app` + `RegistryFrontendStore`），实现**前后端一体化注册、探活、灰度与拓扑联动**。

## 2. 支持的前端形态与数据模型

- **四种形态（`app_type`）**：
  - `QIANKUN_MICRO_APP`：微前端子应用；
  - `STANDALONE_WEB`：独立 Web 门户或控制台；
  - `H5_APP`：移动端 H5 应用；
  - `MINIAPP`：小程序。
- **核心治理字段**：`entryUrl`（正式入口）、`activeRule`（路由激活前缀）、`healthUrl`（内网 Service 或 HTTPS 探活地址）、`version`（正式版本）、`grayVersion` / `grayEntryUrl` / `grayRules`（按租户灰度路由）、`upstreamServices`（关联后端微服务名列表）、`enabled`（上线 / 维护摘流）。

## 3. 定时主动探活、SSRF 防护与上下游拓扑联动

1. **30s 虚拟线程并发主动探活**：
   - `RegistryFrontendStore.scheduledHealthCheck()` 每 30 秒使用虚拟线程对所有启用且配置了 HTTP(S) `healthUrl` 的前端应用发起并发轻量探活，记录 `healthStatus`（`HEALTHY` / `DEGRADED` >1500ms / `DOWN`）、`lastLatencyMs`、`lastHttpStatus` 与 `lastError`；
   - **内置 SSRF 守卫（`validateProbeUrl`）**：仅允许合规 `http`/`https` 协议，强制拒绝 `169.254.169.254`、`169.254.*`、`metadata.google.internal`、`100.100.100.200` 等云元数据敏感地址。
2. **前后端拓扑联动**：查询前端列表时实时关联 `RegistryInstanceStore`，在每条前端记录中回填 `upstreamSummary`（例如 `app-order -> [order-service(2/2), payment-service(2/2)]`）。
3. **示例名册一键导入**：提供 `POST /v1/ops/frontend/apps/seed-dwl` 一键导入 6 个覆盖多形态的前端示例应用，便于快速体验探活与灰度能力。

## 4. 主壳微前端动态 Manifest 接入链路

```mermaid
sequenceDiagram
    participant Main as 主基座微前端
    participant GW as API 网关
    participant REG as XingShu Registry

    Main->>GW: GET /api/registry/frontend/manifest?appType=QIANKUN_MICRO_APP&tenantCode=vip01 (1.2s 超时)
    GW->>REG: GET /v1/data/frontend/manifest (15s 本地缓存 + X-Registry-Token)
    REG-->>GW: 返回启用中的微前端清单（命中 grayRules 自动切换 grayEntryUrl & grayVersion）
    GW-->>Main: 200 OK Manifest JSON
    Main->>Main: 合并动态入口与版本参数 ?v=<version>
    Note over Main: 若超时或网络异常，自动静默回退静态微前端入口，零阻塞启动
```

CI/CD 流水线发布前端新镜像后，还可直接调用内网数据面 `POST /v1/data/frontend/register` 自动上报新 `version` 与 `entryUrl`。
