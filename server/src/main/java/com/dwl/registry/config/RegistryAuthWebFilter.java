package com.dwl.registry.config;

import com.dwl.registry.model.RegistryResult;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.security.RegistryIntegrationService;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RegistryAuthWebFilter implements WebFilter {

    public static final String ATTR_ADMIN_USER = "registryAdminUser";
    public static final String ATTR_PRINCIPAL = "registryPrincipal";
    public static final String ATTR_CLIENT_IP = "registryClientIp";

    private final RegistryProperties props;
    private final RegistryAdminAuthService adminAuth;
    private final ObjectMapper mapper;
    private final ObjectProvider<RegistryIntegrationService> integrationProvider;

    private static final java.util.regex.Pattern WAF_SQLI = java.util.regex.Pattern.compile(
            "(?i)(\\bunion\\b\\s+\\bselect\\b|\\bselect\\b.+\\bfrom\\b|\\bdrop\\b\\s+\\btable\\b|'\\s*or\\s*'?1'?\\s*=\\s*'?1|--\\s|;\\s*shutdown)");
    private static final java.util.regex.Pattern WAF_XSS_TRAVERSAL = java.util.regex.Pattern.compile(
            "(?i)(<\\s*script\\b|javascript:|onerror\\s*=|onload\\s*=|\\.\\./\\.\\./|/etc/passwd)");

    private final Cache<String, Boolean> replayNonces = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(6))
            .maximumSize(100_000)
            .build();

    public RegistryAuthWebFilter(RegistryProperties props,
                                 RegistryAdminAuthService adminAuth,
                                 ObjectMapper mapper,
                                 ObjectProvider<RegistryIntegrationService> integrationProvider) {
        this.props = props;
        this.adminAuth = adminAuth;
        this.mapper = mapper;
        this.integrationProvider = integrationProvider;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var headers = exchange.getResponse().getHeaders();
        headers.set("X-Content-Type-Options", "nosniff");
        String allowedOrigins = props.getIntegrationAllowedOrigins();
        String cspAncestors = (allowedOrigins == null || allowedOrigins.isBlank())
                ? "'self'"
                : "'self' " + allowedOrigins.replace(",", " ").trim();
        headers.set("Content-Security-Policy", "frame-ancestors " + cspAncestors);
        headers.set("Referrer-Policy", "strict-origin-when-cross-origin");
        headers.set("Permissions-Policy", "geolocation=(), microphone=(), camera=()");

        String clientIp = resolveClientIp(exchange);
        exchange.getAttributes().put(ATTR_CLIENT_IP, clientIp);

        HttpMethod method = exchange.getRequest().getMethod();
        if (method == HttpMethod.OPTIONS) {
            return chain.filter(exchange);
        }
        String path = exchange.getRequest().getURI().getPath();
        String rawQuery = exchange.getRequest().getURI().getRawQuery();
        String decodedQuery = "";
        if (rawQuery != null && !rawQuery.isBlank()) {
            try {
                decodedQuery = java.net.URLDecoder.decode(rawQuery, StandardCharsets.UTF_8);
            } catch (Exception e) {
                decodedQuery = rawQuery;
            }
        }
        String inspectTarget = path + (decodedQuery.isEmpty() ? "" : "?" + decodedQuery);
        if (WAF_SQLI.matcher(inspectTarget).find()) {
            exchange.getResponse().getHeaders().set("X-Dwl-Waf-Alert", "SQLI");
            return reject(exchange, HttpStatus.FORBIDDEN, 403, "WAF 安全护盾已拦截疑似 SQL 注入请求");
        }
        if (WAF_XSS_TRAVERSAL.matcher(inspectTarget).find()) {
            exchange.getResponse().getHeaders().set("X-Dwl-Waf-Alert", "XSS_OR_TRAVERSAL");
            return reject(exchange, HttpStatus.FORBIDDEN, 403, "WAF 安全护盾已拦截疑似 XSS/路径穿越请求");
        }
        if (path.startsWith("/actuator/")
                || "/v1/ops/auth/login".equals(path)
                || "/v1/ops/auth/integration-login".equals(path)
                || path.startsWith("/v1/ops/pqc/")
                || path.startsWith("/v1/integration/")) {
            return chain.filter(exchange);
        }

        if (path.startsWith("/v1/ops/")) {
            String auth = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            AuthPrincipal principal = adminAuth.verifyPrincipal(auth);
            if (principal == null) {
                return reject(exchange, HttpStatus.UNAUTHORIZED, 401, "管理会话未认证或已失效，请重新登录");
            }
            exchange.getAttributes().put(ATTR_PRINCIPAL, principal);
            exchange.getAttributes().put(ATTR_ADMIN_USER, principal.username());

            // 双向授权校验：若请求经业务网关转发（携带 X-Dwl-Gw-App-Id），校验该网关调用方与星枢侧双向绑定一致
            String gwAppId = exchange.getRequest().getHeaders().getFirst("X-Dwl-Gw-App-Id");
            if (gwAppId != null && !gwAppId.isBlank() && principal.isFederated()) {
                RegistryIntegrationService intSvc = integrationProvider == null ? null : integrationProvider.getIfAvailable();
                if (intSvc != null && !intSvc.verifyGatewayBinding(principal.appKey(), gwAppId)) {
                    return reject(exchange, HttpStatus.FORBIDDEN, 403,
                            "双向授权校验失败：网关调用方 (" + gwAppId + ") 与星枢应用集成配置不匹配或已停用");
                }
            }

            // 沿用平台侧 PwdResetGuardInterceptor：首登强改密期间仅放行白名单接口
            if (principal.pwdResetRequired() && !isPwdResetWhitelist(path)) {
                return reject(exchange, HttpStatus.FORBIDDEN, 40301, "首次登录必须修改初始密码后方可继续操作");
            }
            // RBAC 细粒度权限守卫
            if ((path.startsWith("/v1/ops/users") || path.startsWith("/v1/ops/integrations")) && !principal.isSuperAdmin()) {
                return reject(exchange, HttpStatus.FORBIDDEN, 403, "仅超级管理员可访问用户与应用集成授权管理");
            }
            if (path.startsWith("/v1/ops/audit") && !principal.canWrite()) {
                return reject(exchange, HttpStatus.FORBIDDEN, 403, "只读观察者无权查看审计日志");
            }
            if (!path.startsWith("/v1/ops/auth/") && method != HttpMethod.GET
                    && !isReadOnlyPostQuery(path) && !principal.canWrite()) {
                return reject(exchange, HttpStatus.FORBIDDEN, 403, "只读观察者（VIEWER）无权执行变更操作");
            }
            return chain.filter(exchange);
        }

        if (path.startsWith("/v1/data/")) {
            String required = props.getClientToken();
            String got = exchange.getRequest().getHeaders().getFirst("X-Registry-Token");
            if (required != null && !required.isBlank()) {
                boolean tokenMatched = got != null && MessageDigest.isEqual(
                        required.getBytes(StandardCharsets.UTF_8),
                        got.getBytes(StandardCharsets.UTF_8)
                );
                if (!tokenMatched) {
                    return reject(exchange, HttpStatus.UNAUTHORIZED, 401, "缺少或无效的 X-Registry-Token");
                }
            }
            // 可选防重放校验（携带 Timestamp + Nonce 时强制 300s 窗口与一次性校验）
            String tsHeader = exchange.getRequest().getHeaders().getFirst("X-Registry-Timestamp");
            String nonceHeader = exchange.getRequest().getHeaders().getFirst("X-Registry-Nonce");
            if (tsHeader != null && nonceHeader != null) {
                try {
                    long ts = Long.parseLong(tsHeader.trim());
                    long diff = Math.abs(System.currentTimeMillis() / 1000L - ts);
                    if (diff > 300L) {
                        return reject(exchange, HttpStatus.UNAUTHORIZED, 401, "请求时间戳超出 300 秒防重放窗口");
                    }
                    if (replayNonces.asMap().putIfAbsent(nonceHeader.trim(), Boolean.TRUE) != null) {
                        return reject(exchange, HttpStatus.UNAUTHORIZED, 401, "检测到重复 Nonce 重放请求");
                    }
                } catch (NumberFormatException e) {
                    return reject(exchange, HttpStatus.BAD_REQUEST, 400, "非法防重放时间戳");
                }
            }
        }
        return chain.filter(exchange);
    }

    private static boolean isPwdResetWhitelist(String path) {
        return "/v1/ops/auth/me".equals(path)
                || "/v1/ops/auth/change-password".equals(path)
                || "/v1/ops/auth/logout".equals(path);
    }

    private static boolean isReadOnlyPostQuery(String path) {
        return "/v1/ops/hub/topology/blast-radius".equals(path)
                || "/v1/ops/hub/blast-radius".equals(path)
                || "/v1/ops/hub/flags/evaluate".equals(path)
                || "/v1/ops/hub/configs/lint".equals(path);
    }

    public static String resolveClientIp(ServerWebExchange exchange) {
        String xff = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String real = exchange.getRequest().getHeaders().getFirst("X-Real-IP");
        if (real != null && !real.isBlank()) {
            return real.trim();
        }
        var addr = exchange.getRequest().getRemoteAddress();
        return addr == null || addr.getAddress() == null ? "unknown" : addr.getAddress().getHostAddress();
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, int bizCode, String msg) {
        var resp = exchange.getResponse();
        resp.setStatusCode(status);
        resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(RegistryResult.fail(bizCode, msg));
        } catch (Exception e) {
            String safeMsg = msg == null ? "" : msg.replace("\\", "\\\\").replace("\"", "\\\"");
            body = ("{\"code\":" + bizCode + ",\"message\":\"" + safeMsg + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
        }
        return resp.writeWith(Mono.just(resp.bufferFactory().wrap(body)));
    }
}
