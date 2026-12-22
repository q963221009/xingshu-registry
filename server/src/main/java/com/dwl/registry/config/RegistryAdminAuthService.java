package com.dwl.registry.config;

import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.SecurityModels.RegistryUser;
import com.dwl.registry.security.RegistryAuditStore;
import com.dwl.registry.security.RegistryIntegrationService;
import com.dwl.registry.security.RegistryPqcEnvelope;
import com.dwl.registry.security.RegistryUserStore;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 独立管控台多用户 HMAC-SHA256 认证与抗量子信封密钥中心（沿用平台侧防爆破/强改密/实时吊销/审计机制）。
 */
@Service
public class RegistryAdminAuthService {

    private static final Logger log = LoggerFactory.getLogger(RegistryAdminAuthService.class);
    private static final String TOKEN_PREFIX = "DWLREG1.";
    private static final String FEDERATED_TOKEN_PREFIX = "DWLINT1.";

    private final RegistryProperties properties;
    private final RegistryUserStore userStore;
    private final RegistryAuditStore auditStore;
    private final ObjectProvider<RegistryIntegrationService> integrationProvider;

    private volatile byte[] signingSecret;
    private volatile RegistryPqcEnvelope pqcEnvelope;

    @Autowired
    public RegistryAdminAuthService(RegistryProperties properties,
                                    RegistryUserStore userStore,
                                    RegistryAuditStore auditStore,
                                    ObjectProvider<RegistryIntegrationService> integrationProvider) {
        this.properties = properties;
        this.userStore = userStore;
        this.auditStore = auditStore;
        this.integrationProvider = integrationProvider;
    }

    /** 兼容无 Spring 容器的精简单测构造 */
    public RegistryAdminAuthService(RegistryProperties properties) {
        this(properties, null, null, null);
    }

    @PostConstruct
    public void init() {
        String configuredSecret = properties.getAdminJwtSecret();
        if (configuredSecret != null && !configuredSecret.isBlank()) {
            this.signingSecret = configuredSecret.getBytes(StandardCharsets.UTF_8);
        } else {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.signingSecret = random;
            log.warn("[DWL-REG][AUTH] 未配置 DWL_REGISTRY_ADMIN_SECRET，已生成进程内临时随机密钥");
        }
        this.pqcEnvelope = new RegistryPqcEnvelope(this.signingSecret);
    }

    public RegistryPqcEnvelope pqcEnvelope() {
        if (pqcEnvelope == null) {
            init();
        }
        return pqcEnvelope;
    }

    public record LoginOutcome(String token, AuthPrincipal principal, long lockedRemainingSec, String error) {}

    public LoginOutcome loginWithAudit(String username, String password, String clientIp) {
        String u = username == null ? "" : username.trim();
        if (u.isEmpty() || password == null || password.isEmpty()) {
            return new LoginOutcome(null, null, 0L, "账号或密码不能为空");
        }
        if (userStore == null) {
            String legacy = login(u, password);
            if (legacy == null) return new LoginOutcome(null, null, 0L, "账号或密码错误");
            return new LoginOutcome(legacy, new AuthPrincipal(1L, u, u, "SUPER_ADMIN", "*", false, 1L, "legacy"), 0L, null);
        }

        long lockedSec = userStore.getLoginLockRemainingSec(u, clientIp);
        if (lockedSec > 0) {
            recordAudit(u, "", clientIp, "AUTH", "LOGIN_BLOCKED", u, "HIGH", "DENIED", "触发防爆破锁定，剩余 " + lockedSec + " 秒");
            return new LoginOutcome(null, null, lockedSec, "连续登录失败次数过多，账号已锁定，请 " + lockedSec + " 秒后重试");
        }

        RegistryUser user = userStore.findByUsername(u);
        if (user == null || !RegistryPqcEnvelope.verifyPassword(password, user.getPasswordHash())) {
            int fails = userStore.recordLoginFailure(u, clientIp);
            recordAudit(u, user == null ? "" : user.getRoleCode(), clientIp, "AUTH", "LOGIN_FAILED", u,
                    fails >= 5 ? "HIGH" : "MEDIUM", "FAILED", "凭据校验失败（累计第 " + fails + " 次）");
            if (fails >= 5) {
                return new LoginOutcome(null, null, 900L, "连续登录失败 5 次，已触发安全锁定 15 分钟");
            }
            return new LoginOutcome(null, null, 0L, "账号或密码错误（剩余 " + (5 - fails) + " 次机会）");
        }
        if (user.getStatus() != 1) {
            recordAudit(u, user.getRoleCode(), clientIp, "AUTH", "LOGIN_DISABLED", u, "MEDIUM", "DENIED", "账号已被管理员禁用");
            return new LoginOutcome(null, null, 0L, "该账号已被停用，请联系超级管理员");
        }

        userStore.recordLoginSuccess(u, clientIp);
        String tokenId = randomNonce();
        String token = issueToken(user, tokenId);
        AuthPrincipal principal = toPrincipal(user, tokenId);
        recordAudit(u, user.getRoleCode(), clientIp, "AUTH", "LOGIN_SUCCESS", u, "LOW", "SUCCESS",
                user.isPwdResetRequired() ? "登录成功（待首登强制改密）" : "登录成功");
        return new LoginOutcome(token, principal, 0L, null);
    }

