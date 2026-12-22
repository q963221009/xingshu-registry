# 01 · 产品定位与全景架构

## 1. 产品定位与独立边界

**星枢（XingShu Registry）** 是面向 **1,000 ~ 10,000+ 在线微服务实例** 与 **多形态前端应用** 打造的独立、高并发、后量子安全服务注册与配置中心。系统采用**完全解耦的独立工程边界**：

- **零外部业务依赖**：服务端 `server/`（`dwl-registry`）与客户端 SDK `starter/`（`dwl-registry-starter`）不依赖任何外部业务框架或认证中心，可随任意 Spring Boot 4 / Java 21+ 微服务体系或独立基础设施单独部署；
- **前后端一体化纳管**：同时纳管后端微服务实例（gRPC 双向流实时注册发现）与前端应用（qiankun 微前端子应用、独立 Web、H5、小程序动态 Manifest 与主动健康探活）；
- **NIST 后量子安全基线**：内置 NIST FIPS 203 `ML-KEM-768` + NIST FIPS 204 `ML-DSA-65` + `AES-256-GCM` 控制面双向密文隧道、严格抗量子单轨（`STRICT_PQC_ONLY`）、独立 RBAC 用户体系与 WAF 护盾；
- **不写死节点数**：集群内按实际在线节点自动发现（1 / 3 / 5 / N 节点自适应），集群外支持单节点（零 Redis）与多节点独立部署。

## 2. 全景架构图

```mermaid
flowchart TB
    subgraph Public["独立公网控制台入口"]
        ING["Ingress / 反向代理\nhttps://registry.example.com"]
        FE["console (Vue 3.5 + @noble/post-quantum)\n全站 ML-KEM-768/ML-DSA-65 密文隧道\nNginx 仅放行 /v1/ops/ · 强阻断 /v1/data/ 403"]
    end

    subgraph Core["XingShu Registry 动态多节点集群（1/3/N 节点自适应）"]
        PQC["RegistryPqcTransportFilter (HIGHEST_PRECEDENCE)\nSTRICT_PQC_ONLY 426 硬拒绝明文 + Nonce 防重放"]
        AUTH["RegistryAuthWebFilter\nWAF 护盾 + RBAC + 首登强改密 40301 + 令牌吊销"]
        GRPC["RegistryGrpcServer :9009\nHTTP/2 双向长连接 + x-registry-token"]
        INST["RegistryInstanceStore\n无锁快照 + 180ms 合并 + 30% 推空保护"]
        CFG["RegistryConfigStore\nCaffeine L1 + enc:pqc1: 加密落库 + 版本回滚"]
        FE_ENG["RegistryFrontendStore\n虚拟线程并发探活 + 灰度 Manifest + 上下游联动"]
        SYNC["RegistryClusterSync\n独立守护心跳 + Redis Stream 属主校验 + 20s 反熵对账"]
    end

    subgraph Clients["微服务与前端集群"]
        SDK["dwl-registry-starter\nDiscoveryClient + ConfigDataLoader\n自动拉取 /v1/data/cluster/nodes 容灾"]
        MAIN["主壳微前端 / API 网关\n动态拉取微前端灰度 Manifest"]
    end

    subgraph Storage["持久化与同步底座"]
        REDIS["Redis（多节点模式必需 / 单节点可选）\n分片 Hash + Stream + 节点心跳 + PQC 会话"]
        PG["PostgreSQL (dwl_registry Schema)\n配置/历史/用户/审计/前端/集成应用（无库可降级内存）"]
    end

    ING --> FE -->|"/v1/ops/** (pqc-v1)"| PQC --> AUTH
    AUTH --> INST & CFG & FE_ENG
    SDK <-->|"gRPC HTTP/2 :9009"| GRPC --> INST
    SDK -->|"HTTP :9008 /v1/data/**"| INST & CFG & SYNC
    MAIN -->|"/v1/data/frontend/manifest"| FE_ENG
    INST & CFG & SYNC <--> REDIS
    CFG & FE_ENG & AUTH <--> PG
```

## 3. 核心模块与端口矩阵

| 模块路径 | 技术栈 | 监听端口 / 入口 | 职责 |
| :--- | :--- | :--- | :--- |
| `server/` (`dwl-registry`) | Spring Boot 4.1.3 WebFlux + `grpc-netty-shaded` + Temurin JDK 25 | HTTP `9008` + gRPC `9009` | 独立注册/配置/前端/安全中心核心服务 |
| `starter/` (`dwl-registry-starter`) | Spring Cloud Commons + `grpc-netty-shaded` + Jackson 3 | 客户端内嵌 | 微服务接入 SDK（服务发现 + 配置加载 + 本地磁盘容灾） |
| `console/` | Vue 3.5 + TS 5.9 + Vite 8.4 + Element Plus + `@noble/post-quantum` | HTTP `80`（默认映射 `9088`） | 独立管理控制台（5 大板块：总览/后端/前端/配置/用户与安全） |
| `sql/` | PostgreSQL DDL | `dwl_registry` Schema | 命名空间、配置、历史、用户、审计、前端应用、集成应用 7 张幂等表 |
| `deploy/kubernetes/` | Kubernetes + PDB + Headless | `xingshu` 命名空间 | 3 节点 HA 生产清单与独立 Ingress |
| `deploy/docker-compose/` | Docker Compose | 全栈 / 单节点 / 集群 | 一键本地体验与非 K8s 裸机多节点部署模板 |
