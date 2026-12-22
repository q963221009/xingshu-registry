<div align="center">

# 星枢 · XingShu Registry v2.0

**新一代后量子云原生与 AI 控制面枢纽（微服务 · 微前端 · AI MCP/A2A · 抗量子配置 · OpenFeature · Envoy xDS v3 · PQC-SPIFFE CA）**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Version](https://img.shields.io/badge/Release-v2.0.0-2b45c5.svg)](CHANGELOG.md)
[![Java](https://img.shields.io/badge/Java-21%2B%20%7C%20JDK%2025%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![gRPC](https://img.shields.io/badge/gRPC-HTTP%2F2%20Bidi%20Stream-244c5a.svg)](https://grpc.io/)
[![Post-Quantum](https://img.shields.io/badge/NIST%20PQC-ML--KEM--768%20%2B%20ML--DSA--65-6f42c1.svg)](docs/05-security-and-strict-pqc.md)
[![MCP & xDS](https://img.shields.io/badge/Control%20Plane-MCP%20%2B%20A2A%20%2B%20Envoy%20xDS%20v3-0f766e.svg)](docs/09-nextgen-hub-v2.md)
[![Vue 3](https://img.shields.io/badge/Console-Vue%203.5%20%2B%20Vite%208-42b883.svg)](console/)

[English](README.en.md) · [v2.0 新一代枢纽指南](docs/09-nextgen-hub-v2.md) · [全景架构](docs/01-architecture.md) · [快速开始](#-快速开始) · [SDK 接入](docs/07-java-sdk-guide.md) · [安全架构](docs/05-security-and-strict-pqc.md) · [部署运维](docs/08-deployment-and-troubleshooting.md)

</div>

---

## ✨ 为什么选择星枢（XingShu Registry v2.0）？

传统注册配置中心（Nacos / Consul / Apollo）停留在「后端微服务 + 静态配置」时代。而在 AI Agent、微前端多端协同与后量子安全并行的今天，企业真正需要的是一个**四维合一、自带治理与零信任身份的新一代控制面枢纽**。

**星枢 v2.0（XingShu Registry）** 基于 **Spring Boot 4 WebFlux + 原生 gRPC HTTP/2 双向流 + NIST 后量子密码学（ML-KEM-768 / ML-DSA-65）** 从零构建，零外部业务耦合：

| 核心维度 | 能力亮点 |
| :--- | :--- |
| **四维统一资产注册平面** | 后端微服务（万级无锁内存引擎 + 180ms 合并 + 30% 推空保护）+ 前端微应用/H5/小程序 + **AI MCP Server / A2A Agent / 大模型端点池**（真实 MCP `tools/list` & A2A `agent-card.json` 协议探活）+ 抗量子配置 |
| **配置灰度双轨 + 真·热更新** | 支持 IP / 泳道 / 百分比双轨灰度配置、一键转全量、监听客户端实时 **MD5 一致性漂移矩阵**；Starter SDK 原生驱动 Spring `@RefreshScope`（`EnvironmentChangeEvent`）与 `@RegistryConfigListener` |
| **CNCF OpenFeature 特性开关** | 内置多变体特性开关（Boolean / String / Number / JSON）、有序条件规则与确定性 **SHA-256 百分比放量分桶**，代码发布与业务放量彻底解耦 |
| **实时流量治理 & Envoy xDS v3** | 统一发布泳道染色、限流、熔断与混沌故障注入策略，并一键实时编译为标准 **Envoy xDS v3（CDS / EDS / RDS）** 控制面快照 |
| **全域四维拓扑 · 爆炸半径 · 时间机器** | 自动构建「前端 ⇄ AI/MCP ⇄ 微服务 ⇄ 配置/开关/策略」实时依赖图，变更前 BFS 穿透推演**爆炸半径与风险评级**；不可变控制面时间机器支持 **CloudEvents 1.0** 导出 |
| **端到端 NIST PQC + PQC-SPIFFE CA** | 控制面 **ML-KEM-768 + ML-DSA-65 + AES-256-GCM** 严格单轨加密隧道（426 拒明文）；内置 **PQC-SPIFFE CA** 为微服务/Agent 签发 `ML-DSA-65` 短期工作负载身份（`XSPQC1.*`）并支持全集群毫秒吊销 |
| **AI 原生自托管 MCP Server** | 自身暴露标准 JSON-RPC 2.0 MCP Server（`/v1/ops/mcp` & `/v1/data/mcp`）7 大安全工具，Claude / Cursor / OpenCode 与企业 SRE 智能体可直连查询拓扑、推演爆炸半径与回放时间机器 |
| **无 Raft 负担的动态多节点 HA** | `AUTO / STANDALONE / CLUSTER` 自适应；独立守护心跳线程 + Redis Stream 属主双重校验防脑裂 + 20s 反熵自愈对账；提供 Docker Compose、K8s 清单、**Helm Chart** 与 **Grafana 监控大盘** |

---

## 🏗 全景架构

```mermaid
flowchart TB
    subgraph Public["独立管理控制台入口"]
        ING["Ingress / Nginx\n仅放行 /v1/ops/** · 强阻断 /v1/data/** (403)"]
        FE["console (Vue 3.5 + @noble/post-quantum)\nML-KEM-768 / ML-DSA-65 双向密文隧道"]
    end

    subgraph Core["XingShu Registry 动态多节点集群（1 / 3 / N 节点自适应）"]
        PQC["RegistryPqcTransportFilter\nSTRICT_PQC_ONLY 426 拒明文 + Nonce 防重放"]
        AUTH["RegistryAuthWebFilter\nWAF 护盾 + RBAC + 首登强改密 + 令牌吊销"]
        GRPC["RegistryGrpcServer :9009\nHTTP/2 双向流 + x-registry-token"]
        INST["RegistryInstanceStore\n无锁快照 + 180ms 合并 + 30% 推空保护"]
        CFG["RegistryConfigStore\nCaffeine L1 + enc:pqc1: 加密落库 + LCS Diff 回滚"]
        FE_ENG["RegistryFrontendStore\n虚拟线程并发探活 + 灰度 Manifest + 上下游联动"]
        SYNC["RegistryClusterSync\n独立守护心跳 + Redis Stream 双重属主校验 + 20s 反熵对账"]
    end

    subgraph Clients["接入侧（微服务 + 微前端）"]
        SDK["dwl-registry-starter\nDiscoveryClient + ConfigDataLoader + 本地磁盘容灾"]
        MICRO["前端宿主 / 网关\n/v1/data/frontend/manifest 动态灰度路由"]
    end

    subgraph Storage["持久化与同步底座"]
        REDIS["Redis（多节点必需 / 单节点可选）\n分片 Hash + Stream + 节点心跳 + PQC 会话"]
        PG["PostgreSQL (dwl_registry Schema)\n配置/历史/用户/审计/前端/集成应用（无库可内存降级）"]
    end

    ING --> FE -->|"/v1/ops/** (pqc-v1)"| PQC --> AUTH
    AUTH --> INST & CFG & FE_ENG
    SDK <-->|"gRPC HTTP/2 :9009"| GRPC --> INST
    SDK -->|"HTTP :9008 /v1/data/**"| INST & CFG & SYNC
    MICRO --> FE_ENG
    INST & CFG & SYNC <--> REDIS
    CFG & FE_ENG & AUTH <--> PG
```

---

## 📁 仓库结构

```text
xingshu-registry/
├── pom.xml                       # 独立 Maven 多模块父工程（Spring Boot 4.1.3 / Java 21+）
├── server/                       # 核心注册、配置、前端治理与后量子安全服务（HTTP :9008 / gRPC :9009）
├── starter/                      # Spring Boot 4 / Spring Cloud 2025 客户端 Starter SDK
├── console/                      # Vue 3.5 + Vite 8 + @noble/post-quantum 独立管理控制台
├── sql/                          # PostgreSQL 幂等 DDL 脚本（启动亦可自动初始化）
├── deploy/
│   ├── docker-compose/           # 一键全栈 / 单节点 / 3节点集群 Docker Compose 模板
│   ├── helm/xingshu-registry/    # 生产级 Helm Chart（3 节点 HA + PDB + Prometheus 注解）
│   ├── observability/            # Grafana 监控大盘 JSON
│   └── kubernetes/               # 3节点 HA + PDB + Headless + Ingress 生产 K8s 清单
└── docs/                         # 完整 9 篇架构设计、协议、安全、SDK、v2.0 枢纽与运维手册
```

---

## 🚀 快速开始

### 方式一：Docker Compose 一键全栈启动（推荐，1 分钟体验）

启动包含 **PostgreSQL 17 + Redis 7 + XingShu Server + XingShu Console** 的完整本地环境：

```bash
cd deploy/docker-compose
cp .env.example .env
# 按需修改 .env 中的管理员密码与 32 字节以上主密钥
docker compose up -d --build
```

启动完成后：
- **管理控制台**：打开 `http://localhost:9088`（默认账号 `dwladmin`，密码见 `.env` 中 `DWL_REGISTRY_ADMIN_PASSWORD`）
- **后端 HTTP / 健康检查**：`http://localhost:9008/actuator/health`
- **gRPC 双向流端口**：`localhost:9009`

> 只需体验轻量纯内存单节点（零 PostgreSQL / 零 Redis）？使用 `docker compose -f docker-compose.standalone.yml up -d --build`。

### 方式二：源码本地编译与单测

环境要求：**JDK 21+**（推荐 Temurin JDK 25 LTS）、**Maven 3.9+**、**Node.js 20+**。

```bash
# 1. 编译并运行全部后端与 SDK 单元测试（含 10,000 实例并发、真 gRPC 双向流、抗脑裂与后量子隧道测试）
mvn test

# 2. 打包服务端可执行 Fat JAR 与 SDK
mvn clean package -DskipTests

# 3. 本地启动前端控制台开发服
cd console
npm ci
npm run dev
```

---

## 🔌 Spring Boot 微服务接入（`dwl-registry-starter`）

### 1. 引入依赖

```xml
<dependency>
    <groupId>com.dwl</groupId>
    <artifactId>dwl-registry-starter</artifactId>
    <version>1.0.0</version>
</dependency>
```

### 2. 配置 `application.yml`

```yaml
spring:
  application:
    name: order-service
  profiles:
    active: prod
  config:
    import:
      - optional:dwl-registry:common-${spring.profiles.active}.yml
      - optional:dwl-registry:${spring.application.name}-${spring.profiles.active}.yml

dwl:
  registry:
    enabled: true
    server-http-addr: http://localhost:9008   # 多节点支持逗号分隔
    grpc-host: localhost
    grpc-port: 9009
    auto-discover-nodes: true
    token: ${DWL_REGISTRY_CLIENT_TOKEN}
    namespace-id: prod
    group-name: DEFAULT_GROUP
```

完成以上配置后，服务即自动拥有：
- `DiscoveryClient` / `ReactiveDiscoveryClient`（无缝对接 OpenFeign / Spring Cloud LoadBalancer / Gateway `lb://`）
- `spring.config.import` 远程配置拉取 + 毫秒级 gRPC 变更推送 + 60s MD5 兜底对账
- `${user.home}/.dwl-registry-cache` 本地磁盘原子快照容灾

更多编程式配置监听、发布与微前端 Manifest API 请参阅 [客户端 SDK 接入指南](docs/07-java-sdk-guide.md)。

---

## ⚡ 性能与可靠性基准

- **万级实例并发基准**（`RegistryHighConcurrencyAndConfigTest`）：8 线程并发注册 **10,000 实例（50 个服务）** + 1,000 次无锁快照读取 + `180ms` 窗口合并推送 + 推空保护验证，全流程耗时 **`< 1.3 秒`**；
- **极低资源占用**：开启 JDK 25 Compact Object Headers（`-XX:+UseCompactObjectHeaders`）后，稳态单节点仅占用 `~140 MB` JVM 堆与极低 CPU；
- **混沌故障自愈**：3 节点高可用集群下强杀承载多条活跃 gRPC 流的属主节点，客户端 1 秒内自动切流重连至存活节点，属主双重校验彻底消除延迟摘流竞态，全集群实例零丢失。

---

## 📚 完整文档导航

| 文档 | 核心内容 |
| :--- | :--- |
| [01 · 产品定位与全景架构](docs/01-architecture.md) | 独立边界、系统全景图与模块端口矩阵 |
| [02 · 万级并发内存引擎与 gRPC 双向流协议](docs/02-memory-engine-and-grpc.md) | 无锁快照、零拷贝广播、推送合并、推空保护与 gRPC 帧协议 |
| [03 · 动态多节点高可用集群与容灾机制](docs/03-ha-cluster-and-failover.md) | AUTO/STANDALONE/CLUSTER、独立心跳、反熵对账与防脑裂机制 |
| [04 · 配置中心与抗量子加密存储](docs/04-config-center-and-pqc-storage.md) | `enc:pqc1:` 混合加密信封、版本回滚、LCS Diff 与批量克隆 |
| [05 · 安全架构与严格抗量子单轨模式](docs/05-security-and-strict-pqc.md) | ML-KEM-768 + ML-DSA-65 隧道、STRICT_PQC_ONLY、RBAC、WAF 与联邦 SSO |
| [06 · 前端微应用与多端统一纳管](docs/06-frontend-app-registry.md) | qiankun/Web/H5/小程序注册、并发探活、SSRF 守卫与灰度 Manifest |
| [07 · 客户端 SDK 接入指南](docs/07-java-sdk-guide.md) | `dwl-registry-starter` 配置模板、编程式监听与 Gateway 适配 |
| [08 · 独立部署运维手册与故障排查](docs/08-deployment-and-troubleshooting.md) | Docker Compose / K8s 部署、环境变量清单与常见排障速查 |

---

## 🤝 参与贡献与开源协议

- 欢迎提交 Issue 与 Pull Request，请先阅读 [贡献指南](CONTRIBUTING.md) 与 [安全策略](SECURITY.md)。
- 本项目基于 **[MIT License](LICENSE)** 开源，可自由用于个人与商业项目。