    /** 兼容旧单测调用签名 */
    public String login(String username, String password) {
        if (userStore != null) {
            LoginOutcome out = loginWithAudit(username, password, "127.0.0.1");
            return out.token();
        }
        String expectedUser = properties.getAdminUsername();
        String expectedPwd = properties.getAdminPassword();
        if (expectedPwd == null || expectedPwd.isBlank()) {
            throw new IllegalStateException("未配置管理员密码环境变量 DWL_REGISTRY_ADMIN_PASSWORD");
        }
        if (username == null || password == null) return null;
        if (!constantTimeEquals(expectedUser, username.trim()) || !constantTimeEquals(expectedPwd, password)) {
            return null;
        }
        return signRaw(username.trim() + "|SUPER_ADMIN|1|" + (System.currentTimeMillis() / 1000L + ttlSec()) + "|" + randomNonce());
    }

    public String issueToken(RegistryUser user, String tokenId) {
        long expSec = System.currentTimeMillis() / 1000L + ttlSec();
        String tid = (tokenId == null || tokenId.isBlank()) ? randomNonce() : tokenId;
        return signRaw(user.getUsername() + "|" + user.getRoleCode() + "|" + user.getTokenVersion() + "|" + expSec + "|" + tid);
    }

    /** 签发应用集成联邦会话令牌（DWLINT1.），绑定来源 appKey 与真实操作人身份。 */
    public String issueFederatedToken(String appKey, String username, String displayName,
                                      String roleCode, String allowedNamespaces) {
        long ttl = Math.max(300L, properties.getIntegrationTokenTtlSec());
        long expSec = System.currentTimeMillis() / 1000L + ttl;
        String tid = "int-" + randomNonce();
        String dnB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString((displayName == null ? username : displayName).getBytes(StandardCharsets.UTF_8));
        String ns = (allowedNamespaces == null || allowedNamespaces.isBlank()) ? "*" : allowedNamespaces.trim();
        String payload = appKey + "|" + username + "|" + dnB64 + "|" + roleCode + "|" + ns + "|" + expSec + "|" + tid;
        String b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return FEDERATED_TOKEN_PREFIX + b64 + "." + hmacHex(b64);
    }

    public void logout(AuthPrincipal principal, String clientIp) {
        if (principal == null) return;
        if (userStore != null) {
            userStore.revokeTokenId(principal.tokenId(), ttlSec());
        }
        recordAudit(principal.username(), principal.roleCode(), clientIp, "AUTH", "LOGOUT", principal.username(), "LOW", "SUCCESS", "主动退出并吊销会话令牌");
    }

