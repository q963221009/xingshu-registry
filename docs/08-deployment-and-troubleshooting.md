# 08 · 独立部署运维手册与故障排查

## 1. Docker Compose 一键部署（推荐快速体验与非 K8s 环境）

1. **全栈一体启动（PostgreSQL 17 + Redis 7 + Server + Console）**：
   ```bash
   cd deploy/docker-compose
   cp .env.example .env
   # 编辑 .env 填入强密码、32B+ 主密钥与数据面令牌
   docker compose up -d --build
   ```
   控制台地址：`http://localhost:9088`。
2. **单节点轻量模式（零 Redis 依赖）**：
   使用 `deploy/docker-compose/docker-compose.standalone.yml`，设置 `DWL_REGISTRY_CLUSTER_MODE=STANDALONE`、`DWL_REGISTRY_CLUSTER_SYNC=false`，不配 PG 时亦可纯内存运行。
3. **集群外 3 节点高可用模式**：
   使用 `deploy/docker-compose/docker-compose.cluster.yml`，设置 `DWL_REGISTRY_CLUSTER_MODE=CLUSTER`，共享同一 PostgreSQL 与 Redis，所有节点注入完全一致的 `DWL_REGISTRY_ADMIN_SECRET`，并通过 `DWL_REGISTRY_ADVERTISE_HOST` 广播各宿主机可达地址。

## 2. Kubernetes 独立高可用集群部署（生产标准）

全部生产清单位于 `deploy/kubernetes/`：

1. **前置创建独立 Secret**：
   复制 `deploy/kubernetes/xingshu-registry-secret.example.yaml`，替换全部占位符后执行 `kubectl apply`。
2. **部署 3 节点核心集群、PDB、Headless Service 与 2 副本控制台**：
   ```bash
   kubectl apply -f deploy/kubernetes/xingshu-registry.yaml -f deploy/kubernetes/xingshu-registry-ingress.yaml
   kubectl -n xingshu rollout status deployment/dwl-registry deployment/dwl-registry-console
   ```
   - 独立公网入口：`https://registry.example.com`（按需修改 Ingress `host` 与 `secretName`）；
   - Nginx 层强制阻断 `/v1/data/**` 与 `/v1/integration/**` 返回 `403`，仅转发 `/v1/ops/**` 至 `dwl-registry:9008`。

## 3. 核心环境变量清单

| 环境变量 | 说明 |
| :--- | :--- |
| `DWL_REGISTRY_CLUSTER_MODE` | `AUTO`（默认自动识别）/ `STANDALONE`（强制单节点）/ `CLUSTER`（多节点集群） |
| `DWL_REGISTRY_PQC_MODE` | `STRICT_PQC_ONLY`（生产严格抗量子单轨，426 拒明文）/ `DUAL_TRACK`（双轨兼容） |
| `DWL_REGISTRY_NODE_ID` | 节点标识；留空自动按 `<HOSTNAME>-<grpcPort>` 防撞车生成 |
| `DWL_REGISTRY_ADVERTISE_HOST` | 对外广播 IP/域名（K8s 默认取 `POD_IP`，集群外显式指定宿主机可达地址） |
| `DWL_REGISTRY_CLIENT_TOKEN` | 内网数据面 HTTP `X-Registry-Token` 与 gRPC `x-registry-token` 共享令牌 |
| `DWL_REGISTRY_ADMIN_SECRET` | 全集群一致的 32B+ 主密钥（派生 ML-KEM-768/ML-DSA-65 与 HMAC 令牌密钥） |
| `DWL_REGISTRY_ADMIN_USER` / `DWL_REGISTRY_ADMIN_PASSWORD` | 初始超级管理员账号与密码 |

## 4. 生产踩坑与故障排查速查

| 现象 / 错误 | 根因 | 解决方案 |
| :--- | :--- | :--- |
| 启动报 `Failed to bind dwl.registry.port: "tcp://10.96.x.x:9008"` | K8s 自动为同名 Service `dwl-registry` 注入环境变量 `DWL_REGISTRY_PORT` | SDK 已统一改用 `instanceIp` / `instancePort`，严禁在配置前缀下命名 `port` / `servicePort` |
| `ServerImplBuilder.buildClientTransportServers AbstractMethodError` | 手动锁死低版本 `grpc-netty-shaded` 与 Spring Boot 4 BOM 托管的 `grpc-core` 冲突 | POM 中省略 `io.grpc:*` 的 `<version>`，完全跟随 Spring Boot 4 BOM |
| `POST /v1/ops/**` 返回 `HTTP 426 (code=42601)` | 处于 `STRICT_PQC_ONLY` 严格抗量子单轨模式，拒绝非 `pqc-v1` 明文请求 | 浏览器走控制台自动握手隧道；临时命令行排障可将 `DWL_REGISTRY_PQC_MODE` 切为 `DUAL_TRACK` |
| 控制面首次登录后接口全返 `403 (code=40301)` | 该账号 `pwd_reset_required=TRUE` 触发首登强改密守卫 | 调用 `POST /v1/ops/auth/change-password`（或在控制台弹窗完成改密）即可解除 |
| `ClassNotFoundException: io.grpc.netty.NettyChannelBuilder`（仅网关） | Spring Cloud Gateway 5.0 检测到 `io.grpc.Channel` 后反射 unshaded `NettyChannelBuilder` | 仅在网关服务 `pom.xml` 引入 `io.grpc:grpc-netty`（不写版本跟随 BOM） |
| 多节点强杀单节点后某服务实例数短时减少 | 旧属主优雅关闭的延迟 `INST_REMOVE` 晚于新属主 `INST_UPSERT` 抵达 | 已通过 `register()` 属主变更必广播 + `deregisterByKeyIfOwner()` 双重属主校验根治 |
