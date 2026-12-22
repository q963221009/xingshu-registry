<div align="center">

# XingShu Registry v2.0 (星枢)

**Next-Generation Quantum-Safe Cloud-Native & AI Control Plane Hub (Services · Micro-Frontends · AI MCP/A2A · Post-Quantum Config · OpenFeature · Envoy xDS v3 · PQC-SPIFFE CA)**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Version](https://img.shields.io/badge/Release-v2.0.0-2b45c5.svg)](CHANGELOG.md)
[![Java](https://img.shields.io/badge/Java-21%2B%20%7C%20JDK%2025%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![gRPC](https://img.shields.io/badge/gRPC-HTTP%2F2%20Bidi%20Stream-244c5a.svg)](https://grpc.io/)
[![Post-Quantum](https://img.shields.io/badge/NIST%20PQC-ML--KEM--768%20%2B%20ML--DSA--65-6f42c1.svg)](docs/05-security-and-strict-pqc.md)
[![MCP & xDS](https://img.shields.io/badge/Control%20Plane-MCP%20%2B%20A2A%20%2B%20Envoy%20xDS%20v3-0f766e.svg)](docs/09-nextgen-hub-v2.md)

[简体中文](README.md) · [v2.0 Architecture Guide](docs/09-nextgen-hub-v2.md) · [Documentation](docs/) · [Security Policy](SECURITY.md)

</div>

---

## Overview

**XingShu Registry v2.0** evolves beyond traditional service registries into a **standalone, zero-business-dependency Quantum-Safe Cloud-Native & AI Control Plane Hub** built for microservices, micro-frontends, and AI agent networks.

### Key Capabilities

- **Quad-Plane Asset Registry**: Unified governance for **10,000+ microservice instances** (lock-free snapshots, `180ms` push coalescing, `30%` fail-open protection), **Micro-Frontends / Web / H5**, **AI MCP Servers / A2A Agents / Model Endpoints** (real MCP JSON-RPC `tools/list` & A2A `agent-card.json` probing with SSRF guard), and **Post-Quantum Encrypted Configs**.
- **Config Dual-Track Gray Release & Spring `@RefreshScope` Hot Reload**: IP / Lane / Percentage canary configs, one-click promotion, live per-watcher MD5 drift matrix, plus native Spring Boot 4 `EnvironmentChangeEvent` hot-reloading and `@RegistryConfigListener`.
- **CNCF OpenFeature Feature Flags & Real-Time Envoy xDS v3**: Multi-variant conditional flags with deterministic `SHA-256` bucketing; traffic policies (`ROUTE / RATE_LIMIT / CIRCUIT_BREAKER / FAULT_INJECTION`) live-compiled to standard **Envoy xDS v3 (`CDS/EDS/RDS`)** snapshots.
- **4-Plane Topology, Blast Radius Simulation & Time-Machine**: Interactive cross-plane dependency graph with pre-change BFS blast-radius scoring, immutable event sourcing timeline, and **CloudEvents 1.0** export.
- **End-to-End NIST Post-Quantum Security + PQC-SPIFFE CA**: `ML-KEM-768` + `ML-DSA-65` + `AES-256-GCM` control-plane tunnel (`STRICT_PQC_ONLY`), `enc:pqc1:` config storage, and built-in **ML-DSA-65 SPIFFE Workload CA** (`XSPQC1.*`) with cluster-wide millisecond revocation.
- **AI-Native Self-Hosted MCP Server**: Exposes 7 standard JSON-RPC 2.0 MCP tools on `/v1/ops/mcp` & `/v1/data/mcp` so Claude, Cursor, OpenCode, or SRE agents can safely inspect cluster state and run blast-radius simulations.
- **Cloud-Native Packaging**: Includes Docker Compose templates, Kubernetes 3-node HA manifests, **Helm Chart** (`deploy/helm/xingshu-registry/`), **Grafana Dashboard**, and multi-arch GHCR Release workflow.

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

Requirements: **JDK 21+**, **Maven 3.9+**, **Node.js 20+**.

```bash
# Run all server & SDK tests (10k concurrency, gRPC bidi stream, anti-split-brain, PQC tunnel)
mvn test

# Build executable server JAR & starter SDK
mvn clean package -DskipTests

# Build console UI
cd console && npm ci && npm run build
```

## License

Released under the [MIT License](LICENSE).
