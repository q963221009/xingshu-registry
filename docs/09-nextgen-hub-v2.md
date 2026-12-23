# 09 · XingShu v2.1 六大核心平面接口一览

XingShu Registry v2.1 围绕 **轻量、实用、抗量子** 原则，收敛聚焦真实生产最核心的 6 大控制面平面：

| 核心平面 | 能力说明 | 控制面端点 (`/v1/ops/**`) | 数据面端点 (`/v1/data/**`) |
| :--- | :--- | :--- | :--- |
| **1. 服务注册与发现** | gRPC HTTP/2 双向流、推空保护、实例治理与对象上下文抽屉 | `/v1/ops/services/**`<br>`GET /v1/ops/services/context` | `POST /v1/data/instances/register`<br>`POST /v1/data/instances/heartbeat`<br>`GET /v1/data/instances`<br>`GET /v1/data/services`<br>`GET /v1/data/cluster/nodes` |
| **2. 8 格式动态配置与开关** | `yaml/properties/json/xml/toml/ini/html/text` + CodeMirror 6 + 灰度/Diff/监听矩阵 + OpenFeature | `/v1/ops/configs/**`<br>`/v1/ops/hub/configs/lint`<br>`/v1/ops/hub/configs/cross-diff`<br>`/v1/ops/hub/flags/**` | `GET /v1/data/configs`<br>`POST /v1/data/configs/publish`<br>`POST /v1/data/configs/check`<br>`POST /v1/data/flags/evaluate`<br>`POST /v1/data/flags/evaluate-all` |
| **3. 前端微应用与 AI/MCP 资产** | 微前端探活与灰度 Manifest；AI/MCP/A2A 注册、协议探活与能力发现 | `/v1/ops/frontend/**`<br>`/v1/ops/hub/ai-assets/**` | `GET /v1/data/frontend/manifest`<br>`POST /v1/data/frontend/register`<br>`GET /v1/data/ai/discover`<br>`POST /v1/data/ai/register` |
| **4. 轻量泳道与流量路由** | Header/泳道/权重路由策略，内嵌至服务上下文抽屉 | `/v1/ops/hub/traffic-policies` | `GET /v1/data/traffic/policies` |
| **5. 实时调用拓扑与爆炸半径** | 依赖声明 + 实测调用链边采集，BFS 变更前爆炸半径推演 | `/v1/ops/hub/topology`<br>`/v1/ops/hub/topology/blast-radius`<br>`/v1/ops/hub/topology/trace-edges` | `POST /v1/data/telemetry/edges` |
| **6. 命名空间、RBAC 与审计** | 抗量子 `pqc-v1` 隧道、RBAC 用户、集成免密 SSO、快搜与审计 | `/v1/ops/auth/**`<br>`/v1/ops/users/**`<br>`/v1/ops/integrations/**`<br>`/v1/ops/audit`<br>`/v1/ops/hub/search` | - |

## gRPC 双向流帧协议

- **Method**：`/dwl.registry.v1.RegistryStreamService/Connect`（UTF-8 JSON 帧）
- **Metadata**：`x-registry-token: <YOUR_TOKEN>`
- **上行帧**：`REGISTER` / `HEARTBEAT` / `DEREGISTER` / `SUBSCRIBE` / `CONFIG_WATCH`
- **下行帧**：`PUSH_SERVICE` / `PUSH_CONFIG` / `ACK`

## 历史 v2.0 升级到 v2.1 数据库清理

若从旧版 v2.0 升级，在确认历史实验表均为 0 行后，可执行幂等清理脚本 `sql/013_slim_cleanup.sql`。
