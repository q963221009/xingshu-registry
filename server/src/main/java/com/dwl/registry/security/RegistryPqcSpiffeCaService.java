package com.dwl.registry.security;

import com.dwl.registry.core.RegistryTimelineStore;
import com.dwl.registry.model.HubModels.WorkloadSvid;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 星枢 v2.0 轻量级后量子工作负载身份颁发机构（PQC-SPIFFE CA）：
 * <ul>
 *   <li>为接入的微服务、网关、AI 智能体或 MCP Server 签发短生命周期（默认 3600s）SPIFFE 身份凭证
 *       （如 {@code spiffe://xingshu.local/ns/prod/service/order-service} 或 {@code .../agent/sre-commander}）；</li>
 *   <li>使用全集群一致的 <b>NIST FIPS 204 ML-DSA-65</b> 后量子数字签名算法签章（格式 {@code XSPQC1.<payloadB64Url>.<sigB64Url>}）；</li>
 *   <li>支持跨集群 Redis 毫秒级吊销黑名单与零信任工作负载互验，消灭静态长效密钥风险。</li>
 * </ul>
 */
@Service
public class RegistryPqcSpiffeCaService {

    private static final String TOKEN_PREFIX = "XSPQC1.";
    private static final String REVOKE_PREFIX = "dwl:reg:svid:revoked:";
    private static final String DEFAULT_TRUST_DOMAIN = "xingshu.local";

    private final RegistryPqcTransportService pqcTransport;
    private final StringRedisTemplate redis;
    private final RegistryTimelineStore timelineStore;
    private final ObjectMapper mapper;

    private final Cache<String, Boolean> localRevoked = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(24))
            .maximumSize(50_000)
            .build();
    private final AtomicLong issuedCount = new AtomicLong(0L);
    private final AtomicLong verifiedCount = new AtomicLong(0L);

    public RegistryPqcSpiffeCaService(RegistryPqcTransportService pqcTransport,
                                      ObjectProvider<StringRedisTemplate> redisProvider,
                                      ObjectProvider<RegistryTimelineStore> timelineProvider,
                                      ObjectMapper mapper) {
        this.pqcTransport = pqcTransport;
        this.redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        this.timelineStore = timelineProvider == null ? null : timelineProvider.getIfAvailable();
        this.mapper = mapper;
    }

    /**
     * 为工作负载签发后量子 ML-DSA-65 SVID 短期身份凭证。
     */
    public WorkloadSvid issueSvid(String namespaceId, String workloadKind, String workloadName,
                                  long ttlSec, String operator) {
        if (workloadName == null || workloadName.isBlank()) {
            throw new IllegalArgumentException("workloadName 不能为空");
        }
        String ns = (namespaceId == null || namespaceId.isBlank()) ? "prod" : namespaceId.trim();
        String kind = (workloadKind == null || workloadKind.isBlank()) ? "service" : workloadKind.trim().toLowerCase();
        String name = workloadName.trim();
        long effTtl = Math.max(60L, Math.min(ttlSec <= 0 ? 3600L : ttlSec, 86_400L));
        long now = Instant.now().getEpochSecond();
        long exp = now + effTtl;
        String svidId = "svid_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String spiffeId = "spiffe://" + DEFAULT_TRUST_DOMAIN + "/ns/" + ns + "/" + kind + "/" + name;

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("svidId", svidId);
        claims.put("sub", spiffeId);
        claims.put("ns", ns);
        claims.put("kind", kind);
        claims.put("name", name);
        claims.put("td", DEFAULT_TRUST_DOMAIN);
        claims.put("kid", pqcTransport.getDsaKid());
        claims.put("iat", now);
        claims.put("exp", exp);

        try {
            byte[] payloadBytes = mapper.writeValueAsBytes(claims);
            String payloadB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes);
            byte[] sig = pqcTransport.signDsa((TOKEN_PREFIX + payloadB64).getBytes(StandardCharsets.UTF_8));
            String sigB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
            String token = TOKEN_PREFIX + payloadB64 + "." + sigB64;
            issuedCount.incrementAndGet();

            if (timelineStore != null) {
                timelineStore.record(ns, "SECURITY", "SVID_ISSUED", spiffeId, "INFO",
                        operator == null ? "pqc-ca" : operator,
                        "签发后量子工作负载身份 " + spiffeId + " (ML-DSA-65, TTL=" + effTtl + "s)",
                        Map.of("svidId", svidId, "spiffeId", spiffeId, "exp", exp));
            }

            return WorkloadSvid.builder()
                    .svidId(svidId)
                    .spiffeId(spiffeId)
                    .namespaceId(ns)
                    .workloadKind(kind)
                    .workloadName(name)
                    .trustDomain(DEFAULT_TRUST_DOMAIN)
                    .algorithm("ML-DSA-65 (NIST FIPS 204)")
                    .dsaKeyId(pqcTransport.getDsaKid())
                    .issuedAtEpochSec(now)
                    .expiresAtEpochSec(exp)
                    .token(token)
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("签发后量子 SVID 失败", e);
        }
    }

    /**
     * 验证后量子 ML-DSA-65 SVID 凭证签名、过期时间与吊销黑名单。
     */
    public Map<String, Object> verifySvid(String token) {
        Map<String, Object> res = new LinkedHashMap<>();
        if (token == null || !token.startsWith(TOKEN_PREFIX)) {
            res.put("valid", false);
            res.put("reason", "INVALID_FORMAT");
            return res;
        }
        String rest = token.substring(TOKEN_PREFIX.length());
        int dot = rest.indexOf('.');
        if (dot <= 0 || dot >= rest.length() - 1) {
            res.put("valid", false);
            res.put("reason", "MALFORMED_TOKEN");
            return res;
        }
        String payloadB64 = rest.substring(0, dot);
        String sigB64 = rest.substring(dot + 1);
        try {
            byte[] sigBytes = Base64.getUrlDecoder().decode(sigB64);
            boolean sigOk = pqcTransport.verifyDsa((TOKEN_PREFIX + payloadB64).getBytes(StandardCharsets.UTF_8), sigBytes);
            if (!sigOk) {
                res.put("valid", false);
                res.put("reason", "ML_DSA_65_SIGNATURE_INVALID");
                return res;
            }
            JsonNode claims = mapper.readTree(Base64.getUrlDecoder().decode(payloadB64));
            String svidId = claims.path("svidId").asText("");
            long exp = claims.path("exp").asLong(0L);
            if (isRevoked(svidId)) {
                res.put("valid", false);
                res.put("reason", "SVID_REVOKED");
                res.put("svidId", svidId);
                return res;
            }
            if (exp < Instant.now().getEpochSecond()) {
                res.put("valid", false);
                res.put("reason", "SVID_EXPIRED");
                res.put("svidId", svidId);
                return res;
            }
            verifiedCount.incrementAndGet();
            res.put("valid", true);
            res.put("reason", "OK");
            res.put("svidId", svidId);
            res.put("spiffeId", claims.path("sub").asText(""));
            res.put("namespaceId", claims.path("ns").asText(""));
            res.put("workloadKind", claims.path("kind").asText(""));
            res.put("workloadName", claims.path("name").asText(""));
            res.put("algorithm", "ML-DSA-65 (NIST FIPS 204)");
            res.put("dsaKeyId", claims.path("kid").asText(""));
            res.put("expiresAtEpochSec", exp);
            return res;
        } catch (Exception e) {
            res.put("valid", false);
            res.put("reason", "PARSE_ERROR: " + e.getMessage());
            return res;
        }
    }

    /**
     * 毫秒级全集群吊销指定工作负载 SVID。
     */
    public void revokeSvid(String svidId, String operator) {
        if (svidId == null || svidId.isBlank()) return;
        String id = svidId.trim();
        localRevoked.put(id, Boolean.TRUE);
        if (redis != null) {
            try {
                redis.opsForValue().set(REVOKE_PREFIX + id, "1", Duration.ofHours(24));
            } catch (Exception ignored) {}
        }
        if (timelineStore != null) {
            timelineStore.record("prod", "SECURITY", "SVID_REVOKED", id, "HIGH",
                    operator == null ? "admin" : operator, "紧急吊销后量子工作负载身份 " + id, Map.of("svidId", id));
        }
    }

    public boolean isRevoked(String svidId) {
        if (svidId == null || svidId.isBlank()) return false;
        if (Boolean.TRUE.equals(localRevoked.getIfPresent(svidId))) return true;
        if (redis != null) {
            try {
                return Boolean.TRUE.equals(redis.hasKey(REVOKE_PREFIX + svidId));
            } catch (Exception ignored) {}
        }
        return false;
    }

    public Map<String, Object> caStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("trustDomain", DEFAULT_TRUST_DOMAIN);
        out.put("algorithm", "ML-DSA-65 (NIST FIPS 204)");
        out.put("dsaKeyId", pqcTransport.getDsaKid());
        out.put("issuedCount", issuedCount.get());
        out.put("verifiedCount", verifiedCount.get());
        return out;
    }
}
