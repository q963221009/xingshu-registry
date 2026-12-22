package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuditRecord;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.SecurityModels.RegistryUser;
import com.dwl.registry.security.RegistryAuditStore;
import com.dwl.registry.security.RegistryIntegrationService;
import com.dwl.registry.security.RegistryPqcTransportService;
import com.dwl.registry.security.RegistryUserStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/ops")
public class RegistryOpsUserController {

    private final RegistryProperties props;
    private final RegistryUserStore userStore;
    private final RegistryAuditStore auditStore;
    private final RegistryConfigStore configStore;
    private final RegistryPqcTransportService pqcTransport;
    private final RegistryIntegrationService integrationService;

    public RegistryOpsUserController(RegistryProperties props,
                                     RegistryUserStore userStore,
                                     RegistryAuditStore auditStore,
                                     RegistryConfigStore configStore,
                                     RegistryPqcTransportService pqcTransport,
                                     RegistryIntegrationService integrationService) {
        this.props = props;
        this.userStore = userStore;
        this.auditStore = auditStore;
        this.configStore = configStore;
        this.pqcTransport = pqcTransport;
        this.integrationService = integrationService;
    }

    @GetMapping("/users")
    public RegistryResult<List<RegistryUser>> listUsers() {
        return RegistryResult.ok(userStore.listUsers());
    }

    @PostMapping("/users")
    public RegistryResult<RegistryUser> createUser(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String username = str(body.get("username"));
        String displayName = str(body.get("displayName"));
        String password = str(body.get("password"));
        String roleCode = str(body.get("roleCode"));
        String allowedNamespaces = str(body.get("allowedNamespaces"));
        boolean pwdReset = body.get("pwdResetRequired") instanceof Boolean b ? b : true;

        RegistryUser created = userStore.createUser(username, displayName, password, roleCode, allowedNamespaces, pwdReset, p.username());
        audit(ex, "USER", "USER_CREATE", created.getUsername(), "MEDIUM", "SUCCESS",
                "创建用户 role=" + created.getRoleCode() + ", namespaces=" + created.getAllowedNamespaces());
        return RegistryResult.ok(created);
    }

    @PutMapping("/users/{id}")
    public RegistryResult<RegistryUser> updateUser(@PathVariable Long id,
                                                   @RequestBody Map<String, Object> body,
                                                   ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String displayName = body.containsKey("displayName") ? str(body.get("displayName")) : null;
        String roleCode = body.containsKey("roleCode") ? str(body.get("roleCode")) : null;
        String allowedNamespaces = body.containsKey("allowedNamespaces") ? str(body.get("allowedNamespaces")) : null;
        Integer status = body.get("status") instanceof Number n ? n.intValue() : null;

        RegistryUser updated = userStore.updateUser(id, displayName, roleCode, allowedNamespaces, status, p.username());
        audit(ex, "USER", "USER_UPDATE", updated.getUsername(), "MEDIUM", "SUCCESS",
                "更新权限 role=" + updated.getRoleCode() + ", status=" + updated.getStatus() + ", ns=" + updated.getAllowedNamespaces());
        return RegistryResult.ok(updated);
    }

    @PostMapping("/users/{id}/reset-password")
    public RegistryResult<Map<String, Object>> resetPassword(@PathVariable Long id,
                                                             @RequestBody Map<String, Object> body,
                                                             ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        String newPwd = str(body.get("newPassword"));
        boolean forceReset = body.get("pwdResetRequired") instanceof Boolean b ? b : true;
        RegistryUser target = userStore.findById(id);
        userStore.resetPassword(id, newPwd, forceReset, p.username());
        audit(ex, "USER", "USER_RESET_PASSWORD", target == null ? String.valueOf(id) : target.getUsername(),
                "HIGH", "SUCCESS", "管理员重置密码并吊销旧会话 forceReset=" + forceReset);
        return RegistryResult.ok(Map.of("reset", true));
    }

    @PostMapping("/users/{id}/revoke")
    public RegistryResult<Map<String, Object>> revokeSessions(@PathVariable Long id, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        RegistryUser target = userStore.findById(id);
        userStore.revokeUserSessions(id, p.username());
        audit(ex, "USER", "USER_REVOKE_SESSIONS", target == null ? String.valueOf(id) : target.getUsername(),
                "HIGH", "SUCCESS", "强制吊销该用户全部活跃令牌");
        return RegistryResult.ok(Map.of("revoked", true));
    }

    @DeleteMapping("/users/{id}")
    public RegistryResult<Map<String, Object>> deleteUser(@PathVariable Long id, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        RegistryUser target = userStore.findById(id);
        userStore.deleteUser(id, p.username());
        audit(ex, "USER", "USER_DELETE", target == null ? String.valueOf(id) : target.getUsername(),
                "HIGH", "SUCCESS", "删除控制台用户");
        return RegistryResult.ok(Map.of("deleted", true));
    }

    @GetMapping("/audit")
    public RegistryResult<List<AuditRecord>> listAudit(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) String operator,
            @RequestParam(defaultValue = "80") int limit) {
        return RegistryResult.ok(auditStore.query(category, riskLevel, operator, limit));
    }

    @GetMapping("/security/summary")
    public RegistryResult<Map<String, Object>> securitySummary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pqcMode", props.isStrictPqcOnly() ? "STRICT_PQC_ONLY" : "DUAL_TRACK");
        m.put("pqcAlgorithm", "NIST FIPS 203 ML-KEM-768 + FIPS 204 ML-DSA-65 + AES-256-GCM");
        m.put("pqcTransportTunnel", props.isStrictPqcOnly()
                ? "严格抗量子单轨 STRICT_PQC_ONLY（明文请求一律 426 拒绝）"
                : "双轨兼容 DUAL_TRACK（优先 pqc-v1 双向密文）");
        m.put("kemKid", pqcTransport.getKemKid());
        m.put("dsaKid", pqcTransport.getDsaKid());
        m.put("encryptedReqCount", pqcTransport.getEncryptedReqCount());
        m.put("encryptedRespCount", pqcTransport.getEncryptedRespCount());
        m.put("envelopePrefix", "enc:pqc1:");
        m.put("passwordHash", "PBKDF2WithHmacSHA256 (120,000 rounds + 16B Salt)");
        m.put("bruteForcePolicy", "5 次失败锁定 15 分钟（Redis 跨副本共享）");
        m.put("pwdResetGuard", "已启用（首登强制改密，未改密前服务端硬拦截 40301）");
        m.put("tokenRevocation", "已启用（登出黑名单 + token_version 实时失效）");
        m.put("wafShield", "已启用（SQL 注入 / XSS / 路径穿越实时阻断）");
        m.put("dataPlaneIsolation", "公网 Ingress /v1/data/** 403 阻断 + 内网 X-Registry-Token + 可选防重放 Nonce");
        m.put("userCount", userStore.countUsers());
        m.put("integratedAppCount", integrationService.countApps());
        m.put("encryptedConfigCount", configStore.countEncryptedConfigs());
        m.put("highRiskAudit24h", auditStore.countHighRiskLast24h());
        return RegistryResult.ok(m);
    }

    private static AuthPrincipal principal(ServerWebExchange ex) {
        return ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
    }

    private void audit(ServerWebExchange ex, String cat, String act, String tgt, String risk, String res, String det) {
        AuthPrincipal p = principal(ex);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        auditStore.record(p == null ? "" : p.username(), p == null ? "" : p.roleCode(), ip, cat, act, tgt, risk, res, det);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