    public AuthPrincipal verifyPrincipal(String bearerOrRaw) {
        if (bearerOrRaw == null || bearerOrRaw.isBlank()) return null;
        String token = bearerOrRaw.trim();
        if (token.regionMatches(true, 0, "Bearer ", 0, 7)) {
            token = token.substring(7).trim();
        }
        if (token.startsWith(FEDERATED_TOKEN_PREFIX)) {
            return verifyFederatedToken(token);
        }
        if (!token.startsWith(TOKEN_PREFIX)) return null;
        String rest = token.substring(TOKEN_PREFIX.length());
        int dot = rest.indexOf('.');
        if (dot <= 0 || dot >= rest.length() - 1) return null;
        String b64 = rest.substring(0, dot);
        String sig = rest.substring(dot + 1);
        if (!constantTimeEquals(hmacHex(b64), sig)) {
            return null;
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|");
            if (parts.length < 5) {
                // 兼容 3 段旧令牌格式 username|exp|nonce
                if (parts.length >= 2) {
                    long exp = Long.parseLong(parts[1]);
                    if (System.currentTimeMillis() / 1000L > exp) return null;
                    return new AuthPrincipal(0L, parts[0], parts[0], "SUPER_ADMIN", "*", false, 1L, parts.length > 2 ? parts[2] : "");
                }
                return null;
            }
            String username = parts[0];
            long tokenVer = Long.parseLong(parts[2]);
            long expSec = Long.parseLong(parts[3]);
            String tokenId = parts[4];
            if (System.currentTimeMillis() / 1000L > expSec) {
                return null;
            }
            if (userStore == null) {
                return new AuthPrincipal(0L, username, username, parts[1], "*", false, tokenVer, tokenId);
            }
            if (userStore.isTokenRevoked(tokenId)) {
                return null;
            }
            RegistryUser live = userStore.findByUsername(username);
            if (live == null || live.getStatus() != 1 || live.getTokenVersion() != tokenVer) {
                return null;
            }
            return toPrincipal(live, tokenId);
        } catch (Exception e) {
            return null;
        }
    }

    public String verifyToken(String bearerOrRaw) {
        AuthPrincipal p = verifyPrincipal(bearerOrRaw);
        return p == null ? null : p.username();
    }

    private AuthPrincipal verifyFederatedToken(String token) {
        String rest = token.substring(FEDERATED_TOKEN_PREFIX.length());
        int dot = rest.indexOf('.');
        if (dot <= 0 || dot >= rest.length() - 1) return null;
        String b64 = rest.substring(0, dot);
        String sig = rest.substring(dot + 1);
        if (!constantTimeEquals(hmacHex(b64), sig)) {
            return null;
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            if (parts.length < 7) return null;
            String appKey = parts[0];
            String username = parts[1];
            String displayName = new String(Base64.getUrlDecoder().decode(parts[2]), StandardCharsets.UTF_8);
            String roleCode = parts[3];
            String allowedNamespaces = parts[4];
            long expSec = Long.parseLong(parts[5]);
            String tokenId = parts[6];
            if (System.currentTimeMillis() / 1000L > expSec) {
                return null;
            }
            if (userStore != null && userStore.isTokenRevoked(tokenId)) {
                return null;
            }
            RegistryIntegrationService integration = integrationProvider == null ? null : integrationProvider.getIfAvailable();
            if (integration != null && !integration.isAppActive(appKey)) {
                return null;
            }
            return new AuthPrincipal(0L, username, displayName, roleCode, allowedNamespaces,
                    false, 1L, tokenId, "APP_INTEGRATION", appKey);
        } catch (Exception e) {
            return null;
        }
    }

    private AuthPrincipal toPrincipal(RegistryUser u, String tokenId) {
        return new AuthPrincipal(
                u.getId(), u.getUsername(), u.getDisplayName(), u.getRoleCode(),
                u.getAllowedNamespaces(), u.isPwdResetRequired(), u.getTokenVersion(), tokenId
        );
    }

    private String signRaw(String payload) {
        String b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return TOKEN_PREFIX + b64 + "." + hmacHex(b64);
    }

    private long ttlSec() {
        return Math.max(300L, properties.getAdminTokenTtlSec());
    }

    private void recordAudit(String op, String role, String ip, String cat, String act, String tgt, String risk, String res, String det) {
        if (auditStore != null) {
            auditStore.record(op, role, ip, cat, act, tgt, risk, res, det);
        }
    }

    private String hmacHex(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC 计算失败", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String randomNonce() {
        byte[] b = new byte[12];
        new SecureRandom().nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
