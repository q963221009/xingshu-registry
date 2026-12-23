<div align="center">

# XingShu Registry v2.1 (星枢)

**Lightweight Quantum-Safe Cloud-Native & AI Control Plane Hub (Services · Micro-Frontends · AI MCP/A2A · 8-Format Post-Quantum Configs · OpenFeature · Lane Routing & Live Trace Topology)**

[![Maven Central](https://img.shields.io/maven-central/v/cn.duowanglian/xingshu-registry-spring-boot-starter?label=Maven%20Central&color=2b45c5)](https://central.sonatype.com/artifact/cn.duowanglian/xingshu-registry-spring-boot-starter)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Version](https://img.shields.io/badge/Release-v2.1.1-0f766e.svg)](CHANGELOG.md)
[![Java](https://img.shields.io/badge/Java-21%2B%20%7C%20JDK%2025%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![gRPC](https://img.shields.io/badge/gRPC-HTTP%2F2%20Bidi%20Stream-244c5a.svg)](https://grpc.io/)
[![Post-Quantum](https://img.shields.io/badge/NIST%20PQC-ML--KEM--768%20%2B%20ML--DSA--65-6f42c1.svg)](docs/05-security-and-strict-pqc.md)

[简体中文](README.md) · **[Integration Manual (ZH)](docs/10-integration-manual.md)** · [Java SDK Guide](docs/07-java-sdk-guide.md) · [Documentation](docs/) · [Security Policy](SECURITY.md)

</div>

---

## Overview

**XingShu Registry v2.1** is a streamlined, zero-business-dependency **Quantum-Safe Cloud-Native & AI Control Plane Hub** focused on the 6 essential production planes:

1. **Service Registry & Discovery**: gRPC HTTP/2 bidi streaming, `180ms` push coalescing, `30%` fail-open empty-push protection, dynamic cluster node discovery, and unified service context drawer.
2. **8-Format Dynamic Config Center & OpenFeature Flags**: Native support for `yaml`, `properties`, `json`, `xml` (XXE-hardened), `toml`, `ini`, `html`, and `text`; **CodeMirror 6** syntax editor with jump-to-line lint validation; `enc:pqc1:` post-quantum encrypted storage, dual-track gray releases, LCS diff/rollback, watcher MD5 consistency matrix, and OpenFeature flags.
3. **Micro-Frontends & AI/MCP Assets**: Active probing, tenant canary manifests, and MCP/A2A tool discovery.
4. **Lane Routing & Traffic Policies**: Header/lane/weight routing with automatic `X-Xingshu-Lane` propagation via Servlet filter & OpenFeign interceptor.
5. **Live Trace Topology & Blast Radius**: Declared dependencies + observed runtime trace edges with animated flow graph and BFS blast-radius analysis.
6. **Namespaces, RBAC & Audit**: Multi-namespace isolation, PBKDF2 RBAC, federated SSO, WAF shield, and `STRICT_PQC_ONLY` (`ML-KEM-768` + `ML-DSA-65` + `AES-256-GCM`) tunnel.

## Maven Central SDK (Published)

`cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.1` is live on **Maven Central**:

```xml
<dependency>
    <groupId>cn.duowanglian</groupId>
    <artifactId>xingshu-registry-spring-boot-starter</artifactId>
    <version>1.1.1</version>
</dependency>
```

```kotlin
implementation("cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.1")
```

## Quick Start (Docker Compose)

```bash
cd deploy/docker-compose
cp .env.example .env
# Edit .env with your own admin password & >=32-byte master secret
docker compose up -d --build
```

- **Console UI**: `http://localhost:9088` (default user: `dwladmin`)
- **HTTP Health**: `http://localhost:9008/actuator/health`
- **gRPC Endpoint**: `localhost:9009`

## Build & Test from Source

Requirements: **JDK 21+**, **Maven 3.9+**, **Node.js 22+**.

```bash
mvn -B clean test package -DskipTests=false
cd console && npm ci && npm run build
```

## License

Released under the [MIT License](LICENSE). The standalone `starter/` Maven Central artifact is licensed under Apache License 2.0.
