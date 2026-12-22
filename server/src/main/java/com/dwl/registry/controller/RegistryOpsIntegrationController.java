package com.dwl.registry.controller;

import com.dwl.registry.config.RegistryAdminAuthService;
import com.dwl.registry.config.RegistryAuthWebFilter;
import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.SecurityModels.IntegratedApp;
import com.dwl.registry.security.RegistryAuditStore;
import com.dwl.registry.security.RegistryIntegrationService;
import com.dwl.registry.security.RegistryIntegrationService.CreatedAppOutcome;
import com.dwl.registry.security.RegistryIntegrationService.SsoTicketPayload;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 星枢应用集成（App Integration / Federated SSO）控制器：
 * <ul>
 *   <li>{@code POST /v1/integration/sso/ticket}：仅限内网/HMAC-SHA256 签名调用，签发 60s 一次性联邦票据；</li>
 *   <li>{@code POST /v1/ops/auth/integration-login}：经后量子隧道消费一次性票据或 AppKey+AppSecret 换发会话令牌；</li>
 *   <li>{@code /v1/ops/integrations/**}：超级管理员在线管理所有集成应用凭证与密钥轮换。</li>
 * </ul>
 */
@RestController
public class RegistryOpsIntegrationController {

    private final RegistryProperties props;
    private final RegistryIntegrationService integrationService;
    private final RegistryAdminAuthService adminAuth;
    private final RegistryAuditStore auditStore;
    private final ObjectMapper mapper;

    public RegistryOpsIntegrationController(RegistryProperties props,
                                            RegistryIntegrationService integrationService,
                                            RegistryAdminAuthService adminAuth,
                                            RegistryAuditStore auditStore,
                                            ObjectMapper mapper) {
        this.props = props;
        this.integrationService = integrationService;
        this.adminAuth = adminAuth;
        this.auditStore = auditStore;
        this.mapper = mapper;
    }

    @PostMapping("/v1/integration/sso/ticket")
    public RegistryResult<Map<String, Object>> issueSsoTicket(
            @RequestHeader(value = "X-App-Key", required = false) String appKey,
            @RequestHeader(value = "X-App-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-App-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-App-Signature", required = false) String signature,
            @RequestBody(required = false) String rawBody,
            ServerWebExchange ex) {
        String clientIp = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = (rawBody == null || rawBody.isBlank())
                    ? Map.of()
                    : mapper.readValue(rawBody, Map.class);
            Map<String, Object> res = integrationService.issueSsoTicket(
                    appKey, timestamp, nonce, signature, rawBody == null ? "" : rawBody,
                    str(body.get("username")), str(body.get("displayName")),
                    str(body.get("roleCode")), str(body.get("allowedNamespaces")),
                    str(body.get("gatewayAppId")), clientIp
            );
            return RegistryResult.ok(res);
        } catch (SecurityException se) {
            return RegistryResult.fail(403, se.getMessage());
        } catch (Exception e) {
            return RegistryResult.fail(400, e.getMessage());
        }
    }

    @PostMapping("/v1/ops/auth/integration-login")
    public RegistryResult<Map<String, Object>> integrationLogin(@RequestBody Map<String, String> body, ServerWebExchange ex) {
        String clientIp = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        String ticket = str(body.get("ticket"));
        String appKey = str(body.get("appKey"));
        String appSecret = str(body.get("appSecret"));
        String operatorName = str(body.get("operatorName"));
        String requestedRole = str(body.get("roleCode"));

        SsoTicketPayload payload;
        String mode;
        try {
            if (!ticket.isEmpty()) {
                payload = integrationService.consumeSsoTicket(ticket);
                if (payload == null) {
                    return RegistryResult.fail(401, "应用集成免密票据无效或已过期，请刷新重试");
                }
                mode = "SSO_TICKET";
            } else if (!appKey.isEmpty() && !appSecret.isEmpty()) {
                payload = integrationService.authenticateAppCredentials(appKey, appSecret, operatorName, requestedRole);
                mode = "APP_CREDENTIALS";
            } else {
                return RegistryResult.fail(400, "请提供一次性集成票据（ticket）或应用凭证（appKey + appSecret）");
            }
        } catch (SecurityException se) {
            auditStore.record(appKey.isEmpty() ? "unknown" : appKey, "", clientIp,
                    "AUTH", "INTEGRATION_LOGIN_FAILED", appKey, "HIGH", "FAILED", se.getMessage());
            return RegistryResult.fail(401, se.getMessage());
        }

        String token = adminAuth.issueFederatedToken(
                payload.appKey(), payload.username(), payload.displayName(),
                payload.roleCode(), payload.allowedNamespaces()
        );
        auditStore.record(payload.username(), payload.roleCode(), clientIp,
                "AUTH", "INTEGRATION_LOGIN_SUCCESS", payload.appKey() + "/" + payload.username(),
                "LOW", "SUCCESS", "应用集成免密登录成功 mode=" + mode + ", app=" + payload.appName());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", token);
        out.put("username", payload.username());
        out.put("displayName", payload.displayName());
        out.put("roleCode", payload.roleCode());
        out.put("allowedNamespaces", payload.allowedNamespaces());
        out.put("pwdResetRequired", false);
        out.put("authSource", "APP_INTEGRATION");
        out.put("appKey", payload.appKey());
        out.put("expiresInSec", Math.max(300L, props.getIntegrationTokenTtlSec()));
        return RegistryResult.ok(out);
    }

    @GetMapping("/v1/ops/integrations")
    public RegistryResult<List<IntegratedApp>> listIntegrations() {
        return RegistryResult.ok(integrationService.listApps());
    }

    @PostMapping("/v1/ops/integrations")
    public RegistryResult<Map<String, Object>> createIntegration(@RequestBody Map<String, Object> body, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        Boolean bidir = body.get("bidirectionalEnabled") instanceof Boolean b ? b : null;
        CreatedAppOutcome created = integrationService.createApp(
                str(body.get("appKey")), str(body.get("appName")),
                str(body.get("allowedRoles")), str(body.get("allowedNamespaces")),
                str(body.get("allowedOrigins")), str(body.get("remark")),
                bidir, str(body.get("gatewayBaseUrl")), str(body.get("gatewayRoutePrefix")),
                str(body.get("gatewayAppId")), str(body.get("gatewayAppKey")),
                p == null ? "ops" : p.username()
        );
        audit(ex, "INTEGRATION_CREATE", created.app().getAppKey(), "HIGH",
                "新增应用集成授权 appName=" + created.app().getAppName() + ", bidirectional=" + created.app().isBidirectionalEnabled());
        return RegistryResult.ok(Map.of("app", created.app(), "appSecret", created.plainSecret()));
    }

    @PutMapping("/v1/ops/integrations/{id}")
    public RegistryResult<IntegratedApp> updateIntegration(@PathVariable Long id,
                                                           @RequestBody Map<String, Object> body,
                                                           ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        Integer status = body.get("status") instanceof Number n ? n.intValue() : null;
        Boolean bidir = body.get("bidirectionalEnabled") instanceof Boolean b ? b : null;
        IntegratedApp updated = integrationService.updateApp(
                id,
                body.containsKey("appName") ? str(body.get("appName")) : null,
                body.containsKey("allowedRoles") ? str(body.get("allowedRoles")) : null,
                body.containsKey("allowedNamespaces") ? str(body.get("allowedNamespaces")) : null,
                body.containsKey("allowedOrigins") ? str(body.get("allowedOrigins")) : null,
                status,
                body.containsKey("remark") ? str(body.get("remark")) : null,
                bidir,
                body.containsKey("gatewayBaseUrl") ? str(body.get("gatewayBaseUrl")) : null,
                body.containsKey("gatewayRoutePrefix") ? str(body.get("gatewayRoutePrefix")) : null,
                body.containsKey("gatewayAppId") ? str(body.get("gatewayAppId")) : null,
                body.containsKey("gatewayAppKey") ? str(body.get("gatewayAppKey")) : null,
                p == null ? "ops" : p.username()
        );
        audit(ex, "INTEGRATION_UPDATE", updated.getAppKey(), "MEDIUM",
                "更新集成应用 status=" + updated.getStatus() + ", bidirectional=" + updated.isBidirectionalEnabled()
                        + ", gwAppId=" + updated.getGatewayAppId());
        return RegistryResult.ok(updated);
    }

    @PostMapping("/v1/ops/integrations/{id}/test-gateway")
    public RegistryResult<Map<String, Object>> testGatewayBidirectional(@PathVariable Long id, ServerWebExchange ex) {
        Map<String, Object> res = integrationService.testGatewayBidirectional(id);
        audit(ex, "INTEGRATION_TEST_BIDIRECTIONAL", String.valueOf(id), "LOW",
                "双向网关连通探测 ok=" + res.get("ok") + ", status=" + res.get("statusCode"));
        return RegistryResult.ok(res);
    }

    @PostMapping("/v1/ops/integrations/{id}/rotate-secret")
    public RegistryResult<Map<String, Object>> rotateSecret(@PathVariable Long id, ServerWebExchange ex) {
        AuthPrincipal p = principal(ex);
        CreatedAppOutcome rotated = integrationService.rotateSecret(id, p == null ? "ops" : p.username());
        audit(ex, "INTEGRATION_ROTATE_SECRET", rotated.app().getAppKey(), "HIGH", "轮换应用集成密钥（旧密钥立即失效）");
        return RegistryResult.ok(Map.of("app", rotated.app(), "appSecret", rotated.plainSecret()));
    }

    @DeleteMapping("/v1/ops/integrations/{id}")
    public RegistryResult<Map<String, Object>> deleteIntegration(@PathVariable Long id, ServerWebExchange ex) {
        IntegratedApp target = integrationService.findById(id);
        boolean deleted = integrationService.deleteApp(id);
        audit(ex, "INTEGRATION_DELETE", target == null ? String.valueOf(id) : target.getAppKey(), "HIGH", "删除集成应用 deleted=" + deleted);
        return RegistryResult.ok(Map.of("deleted", deleted));
    }

    private static AuthPrincipal principal(ServerWebExchange ex) {
        return ex.getAttribute(RegistryAuthWebFilter.ATTR_PRINCIPAL);
    }

    private void audit(ServerWebExchange ex, String act, String tgt, String risk, String det) {
        AuthPrincipal p = principal(ex);
        String ip = ex.getAttribute(RegistryAuthWebFilter.ATTR_CLIENT_IP);
        auditStore.record(p == null ? "" : p.username(), p == null ? "" : p.roleCode(), ip, "AUTH", act, tgt, risk, "SUCCESS", det);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
