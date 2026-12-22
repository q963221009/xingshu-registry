<div align="center">

# XingShu Registry (星枢)

**High-Concurrency gRPC Service Registry, Post-Quantum Encrypted Config Center & Micro-Frontend Governance Platform**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-21%2B%20%7C%20JDK%2025%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![gRPC](https://img.shields.io/badge/gRPC-HTTP%2F2%20Bidi%20Stream-244c5a.svg)](https://grpc.io/)
[![Post-Quantum](https://img.shields.io/badge/NIST%20PQC-ML--KEM--768%20%2B%20ML--DSA--65-6f42c1.svg)](docs/05-security-and-strict-pqc.md)

[简体中文](README.md) · [Documentation](docs/) · [Security Policy](SECURITY.md)

</div>

---

## Overview

**XingShu Registry** is a standalone, zero-business-dependency infrastructure platform designed for **1,000–10,000+ microservice instances** and **multi-surface frontend applications** (micro-frontends, web portals, H5, mini-programs).

### Key Features

- **10,000+ Instance Lock-Free Memory Engine**: Microsecond lock-free read snapshots, pre-serialized zero-copy broadcasts, `180ms` push coalescing against rolling-update storms, and `30%` fail-open empty-push protection.
- **Native gRPC HTTP/2 Bidirectional Streaming (`:9009`)**: Instant deregistration on disconnect, on-demand service subscription, and ~120B config change push signals.
- **End-to-End NIST Post-Quantum Security**:
  - Control-plane transport tunnel powered by **NIST FIPS 203 `ML-KEM-768`** + **NIST FIPS 204 `ML-DSA-65`** + `HKDF-SHA3-256` + `AES-256-GCM` with per-request 12B nonce anti-replay (`STRICT_PQC_ONLY` rejects plaintext with HTTP `426`).
  - Encrypted-at-rest configuration storage using `enc:pqc1:` hybrid quantum-resistant envelopes bound to `(namespace, group, dataId)` AAD.
- **Stateless Dynamic HA Cluster (No Raft Overhead)**: Adaptive `AUTO / STANDALONE / CLUSTER` modes, dedicated heartbeat thread (`5s / 45s TTL`), Redis Stream owner-verified anti-split-brain sync, and `20s` anti-entropy reconciliation.
- **Unified Frontend & Micro-Frontend Registry**: First-class governance for qiankun micro-apps, standalone web portals, and H5 apps with virtual-thread health probes (with SSRF protection), canary tenant manifests, and upstream microservice topology linking.
- **Spring Boot 4 & Spring Cloud 2025 Starter (`dwl-registry-starter`)**: Drop-in `DiscoveryClient`, `ReactiveDiscoveryClient`, `ConfigDataLoader`, and local atomic disk snapshot failover.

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
