package com.dwl.registry.security;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.SecurityModels.IntegratedApp;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * 星枢应用集成授权与双向网关联邦鉴权核心服务（App Integration / Bidirectional Gateway Auth）。
 *
 * <p>独立模式 vs 平台集成模式严格分离：
 * <ul>
 *   <li>单独访问星枢控制台：直连星枢独立入口，完全不受业务网关约束；</li>
 *   <li>平台运营管控集成页：全流量经业务网关（{@code dwl-gateway}）过闸，执行<b>双向授权</b>：
 *     平台侧核验「网关应用管理（{@code gw_app} + ACL）」，星枢侧核验「应用集成授权（{@code reg_integrated_app}）」及网关绑定 AppId/AppKey。</li>
 * </ul>
 * </p>
 */
@Service
public class RegistryIntegrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistryIntegrationService.class);
    private static final String REDIS_TICKET_PREFIX = "dwl:reg:sso:ticket:";
    private static final String REDIS_NONCE_PREFIX = "dwl:reg:sso:nonce:";
    private static final long MAX_CLOCK_SKEW_MS = 5 * 60 * 1000L;
    private static final Set<String> VALID_ROLES = Set.of("SUPER_ADMIN", "OPERATOR", "VIEWER");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RegistryProperties props;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final RegistryAuditStore auditStore;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    private volatile boolean dbReady = false;
    private volatile RegistryPqcEnvelope envelope;

    private final ConcurrentHashMap<String, IntegratedApp> memApps = new ConcurrentHashMap<>();
    private final AtomicLong memId = new AtomicLong(1L);

    private final Cache<String, Boolean> localNonces = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(6))
            .maximumSize(50_000)
            .build();
    private final Cache<String, SsoTicketPayload> localTickets = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(120))
            .maximumSize(20_000)
            .build();

    public record SsoTicketPayload(
            String appKey,
            String appName,
            String username,
            String displayName,
            String roleCode,
            String allowedNamespaces,
            String gatewayAppId,
            long issuedAtMs
    ) {}

    public record CreatedAppOutcome(IntegratedApp app, String plainSecret) {}

    public RegistryIntegrationService(RegistryProperties props,
                                      ObjectProvider<JdbcTemplate> jdbcProvider,
                                      ObjectProvider<StringRedisTemplate> redisProvider,
                                      ObjectMapper mapper,
                                      RegistryAuditStore auditStore) {
        this.props = props;
        this.jdbc = jdbcProvider.getIfAvailable();
        this.redis = redisProvider.getIfAvailable();
        this.mapper = mapper;
        this.auditStore = auditStore;
    }

    @PostConstruct
    public void init() {
        String keySeed = props.getAdminJwtSecret();
        byte[] keyBytes = (keySeed != null && !keySeed.isBlank())
                ? keySeed.getBytes(StandardCharsets.UTF_8)
                : "dwl-registry-integration-fallback-key".getBytes(StandardCharsets.UTF_8);
        this.envelope = new RegistryPqcEnvelope(keyBytes);

        if (jdbc != null) {
            try {
                if (props.isAutoInitSchema()) {
                    jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                    jdbc.execute("""
                            CREATE TABLE IF NOT EXISTS dwl_registry.reg_integrated_app (
                                id BIGSERIAL PRIMARY KEY,
                                app_key VARCHAR(64) NOT NULL UNIQUE,
                                app_name VARCHAR(128) NOT NULL,
                                app_secret_enc TEXT NOT NULL,
                                secret_prefix VARCHAR(24) NOT NULL DEFAULT '',
                                sign_alg VARCHAR(32) NOT NULL DEFAULT 'HMAC-SHA256',
                                allowed_roles VARCHAR(128) NOT NULL DEFAULT 'SUPER_ADMIN,OPERATOR,VIEWER',
                                allowed_namespaces VARCHAR(512) NOT NULL DEFAULT '*',
                                allowed_origins VARCHAR(512) NOT NULL DEFAULT 'https://admin.example.com',
                                status SMALLINT NOT NULL DEFAULT 1,
                                call_count BIGINT NOT NULL DEFAULT 0,
                                last_used_at TIMESTAMP(6),
                                remark VARCHAR(500) NOT NULL DEFAULT '',
                                bidirectional_enabled BOOLEAN NOT NULL DEFAULT TRUE,
                                gateway_base_url VARCHAR(256) NOT NULL DEFAULT 'https://api.example.com',
                                gateway_route_prefix VARCHAR(128) NOT NULL DEFAULT '/admin-api/registry-ops',
                                gateway_app_id VARCHAR(64) NOT NULL DEFAULT 'dwl-registry-ops',
                                gateway_app_key_enc TEXT NOT NULL DEFAULT '',
                                gateway_key_prefix VARCHAR(24) NOT NULL DEFAULT '',
                                create_by VARCHAR(64) NOT NULL DEFAULT 'system',
                                create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                                update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
                            )""");
                    // 平滑升级存量表结构：幂等补齐双向网关授权列
                    jdbc.execute("ALTER TABLE dwl_registry.reg_integrated_app ADD COLUMN IF NOT EXISTS bidirectional_enabled BOOLEAN NOT NULL DEFAULT TRUE");
                    jdbc.execute("ALTER TABLE dwl_registry.reg_integrated_app ADD COLUMN IF NOT EXISTS gateway_base_url VARCHAR(256) NOT NULL DEFAULT 'https://api.example.com'");
                    jdbc.execute("ALTER TABLE dwl_registry.reg_integrated_app ADD COLUMN IF NOT EXISTS gateway_route_prefix VARCHAR(128) NOT NULL DEFAULT '/admin-api/registry-ops'");
                    jdbc.execute("ALTER TABLE dwl_registry.reg_integrated_app ADD COLUMN IF NOT EXISTS gateway_app_id VARCHAR(64) NOT NULL DEFAULT 'dwl-registry-ops'");
                    jdbc.execute("ALTER TABLE dwl_registry.reg_integrated_app ADD COLUMN IF NOT EXISTS gateway_app_key_enc TEXT NOT NULL DEFAULT ''");
                    jdbc.execute("ALTER TABLE dwl_registry.reg_integrated_app ADD COLUMN IF NOT EXISTS gateway_key_prefix VARCHAR(24) NOT NULL DEFAULT ''");
                }
                dbReady = true;
            } catch (Exception e) {
                log.warn("[DWL-REG][INTEGRATION] PostgreSQL 不可用，降级为内存存储: {}", e.getMessage());
                dbReady = false;
            }
        }
        bootstrapBuiltInPlatformApp();
    }

    private void bootstrapBuiltInPlatformApp() {
        if (!props.isIntegrationEnabled()) return;
        String appKey = trim(props.getIntegrationPlatformAppKey());
        String secret = props.resolvePlatformIntegrationSecret();
        if (appKey.isEmpty() || secret.isEmpty()) return;

        String gwBase = normalizeUrl(props.getIntegrationGatewayBaseUrl(), "https://api.example.com");
        String gwPrefix = normalizePrefix(props.getIntegrationGatewayRoutePrefix(), "/admin-api/registry-ops");
        String gwAppId = trim(props.getIntegrationGatewayAppId()).isEmpty() ? "dwl-registry-ops" : trim(props.getIntegrationGatewayAppId());
        String gwAppKey = props.resolvePlatformGatewayAppKey();
        String gwKeyEnc = gwAppKey.isEmpty() ? "" : envelope.seal(gwAppKey, gwAadOf(appKey));
        String gwKeyPrefix = gwAppKey.isEmpty() ? "" : prefixOf(gwAppKey);

        IntegratedApp existing = findByAppKey(appKey);
        if (existing != null) {
            // 若存量内置记录尚未补齐双向网关 AppKey，自动回填一次默认配对密钥（后续管理员可在界面随时修改/轮换）
            if ((existing.getGatewayAppKeyEnc() == null || existing.getGatewayAppKeyEnc().isBlank()) && !gwKeyEnc.isEmpty()) {
                if (dbReady) {
                    jdbc.update("""
                            UPDATE dwl_registry.reg_integrated_app
                            SET bidirectional_enabled=TRUE, gateway_base_url=?, gateway_route_prefix=?,
                                gateway_app_id=?, gateway_app_key_enc=?, gateway_key_prefix=?, update_time=CURRENT_TIMESTAMP
                            WHERE app_key=? AND COALESCE(gateway_app_key_enc, '') = ''""",
                            gwBase, gwPrefix, gwAppId, gwKeyEnc, gwKeyPrefix, appKey);
                } else {
                    memApps.put(appKey, existing.toBuilder()
                            .bidirectionalEnabled(true).gatewayBaseUrl(gwBase).gatewayRoutePrefix(gwPrefix)
                            .gatewayAppId(gwAppId).gatewayAppKeyEnc(gwKeyEnc).gatewayKeyPrefix(gwKeyPrefix)
                            .gatewayKeyConfigured(true).build());
                }
                log.info("[DWL-REG][INTEGRATION] 已为内置平台集成应用回填双向网关授权配置 appKey={}, gwAppId={}", appKey, gwAppId);
            }
            return;
        }

        String enc = envelope.seal(secret, aadOf(appKey));
        String prefix = prefixOf(secret);
        String origins = trim(props.getIntegrationAllowedOrigins());
        if (origins.isEmpty()) origins = "https://admin.example.com";
        LocalDateTime now = LocalDateTime.now();

        if (dbReady) {
            jdbc.update("""
                    INSERT INTO dwl_registry.reg_integrated_app
                    (app_key, app_name, app_secret_enc, secret_prefix, sign_alg, allowed_roles, allowed_namespaces, allowed_origins,
                     status, remark, bidirectional_enabled, gateway_base_url, gateway_route_prefix, gateway_app_id, gateway_app_key_enc, gateway_key_prefix,
                     create_by, update_by)
                    VALUES (?,?,?,?,?,?,?,?,1,?,TRUE,?,?,?,?,?,?,?)
                    ON CONFLICT (app_key) DO NOTHING""",
                    appKey, "多网联平台运营管控中心", enc, prefix, "HMAC-SHA256",
                    "SUPER_ADMIN,OPERATOR,VIEWER", "*", origins,
                    "系统内置平台运营管控双向应用集成（集成页全流量经 dwl-gateway，独立访问零依赖）",
                    gwBase, gwPrefix, gwAppId, gwKeyEnc, gwKeyPrefix,
                    "system", "system");
        } else {
            memApps.putIfAbsent(appKey, IntegratedApp.builder()
                    .id(memId.getAndIncrement())
                    .appKey(appKey).appName("多网联平台运营管控中心")
                    .appSecretEnc(enc).secretPrefix(prefix).signAlg("HMAC-SHA256")
                    .allowedRoles("SUPER_ADMIN,OPERATOR,VIEWER").allowedNamespaces("*").allowedOrigins(origins)
                    .status(1).callCount(0L)
                    .remark("系统内置平台运营管控双向应用集成（集成页全流量经 dwl-gateway，独立访问零依赖）")
                    .bidirectionalEnabled(true)
                    .gatewayBaseUrl(gwBase).gatewayRoutePrefix(gwPrefix).gatewayAppId(gwAppId)
                    .gatewayAppKeyEnc(gwKeyEnc).gatewayKeyPrefix(gwKeyPrefix).gatewayKeyConfigured(!gwKeyEnc.isEmpty())
                    .createBy("system").createTime(now).updateBy("system").updateTime(now).build());
        }
        log.info("[DWL-REG][INTEGRATION] 已引导初始化内置平台双向应用集成 appKey={}, gwAppId={}", appKey, gwAppId);
    }

    public List<IntegratedApp> listApps() {
        if (dbReady) {
            return jdbc.query(SELECT_SQL + " ORDER BY id ASC", (rs, i) -> mapRow(rs));
        }
        List<IntegratedApp> list = new ArrayList<>(memApps.values());
        list.sort(Comparator.comparingLong(a -> a.getId() == null ? 0L : a.getId()));
        return list;
    }

    public IntegratedApp findByAppKey(String appKey) {
        String key = trim(appKey);
        if (key.isEmpty()) return null;
        if (dbReady) {
            List<IntegratedApp> rows = jdbc.query(SELECT_SQL + " WHERE app_key=?", (rs, i) -> mapRow(rs), key);
            return rows.isEmpty() ? null : rows.get(0);
        }
        return memApps.get(key);
    }

    public IntegratedApp findById(Long id) {
        if (id == null) return null;
        if (dbReady) {
            List<IntegratedApp> rows = jdbc.query(SELECT_SQL + " WHERE id=?", (rs, i) -> mapRow(rs), id);
            return rows.isEmpty() ? null : rows.get(0);
        }
        return memApps.values().stream().filter(a -> id.equals(a.getId())).findFirst().orElse(null);
    }

    public boolean isAppActive(String appKey) {
        IntegratedApp app = findByAppKey(appKey);
        return app != null && app.getStatus() == 1;
    }

    /**
     * 双向网关头校验：当请求经业务网关（携带 X-Dwl-Gw-App-Id）进入星枢时，校验该网关调用方与星枢侧配置是否匹配。
     */
    public boolean verifyGatewayBinding(String appKey, String headerGwAppId) {
        String gwId = trim(headerGwAppId);
        if (gwId.isEmpty()) return true;
        IntegratedApp app = findByAppKey(appKey);
        if (app == null || app.getStatus() != 1) return false;
        if (!app.isBidirectionalEnabled()) return true;
        String bound = trim(app.getGatewayAppId());
        return !bound.isEmpty() && constantTimeEquals(bound, gwId);
    }

    public int countApps() {
        if (dbReady) {
            Integer c = jdbc.queryForObject("SELECT COUNT(1) FROM dwl_registry.reg_integrated_app", Integer.class);
            return c == null ? 0 : c;
        }
        return memApps.size();
    }

    public CreatedAppOutcome createApp(String appKeyInput, String appName, String allowedRoles,
                                       String allowedNamespaces, String allowedOrigins, String remark,
                                       Boolean bidirectionalEnabled, String gatewayBaseUrl, String gatewayRoutePrefix,
                                       String gatewayAppId, String gatewayAppKeyPlain, String operator) {
        String name = trim(appName);
        if (name.isEmpty()) throw new IllegalArgumentException("应用名称不能为空");
        String appKey = trim(appKeyInput);
        if (appKey.isEmpty()) {
            appKey = "dwl_app_" + randomHex(6);
        }
        if (!appKey.matches("^[a-zA-Z0-9._-]{3,64}$")) {
            throw new IllegalArgumentException("appKey 格式不合法（仅支持 3-64 位字母数字._-）");
        }
        if (findByAppKey(appKey) != null) {
            throw new IllegalArgumentException("集成应用标识已存在: " + appKey);
        }
        String roles = normalizeRoles(allowedRoles);
        String nss = trim(allowedNamespaces).isEmpty() ? "*" : trim(allowedNamespaces);
        String origins = trim(allowedOrigins).isEmpty() ? props.getIntegrationAllowedOrigins() : trim(allowedOrigins);
        String plainSecret = "dwlsec_" + randomHex(24);
        String enc = envelope.seal(plainSecret, aadOf(appKey));
        String prefix = prefixOf(plainSecret);

        boolean bidir = bidirectionalEnabled == null || bidirectionalEnabled;
        String gwBase = normalizeUrl(gatewayBaseUrl, props.getIntegrationGatewayBaseUrl());
        String gwPrefix = normalizePrefix(gatewayRoutePrefix, props.getIntegrationGatewayRoutePrefix());
        String gwAppId = trim(gatewayAppId);
        String gwKeyPlain = trim(gatewayAppKeyPlain);
        String gwKeyEnc = gwKeyPlain.isEmpty() ? "" : envelope.seal(gwKeyPlain, gwAadOf(appKey));
        String gwKeyPrefix = gwKeyPlain.isEmpty() ? "" : prefixOf(gwKeyPlain);
        LocalDateTime now = LocalDateTime.now();

        if (dbReady) {
            jdbc.update("""
                    INSERT INTO dwl_registry.reg_integrated_app
                    (app_key, app_name, app_secret_enc, secret_prefix, sign_alg, allowed_roles, allowed_namespaces, allowed_origins,
                     status, remark, bidirectional_enabled, gateway_base_url, gateway_route_prefix, gateway_app_id, gateway_app_key_enc, gateway_key_prefix,
                     create_by, update_by)
                    VALUES (?,?,?,?,?,?,?,?,1,?,?,?,?,?,?,?,?,?)""",
                    appKey, name, enc, prefix, "HMAC-SHA256", roles, nss, origins, trim(remark),
                    bidir, gwBase, gwPrefix, gwAppId, gwKeyEnc, gwKeyPrefix, operator, operator);
            return new CreatedAppOutcome(findByAppKey(appKey), plainSecret);
        }
        IntegratedApp app = IntegratedApp.builder()
                .id(memId.getAndIncrement())
                .appKey(appKey).appName(name).appSecretEnc(enc).secretPrefix(prefix)
                .signAlg("HMAC-SHA256").allowedRoles(roles).allowedNamespaces(nss).allowedOrigins(origins)
                .status(1).callCount(0L).remark(trim(remark))
                .bidirectionalEnabled(bidir).gatewayBaseUrl(gwBase).gatewayRoutePrefix(gwPrefix)
                .gatewayAppId(gwAppId).gatewayAppKeyEnc(gwKeyEnc).gatewayKeyPrefix(gwKeyPrefix)
                .gatewayKeyConfigured(!gwKeyEnc.isEmpty())
                .createBy(operator).createTime(now).updateBy(operator).updateTime(now).build();
        memApps.put(appKey, app);
        return new CreatedAppOutcome(app, plainSecret);
    }

    public IntegratedApp updateApp(Long id, String appName, String allowedRoles,
                                   String allowedNamespaces, String allowedOrigins,
                                   Integer status, String remark,
                                   Boolean bidirectionalEnabled, String gatewayBaseUrl, String gatewayRoutePrefix,
                                   String gatewayAppId, String gatewayAppKeyPlain, String operator) {
        IntegratedApp cur = findById(id);
        if (cur == null) throw new IllegalArgumentException("集成应用不存在");
        String nextName = trim(appName).isEmpty() ? cur.getAppName() : trim(appName);
        String nextRoles = (allowedRoles == null || allowedRoles.isBlank()) ? cur.getAllowedRoles() : normalizeRoles(allowedRoles);
        String nextNs = (allowedNamespaces == null || allowedNamespaces.isBlank()) ? cur.getAllowedNamespaces() : trim(allowedNamespaces);
        String nextOrigins = (allowedOrigins == null) ? cur.getAllowedOrigins() : trim(allowedOrigins);
        int nextStatus = status == null ? cur.getStatus() : (status == 1 ? 1 : 0);
        String nextRemark = remark == null ? cur.getRemark() : trim(remark);

        boolean nextBidir = bidirectionalEnabled == null ? cur.isBidirectionalEnabled() : bidirectionalEnabled;
        String nextGwBase = (gatewayBaseUrl == null || gatewayBaseUrl.isBlank()) ? cur.getGatewayBaseUrl() : normalizeUrl(gatewayBaseUrl, cur.getGatewayBaseUrl());
        String nextGwPrefix = (gatewayRoutePrefix == null || gatewayRoutePrefix.isBlank()) ? cur.getGatewayRoutePrefix() : normalizePrefix(gatewayRoutePrefix, cur.getGatewayRoutePrefix());
        String nextGwAppId = gatewayAppId == null ? cur.getGatewayAppId() : trim(gatewayAppId);

        String nextGwKeyEnc = cur.getGatewayAppKeyEnc();
        String nextGwKeyPrefix = cur.getGatewayKeyPrefix();
        if (gatewayAppKeyPlain != null && !gatewayAppKeyPlain.isBlank()) {
            String cleanKey = gatewayAppKeyPlain.trim();
            nextGwKeyEnc = envelope.seal(cleanKey, gwAadOf(cur.getAppKey()));
            nextGwKeyPrefix = prefixOf(cleanKey);
        }

        if (dbReady) {
            jdbc.update("""
                    UPDATE dwl_registry.reg_integrated_app
                    SET app_name=?, allowed_roles=?, allowed_namespaces=?, allowed_origins=?, status=?, remark=?,
                        bidirectional_enabled=?, gateway_base_url=?, gateway_route_prefix=?, gateway_app_id=?,
                        gateway_app_key_enc=?, gateway_key_prefix=?, update_by=?, update_time=CURRENT_TIMESTAMP
                    WHERE id=?""",
                    nextName, nextRoles, nextNs, nextOrigins, nextStatus, nextRemark,
                    nextBidir, nextGwBase, nextGwPrefix, nextGwAppId, nextGwKeyEnc, nextGwKeyPrefix, operator, id);
            return findById(id);
        }
        IntegratedApp updated = cur.toBuilder()
                .appName(nextName).allowedRoles(nextRoles).allowedNamespaces(nextNs)
                .allowedOrigins(nextOrigins).status(nextStatus).remark(nextRemark)
                .bidirectionalEnabled(nextBidir).gatewayBaseUrl(nextGwBase).gatewayRoutePrefix(nextGwPrefix)
                .gatewayAppId(nextGwAppId).gatewayAppKeyEnc(nextGwKeyEnc).gatewayKeyPrefix(nextGwKeyPrefix)
                .gatewayKeyConfigured(nextGwKeyEnc != null && !nextGwKeyEnc.isBlank())
                .updateBy(operator).updateTime(LocalDateTime.now()).build();
        memApps.put(updated.getAppKey(), updated);
        return updated;
    }

    public CreatedAppOutcome rotateSecret(Long id, String operator) {
        IntegratedApp cur = findById(id);
        if (cur == null) throw new IllegalArgumentException("集成应用不存在");
        String plainSecret = "dwlsec_" + randomHex(24);
        String enc = envelope.seal(plainSecret, aadOf(cur.getAppKey()));
        String prefix = prefixOf(plainSecret);
        if (dbReady) {
            jdbc.update("""
                    UPDATE dwl_registry.reg_integrated_app
                    SET app_secret_enc=?, secret_prefix=?, update_by=?, update_time=CURRENT_TIMESTAMP
                    WHERE id=?""", enc, prefix, operator, id);
            return new CreatedAppOutcome(findById(id), plainSecret);
        }
        IntegratedApp updated = cur.toBuilder()
                .appSecretEnc(enc).secretPrefix(prefix)
                .updateBy(operator).updateTime(LocalDateTime.now()).build();
        memApps.put(updated.getAppKey(), updated);
        return new CreatedAppOutcome(updated, plainSecret);
    }

    public boolean deleteApp(Long id) {
        IntegratedApp cur = findById(id);
        if (cur == null) return false;
        if (props.getIntegrationPlatformAppKey().equals(cur.getAppKey())) {
            throw new IllegalArgumentException("内置平台运营管控集成应用不允许删除（可停用或轮换密钥）");
        }
        if (dbReady) {
            return jdbc.update("DELETE FROM dwl_registry.reg_integrated_app WHERE id=?", id) > 0;
        }
        return memApps.remove(cur.getAppKey()) != null;
    }

    /**
     * 星枢侧主动探测平台网关双向授权连通性：携带星枢已配置的 gatewayAppId + gatewayAppKey 探测平台网关路由。
     */
    public Map<String, Object> testGatewayBidirectional(Long id) {
        IntegratedApp app = findById(id);
        if (app == null) throw new IllegalArgumentException("集成应用不存在");
        if (!app.isBidirectionalEnabled()) {
            throw new IllegalArgumentException("该集成应用尚未开启双向网关授权开关");
        }
        String gwBase = normalizeUrl(app.getGatewayBaseUrl(), "");
        String gwPrefix = normalizePrefix(app.getGatewayRoutePrefix(), "/admin-api/registry-ops");
        String gwAppId = trim(app.getGatewayAppId());
        String gwKey = decryptGatewayKey(app);
        if (gwBase.isEmpty() || gwAppId.isEmpty() || gwKey.isEmpty()) {
            throw new IllegalArgumentException("请先完整配置平台网关地址、Gateway AppId 与 Gateway AppKey");
        }
        String probeUrl = gwBase + gwPrefix + "/v1/ops/pqc/public-key";
        long start = System.currentTimeMillis();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("probeUrl", probeUrl);
        out.put("gatewayAppId", gwAppId);
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(probeUrl))
                    .timeout(Duration.ofSeconds(6))
                    .header("X-App-Id", gwAppId)
                    .header("X-App-Key", gwKey)
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long cost = System.currentTimeMillis() - start;
            out.put("statusCode", resp.statusCode());
            out.put("latencyMs", cost);
            JsonNode root = null;
            try { root = mapper.readTree(resp.body()); } catch (Exception ignored) {}
            boolean ok = resp.statusCode() == 200 && root != null && root.path("code").asInt(-1) == 200;
            out.put("ok", ok);
            out.put("message", ok
                    ? "双向授权连通性验证通过：平台网关已放行 Key-Auth & ACL 并成功回环至星枢控制面"
                    : "网关返回拦截：" + (root != null ? root.path("msg").asText(root.path("message").asText("HTTP " + resp.statusCode())) : ("HTTP " + resp.statusCode())));
            return out;
        } catch (Exception e) {
            out.put("ok", false);
            out.put("statusCode", 0);
            out.put("latencyMs", System.currentTimeMillis() - start);
            out.put("message", "双向连通性探测失败：" + e.getMessage());
            return out;
        }
    }

    /**
     * Stage 1：验证 HMAC-SHA256 签名、防重放 Nonce 与双向网关 AppId 绑定，签发 60s 一次性联邦 SSO 票据。
     */
    public Map<String, Object> issueSsoTicket(String appKey, String timestampStr, String nonce,
                                              String signatureHex, String rawBody,
                                              String username, String displayName,
                                              String roleCode, String allowedNamespaces,
                                              String callerGatewayAppId, String clientIp) {
        if (!props.isIntegrationEnabled()) {
            throw new SecurityException("应用集成功能已关闭");
        }
        IntegratedApp app = requireActiveApp(appKey);
        verifyHmacSignature(app, "POST", "/v1/integration/sso/ticket", timestampStr, nonce, rawBody, signatureHex);

        String boundGwAppId = trim(app.getGatewayAppId());
        String incomingGwAppId = trim(callerGatewayAppId);
        String gwKeyPlain = "";
        String gwApiBase = "";
        if (app.isBidirectionalEnabled()) {
            if (boundGwAppId.isEmpty()) {
                throw new SecurityException("星枢侧已开启双向授权，但尚未绑定平台网关 AppId，请在星枢「应用集成授权」配置");
            }
            if (!incomingGwAppId.isEmpty() && !constantTimeEquals(boundGwAppId, incomingGwAppId)) {
                throw new SecurityException("双向授权校验失败：平台网关 AppId(" + incomingGwAppId + ") 与星枢绑定(" + boundGwAppId + ")不一致");
            }
            gwKeyPlain = decryptGatewayKey(app);
            if (gwKeyPlain.isEmpty()) {
                throw new SecurityException("星枢侧已开启双向授权，但尚未配置平台网关 AppKey，请在星枢「应用集成授权」填入网关 AppKey");
            }
            gwApiBase = normalizeUrl(app.getGatewayBaseUrl(), props.getIntegrationGatewayBaseUrl())
                    + normalizePrefix(app.getGatewayRoutePrefix(), props.getIntegrationGatewayRoutePrefix());
        }

        String resolvedRole = resolvePermittedRole(app, roleCode);
        String resolvedNs = resolvePermittedNamespaces(app, allowedNamespaces);
        String u = trim(username).isEmpty() ? app.getAppKey() : trim(username);
        String dn = trim(displayName).isEmpty() ? u : trim(displayName);

        String ticket = "DWLSST_" + UUID.randomUUID().toString().replace("-", "") + randomHex(8);
        long ttl = Math.max(15L, Math.min(300L, props.getIntegrationTicketTtlSec()));
        SsoTicketPayload payload = new SsoTicketPayload(
                app.getAppKey(), app.getAppName(), u, dn, resolvedRole, resolvedNs, boundGwAppId, System.currentTimeMillis()
        );
        saveTicket(ticket, payload, ttl);
        touchUsage(app.getAppKey());
        recordAudit(u, resolvedRole, clientIp, "AUTH", "INTEGRATION_TICKET_ISSUE",
                app.getAppKey() + "/" + u, "LOW", "SUCCESS",
                "应用集成双向签发免密票据 app=" + app.getAppName() + ", role=" + resolvedRole
                        + ", bidirectional=" + app.isBidirectionalEnabled() + ", gwAppId=" + boundGwAppId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", ticket);
        out.put("expiresInSec", ttl);
        out.put("appKey", app.getAppKey());
        out.put("appName", app.getAppName());
        out.put("username", u);
        out.put("displayName", dn);
        out.put("roleCode", resolvedRole);
        out.put("bidirectionalEnabled", app.isBidirectionalEnabled());
        if (app.isBidirectionalEnabled()) {
            out.put("gatewayApiBase", gwApiBase);
            out.put("gatewayAppId", boundGwAppId);
            out.put("gatewayAppKey", gwKeyPlain);
        }
        return out;
    }

    public SsoTicketPayload consumeSsoTicket(String ticket) {
        String t = trim(ticket);
        if (t.isEmpty() || !t.startsWith("DWLSST_")) {
            return null;
        }
        if (redis != null) {
            try {
                String json = redis.opsForValue().getAndDelete(REDIS_TICKET_PREFIX + t);
                if (json != null && !json.isBlank()) {
                    return mapper.readValue(json, SsoTicketPayload.class);
                }
            } catch (Exception e) {
                log.warn("[DWL-REG][INTEGRATION] Redis 消费票据失败，降级本地缓存: {}", e.getMessage());
            }
        }
        SsoTicketPayload hit = localTickets.getIfPresent(t);
        if (hit != null) {
            localTickets.invalidate(t);
        }
        return hit;
    }

    public SsoTicketPayload authenticateAppCredentials(String appKey, String appSecret, String operatorName, String requestedRole) {
        if (!props.isIntegrationEnabled()) {
            throw new SecurityException("应用集成功能已关闭");
        }
        IntegratedApp app = requireActiveApp(appKey);
        String expectedSecret = decryptSecret(app);
        if (appSecret == null || !constantTimeEquals(expectedSecret, appSecret.trim())) {
            throw new SecurityException("应用集成凭证（AppKey / AppSecret）校验失败");
        }
        String role = resolvePermittedRole(app, requestedRole);
        String op = trim(operatorName).isEmpty() ? app.getAppKey() : trim(operatorName);
        touchUsage(app.getAppKey());
        return new SsoTicketPayload(
                app.getAppKey(), app.getAppName(), op, op + " · " + app.getAppName(),
                role, app.getAllowedNamespaces(), trim(app.getGatewayAppId()), System.currentTimeMillis()
        );
    }

    public static String computeSignature(String secret, String method, String path,
                                          String timestamp, String nonce, String rawBody) {
        try {
            String bodyHash = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest((rawBody == null ? "" : rawBody).getBytes(StandardCharsets.UTF_8)));
            String canonical = method.toUpperCase() + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + bodyHash;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC 签名计算异常", e);
        }
    }

    private void verifyHmacSignature(IntegratedApp app, String method, String path,
                                     String timestampStr, String nonce, String rawBody, String signatureHex) {
        String ts = trim(timestampStr);
        String nc = trim(nonce);
        String sig = trim(signatureHex);
        if (ts.isEmpty() || nc.isEmpty() || sig.isEmpty()) {
            throw new SecurityException("缺少应用集成签名头（X-App-Timestamp / X-App-Nonce / X-App-Signature）");
        }
        long tsMs;
        try {
            long parsed = Long.parseLong(ts);
            tsMs = parsed < 10_000_000_000L ? parsed * 1000L : parsed;
        } catch (NumberFormatException e) {
            throw new SecurityException("无效的 X-App-Timestamp 时间戳");
        }
        if (Math.abs(System.currentTimeMillis() - tsMs) > MAX_CLOCK_SKEW_MS) {
            throw new SecurityException("应用集成签名时间戳已过期（超过 ±5 分钟防重放窗口）");
        }
        checkAndRecordNonce(app.getAppKey() + ":" + nc);
        String secret = decryptSecret(app);
        String expected = computeSignature(secret, method, path, ts, nc, rawBody);
        if (!constantTimeEquals(expected, sig)) {
            throw new SecurityException("应用集成 HMAC-SHA256 签名验证失败");
        }
    }

    private void checkAndRecordNonce(String nonceKey) {
        if (redis != null) {
            try {
                Boolean ok = redis.opsForValue().setIfAbsent(REDIS_NONCE_PREFIX + nonceKey, "1", Duration.ofMinutes(6));
                if (Boolean.FALSE.equals(ok)) {
                    throw new SecurityException("检测到重放攻击（X-App-Nonce 已被消费）");
                }
                return;
            } catch (SecurityException se) {
                throw se;
            } catch (Exception ignored) {
            }
        }
        if (localNonces.getIfPresent(nonceKey) != null) {
            throw new SecurityException("检测到重放攻击（X-App-Nonce 已被消费）");
        }
        localNonces.put(nonceKey, Boolean.TRUE);
    }

    private void saveTicket(String ticket, SsoTicketPayload payload, long ttlSec) {
        if (redis != null) {
            try {
                redis.opsForValue().set(REDIS_TICKET_PREFIX + ticket, mapper.writeValueAsString(payload), Duration.ofSeconds(ttlSec));
                return;
            } catch (Exception e) {
                log.warn("[DWL-REG][INTEGRATION] Redis 写入票据失败，降级本地缓存: {}", e.getMessage());
            }
        }
        localTickets.put(ticket, payload);
    }

    private IntegratedApp requireActiveApp(String appKey) {
        IntegratedApp app = findByAppKey(appKey);
        if (app == null) throw new SecurityException("未登记的应用集成标识: " + appKey);
        if (app.getStatus() != 1) throw new SecurityException("该集成应用已被停用: " + appKey);
        return app;
    }

    private String decryptSecret(IntegratedApp app) {
        return envelope.open(app.getAppSecretEnc(), aadOf(app.getAppKey()));
    }

    private String decryptGatewayKey(IntegratedApp app) {
        String enc = app.getGatewayAppKeyEnc();
        if (enc == null || enc.isBlank()) return "";
        return envelope.open(enc, gwAadOf(app.getAppKey()));
    }

    private void touchUsage(String appKey) {
        if (dbReady) {
            try {
                jdbc.update("UPDATE dwl_registry.reg_integrated_app SET call_count = call_count + 1, last_used_at = CURRENT_TIMESTAMP WHERE app_key=?", appKey);
            } catch (Exception ignored) {
            }
        } else {
            memApps.computeIfPresent(appKey, (k, v) -> v.toBuilder()
                    .callCount(v.getCallCount() + 1)
                    .lastUsedAt(LocalDateTime.now()).build());
        }
    }

    private static final String SELECT_SQL = """
            SELECT id, app_key, app_name, app_secret_enc, secret_prefix, sign_alg, allowed_roles,
                   allowed_namespaces, allowed_origins, status, call_count, last_used_at, remark,
                   bidirectional_enabled, gateway_base_url, gateway_route_prefix, gateway_app_id,
                   gateway_app_key_enc, gateway_key_prefix,
                   create_by, create_time, update_by, update_time
            FROM dwl_registry.reg_integrated_app""";

    private IntegratedApp mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        String gwEnc = rs.getString("gateway_app_key_enc");
        return IntegratedApp.builder()
                .id(rs.getLong("id"))
                .appKey(rs.getString("app_key"))
                .appName(rs.getString("app_name"))
                .appSecretEnc(rs.getString("app_secret_enc"))
                .secretPrefix(rs.getString("secret_prefix"))
                .signAlg(rs.getString("sign_alg"))
                .allowedRoles(rs.getString("allowed_roles"))
                .allowedNamespaces(rs.getString("allowed_namespaces"))
                .allowedOrigins(rs.getString("allowed_origins"))
                .status(rs.getInt("status"))
                .callCount(rs.getLong("call_count"))
                .lastUsedAt(toLdt(rs.getTimestamp("last_used_at")))
                .remark(rs.getString("remark"))
                .bidirectionalEnabled(rs.getBoolean("bidirectional_enabled"))
                .gatewayBaseUrl(rs.getString("gateway_base_url"))
                .gatewayRoutePrefix(rs.getString("gateway_route_prefix"))
                .gatewayAppId(rs.getString("gateway_app_id"))
                .gatewayAppKeyEnc(gwEnc)
                .gatewayKeyPrefix(rs.getString("gateway_key_prefix"))
                .gatewayKeyConfigured(gwEnc != null && !gwEnc.isBlank())
                .createBy(rs.getString("create_by"))
                .createTime(toLdt(rs.getTimestamp("create_time")))
                .updateBy(rs.getString("update_by"))
                .updateTime(toLdt(rs.getTimestamp("update_time")))
                .build();
    }

    private static String resolvePermittedRole(IntegratedApp app, String requestedRole) {
        Set<String> allowed = Arrays.stream((app.getAllowedRoles() == null ? "VIEWER" : app.getAllowedRoles()).split(","))
                .map(String::trim).map(String::toUpperCase).filter(VALID_ROLES::contains)
                .collect(Collectors.toSet());
        if (allowed.isEmpty()) allowed = Set.of("VIEWER");
        String req = trim(requestedRole).toUpperCase();
        if (!req.isEmpty() && allowed.contains(req)) return req;
        if (allowed.contains("OPERATOR")) return "OPERATOR";
        if (allowed.contains("VIEWER")) return "VIEWER";
        return allowed.iterator().next();
    }

    private static String resolvePermittedNamespaces(IntegratedApp app, String requestedNs) {
        String appNs = trim(app.getAllowedNamespaces());
        String reqNs = trim(requestedNs);
        if (appNs.isEmpty() || "*".equals(appNs)) {
            return reqNs.isEmpty() ? "*" : reqNs;
        }
        if (reqNs.isEmpty() || "*".equals(reqNs)) return appNs;
        Set<String> allowedSet = Arrays.stream(appNs.split(",")).map(String::trim).collect(Collectors.toSet());
        String intersected = Arrays.stream(reqNs.split(",")).map(String::trim)
                .filter(allowedSet::contains).collect(Collectors.joining(","));
        return intersected.isEmpty() ? appNs : intersected;
    }

    private static String normalizeRoles(String raw) {
        if (raw == null || raw.isBlank()) return "OPERATOR,VIEWER";
        String joined = Arrays.stream(raw.split(","))
                .map(String::trim).map(String::toUpperCase)
                .filter(VALID_ROLES::contains).distinct()
                .collect(Collectors.joining(","));
        return joined.isEmpty() ? "VIEWER" : joined;
    }

    private static String normalizeUrl(String raw, String fallback) {
        String s = trim(raw);
        if (s.isEmpty()) s = trim(fallback);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String normalizePrefix(String raw, String fallback) {
        String s = trim(raw);
        if (s.isEmpty()) s = trim(fallback);
        if (!s.isEmpty() && !s.startsWith("/")) s = "/" + s;
        while (s.endsWith("/") && s.length() > 1) s = s.substring(0, s.length() - 1);
        return s;
    }

    private void recordAudit(String op, String role, String ip, String cat, String act, String tgt, String risk, String res, String det) {
        if (auditStore != null) {
            auditStore.record(op, role, ip, cat, act, tgt, risk, res, det);
        }
    }

    private static LocalDateTime toLdt(Timestamp ts) { return ts == null ? null : ts.toLocalDateTime(); }
    private static String aadOf(String appKey) { return "reg-integrated-app|" + appKey; }
    private static String gwAadOf(String appKey) { return "reg-integrated-gwkey|" + appKey; }
    private static String prefixOf(String secret) { return secret.length() <= 10 ? "****" : secret.substring(0, 10) + "****"; }
    private static String trim(String s) { return s == null ? "" : s.trim(); }
    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
    private static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
