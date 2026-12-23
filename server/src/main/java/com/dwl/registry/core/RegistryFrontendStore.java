package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import com.dwl.registry.model.ServiceSnapshot;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 前端应用（微前端 qiankun 子应用 / 独立 Web / H5 / 小程序）统一服务注册发现、灰度 Manifest 下发与主动健康探活引擎。
 */
@Component
public class RegistryFrontendStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryFrontendStore.class);
    private static final Set<String> VALID_TYPES = Set.of("QIANKUN_MICRO_APP", "STANDALONE_WEB", "H5_APP", "MINIAPP");

    private final RegistryProperties props;
    private final RegistryInstanceStore instanceStore;
    private final JdbcTemplate jdbc;
    private final HttpClient httpClient;

    private volatile boolean dbReady = false;
    private final ConcurrentHashMap<String, FrontendApp> memApps = new ConcurrentHashMap<>();
    private final AtomicLong memId = new AtomicLong(1L);

    public RegistryFrontendStore(RegistryProperties props,
                                 RegistryInstanceStore instanceStore,
                                 ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.props = props;
        this.instanceStore = instanceStore;
        this.jdbc = jdbcProvider.getIfAvailable();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @PostConstruct
    public void init() {
        if (jdbc == null) return;
        try {
            if (props.isAutoInitSchema()) {
                jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                jdbc.execute("""
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_frontend_app (
                            id BIGSERIAL PRIMARY KEY,
                            namespace_id VARCHAR(64) NOT NULL DEFAULT 'prod',
                            app_code VARCHAR(64) NOT NULL,
                            app_name VARCHAR(128) NOT NULL,
                            app_type VARCHAR(32) NOT NULL DEFAULT 'QIANKUN_MICRO_APP',
                            entry_url VARCHAR(512) NOT NULL DEFAULT '',
                            active_rule VARCHAR(256) NOT NULL DEFAULT '',
                            health_url VARCHAR(512) NOT NULL DEFAULT '',
                            version VARCHAR(64) NOT NULL DEFAULT 'v1.0.0',
                            gray_version VARCHAR(64) NOT NULL DEFAULT '',
                            gray_entry_url VARCHAR(512) NOT NULL DEFAULT '',
                            gray_rules TEXT NOT NULL DEFAULT '',
                            upstream_services VARCHAR(512) NOT NULL DEFAULT '',
                            enabled BOOLEAN NOT NULL DEFAULT TRUE,
                            health_status VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
                            last_latency_ms INT NOT NULL DEFAULT 0,
                            last_http_status INT NOT NULL DEFAULT 0,
                            last_check_time TIMESTAMP(6),
                            last_error VARCHAR(500) NOT NULL DEFAULT '',
                            description VARCHAR(500) NOT NULL DEFAULT '',
                            update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                            update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                            UNIQUE (namespace_id, app_code)
                        )""");
            }
            dbReady = true;
            log.info("[DWL-REG][FRONTEND] 前端服务注册发现引擎 PG 就绪 (schema=dwl_registry)");
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][FRONTEND] PG 暂不可达，前端服务引擎回退内存模式: {}", e.getMessage());
        }
    }

    public FrontendApp upsert(FrontendApp input, String operator) {
        String ns = normNs(input.getNamespaceId());
        String code = input.getAppCode() == null ? "" : input.getAppCode().trim();
        String name = input.getAppName() == null ? "" : input.getAppName().trim();
        if (code.isEmpty() || name.isEmpty()) {
            throw new IllegalArgumentException("appCode 与 appName 不能为空");
        }
        String type = input.getAppType() == null ? "QIANKUN_MICRO_APP" : input.getAppType().trim().toUpperCase();
        if (!VALID_TYPES.contains(type)) {
            throw new IllegalArgumentException("不支持的前端应用类型: " + type);
        }
        String healthUrl = safeStr(input.getHealthUrl());
        if (!healthUrl.isEmpty()) {
            validateProbeUrl(healthUrl);
        }
        String op = (operator == null || operator.isBlank()) ? "system" : operator.trim();
        String key = ns + "@@" + code;

        if (dbReady) {
            jdbc.update("""
                    INSERT INTO dwl_registry.reg_frontend_app
                    (namespace_id,app_code,app_name,app_type,entry_url,active_rule,health_url,version,gray_version,gray_entry_url,gray_rules,upstream_services,enabled,description,update_by,update_time)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
                    ON CONFLICT (namespace_id, app_code) DO UPDATE SET
                        app_name=EXCLUDED.app_name,
                        app_type=EXCLUDED.app_type,
                        entry_url=EXCLUDED.entry_url,
                        active_rule=EXCLUDED.active_rule,
                        health_url=EXCLUDED.health_url,
                        version=EXCLUDED.version,
                        gray_version=EXCLUDED.gray_version,
                        gray_entry_url=EXCLUDED.gray_entry_url,
                        gray_rules=EXCLUDED.gray_rules,
                        upstream_services=EXCLUDED.upstream_services,
                        enabled=EXCLUDED.enabled,
                        description=EXCLUDED.description,
                        update_by=EXCLUDED.update_by,
                        update_time=CURRENT_TIMESTAMP
                    """,
                    ns, code, name, type, safeStr(input.getEntryUrl()), safeStr(input.getActiveRule()),
                    healthUrl, safeStr(input.getVersion(), "v1.0.0"), safeStr(input.getGrayVersion()),
                    safeStr(input.getGrayEntryUrl()), safeStr(input.getGrayRules()),
                    safeStr(input.getUpstreamServices()), input.isEnabled(), safeStr(input.getDescription()), op);
            return enrichUpstream(findByCode(ns, code));
        }

        FrontendApp prev = memApps.get(key);
        FrontendApp saved = FrontendApp.builder()
                .id(prev == null ? memId.getAndIncrement() : prev.getId())
                .namespaceId(ns).appCode(code).appName(name).appType(type)
                .entryUrl(safeStr(input.getEntryUrl())).activeRule(safeStr(input.getActiveRule()))
                .healthUrl(healthUrl).version(safeStr(input.getVersion(), "v1.0.0"))
                .grayVersion(safeStr(input.getGrayVersion())).grayEntryUrl(safeStr(input.getGrayEntryUrl()))
                .grayRules(safeStr(input.getGrayRules())).upstreamServices(safeStr(input.getUpstreamServices()))
                .enabled(input.isEnabled())
                .healthStatus(prev == null ? "UNKNOWN" : prev.getHealthStatus())
                .lastLatencyMs(prev == null ? 0 : prev.getLastLatencyMs())
                .lastHttpStatus(prev == null ? 0 : prev.getLastHttpStatus())
                .lastCheckTime(prev == null ? null : prev.getLastCheckTime())
                .lastError(prev == null ? "" : prev.getLastError())
                .description(safeStr(input.getDescription()))
                .updateBy(op).updateTime(LocalDateTime.now())
                .build();
        memApps.put(key, saved);
        return enrichUpstream(saved);
    }

    public FrontendApp setEnabled(String namespaceId, String appCode, boolean enabled, String operator) {
        String ns = normNs(namespaceId);
        FrontendApp existing = findByCode(ns, appCode);
        if (existing == null) throw new IllegalArgumentException("前端应用不存在: " + appCode);
        if (dbReady) {
            jdbc.update("UPDATE dwl_registry.reg_frontend_app SET enabled=?, update_by=?, update_time=CURRENT_TIMESTAMP WHERE namespace_id=? AND app_code=?",
                    enabled, operator, ns, appCode);
            return enrichUpstream(findByCode(ns, appCode));
        }
        FrontendApp updated = existing.toBuilder().enabled(enabled).updateBy(operator).updateTime(LocalDateTime.now()).build();
        memApps.put(ns + "@@" + appCode, updated);
        return enrichUpstream(updated);
    }

    public boolean delete(String namespaceId, String appCode) {
        String ns = normNs(namespaceId);
        if (dbReady) {
            return jdbc.update("DELETE FROM dwl_registry.reg_frontend_app WHERE namespace_id=? AND app_code=?", ns, appCode) > 0;
        }
        return memApps.remove(ns + "@@" + appCode) != null;
    }

    public FrontendApp findByCode(String namespaceId, String appCode) {
        String ns = normNs(namespaceId);
        if (dbReady) {
            List<FrontendApp> rows = jdbc.query(
                    "SELECT id,namespace_id,app_code,app_name,app_type,entry_url,active_rule,health_url,version,gray_version,gray_entry_url,gray_rules,upstream_services,enabled,health_status,last_latency_ms,last_http_status,last_check_time,last_error,description,update_by,update_time FROM dwl_registry.reg_frontend_app WHERE namespace_id=? AND app_code=?",
                    (rs, i) -> mapApp(rs), ns, appCode);
            return rows.isEmpty() ? null : rows.get(0);
        }
        return memApps.get(ns + "@@" + appCode);
    }

    public List<FrontendApp> listApps(String namespaceId, String appType, String keyword) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? null : namespaceId.trim();
        String type = (appType == null || appType.isBlank()) ? null : appType.trim().toUpperCase();
        String kw = (keyword == null || keyword.isBlank()) ? null : keyword.trim().toLowerCase();

        List<FrontendApp> raw;
        if (dbReady) {
            StringBuilder sql = new StringBuilder(
                    "SELECT id,namespace_id,app_code,app_name,app_type,entry_url,active_rule,health_url,version,gray_version,gray_entry_url,gray_rules,upstream_services,enabled,health_status,last_latency_ms,last_http_status,last_check_time,last_error,description,update_by,update_time FROM dwl_registry.reg_frontend_app WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (ns != null) { sql.append(" AND namespace_id=?"); args.add(ns); }
            if (type != null) { sql.append(" AND app_type=?"); args.add(type); }
            if (kw != null) { sql.append(" AND (LOWER(app_code) LIKE ? OR LOWER(app_name) LIKE ?)"); args.add("%" + kw + "%"); args.add("%" + kw + "%"); }
            sql.append(" ORDER BY app_type ASC, app_code ASC");
            raw = jdbc.query(sql.toString(), (rs, i) -> mapApp(rs), args.toArray());
        } else {
            raw = new ArrayList<>();
            for (FrontendApp a : memApps.values()) {
                if (ns != null && !ns.equals(a.getNamespaceId())) continue;
                if (type != null && !type.equals(a.getAppType())) continue;
                if (kw != null && !a.getAppCode().toLowerCase().contains(kw) && !a.getAppName().toLowerCase().contains(kw)) continue;
                raw.add(a);
            }
            raw.sort(Comparator.comparing(FrontendApp::getAppType).thenComparing(FrontendApp::getAppCode));
        }
        List<FrontendApp> out = new ArrayList<>(raw.size());
        for (FrontendApp a : raw) {
            out.add(enrichUpstream(a));
        }
        return out;
    }

    /**
     * 动态微前端与多端 Manifest 服务发现下发（支持按 tenantCode 命中 grayRules 自动切灰度版本入口）。
     */
    public List<Map<String, Object>> resolveManifest(String namespaceId, String appType, String tenantCode) {
        List<FrontendApp> apps = listApps(normNs(namespaceId), appType, null);
        List<Map<String, Object>> manifest = new ArrayList<>();
        for (FrontendApp a : apps) {
            if (!a.isEnabled()) continue;
            boolean hitGray = matchGrayTenant(a.getGrayRules(), tenantCode)
                    && a.getGrayEntryUrl() != null && !a.getGrayEntryUrl().isBlank();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("appCode", a.getAppCode());
            item.put("appName", a.getAppName());
            item.put("appType", a.getAppType());
            item.put("activeRule", a.getActiveRule());
            item.put("entryUrl", hitGray ? a.getGrayEntryUrl() : a.getEntryUrl());
            item.put("version", hitGray && !a.getGrayVersion().isBlank() ? a.getGrayVersion() : a.getVersion());
            item.put("grayHit", hitGray);
            item.put("healthStatus", a.getHealthStatus());
            item.put("upstreamServices", a.getUpstreamServices());
            manifest.add(item);
        }
        return manifest;
    }

    /**
     * 立即对单个前端应用执行主动 HTTP 探活并落库。
     */
    public FrontendApp probeNow(String namespaceId, String appCode) {
        String ns = normNs(namespaceId);
        FrontendApp app = findByCode(ns, appCode);
        if (app == null) throw new IllegalArgumentException("前端应用不存在: " + appCode);
        String url = (app.getHealthUrl() != null && !app.getHealthUrl().isBlank()) ? app.getHealthUrl() : app.getEntryUrl();
        if (url == null || !url.startsWith("http")) {
            return updateProbeResult(app, "UNKNOWN", 0, 0, "未配置可探测的 HTTP(S) 健康检查地址");
        }
        validateProbeUrl(url);
        long t0 = System.currentTimeMillis();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();
            HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            int latency = (int) (System.currentTimeMillis() - t0);
            int code = resp.statusCode();
            String status = (code >= 200 && code < 400) ? (latency > 1500 ? "DEGRADED" : "HEALTHY") : "DOWN";
            String err = status.equals("DOWN") ? ("HTTP " + code) : "";
            return updateProbeResult(app, status, latency, code, err);
        } catch (Exception e) {
            int latency = (int) (System.currentTimeMillis() - t0);
            return updateProbeResult(app, "DOWN", latency, 0, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 30_000L, initialDelay = 20_000L)
    public void scheduledHealthCheck() {
        List<FrontendApp> all = listApps(null, null, null);
        if (all.isEmpty()) {
            return;
        }
        // 使用 JDK 25 虚拟线程并发探活，避免串行 HTTP 超时阻塞公共定时调度线程
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (FrontendApp app : all) {
                if (!app.isEnabled()) continue;
                String url = (app.getHealthUrl() != null && !app.getHealthUrl().isBlank()) ? app.getHealthUrl() : app.getEntryUrl();
                if (url == null || !url.startsWith("http")) continue;
                futures.add(executor.submit(() -> {
                    try {
                        probeNow(app.getNamespaceId(), app.getAppCode());
                    } catch (Exception ignored) {
                    }
                }));
            }
            for (var f : futures) {
                try {
                    f.get(8, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 一键导入 DWL 全景前端名册（13 微前端子应用 + 5 独立 Web/H5 端），便于即刻纳管并主动探活。
     */
    public int seedDwlPanoramicCatalog(String namespaceId, String operator) {
        String ns = normNs(namespaceId);
        List<FrontendApp> seeds = List.of(
                seed(ns, "dwl_app-main", "主基座与租户工作台", "QIANKUN_MICRO_APP", "https://admin.example.com/", "/", "http://nginx-main-web-pc:80/", "dwl-gateway,dwl-auth,dwl-system"),
                seed(ns, "dwl_app-system", "系统管理中心", "QIANKUN_MICRO_APP", "/dwl_app-system/", "/app-system", "http://dwl-system-web-pc:80/", "dwl-system"),
                seed(ns, "dwl_app-ops", "平台租户运营中心", "QIANKUN_MICRO_APP", "/dwl_app-ops/", "/app-ops", "http://dwl-ops-web-pc:80/", "dwl-system,dwl-gateway"),
                seed(ns, "dwl_app-flow", "流程审批中心", "QIANKUN_MICRO_APP", "/dwl_app-flow/", "/app-flow", "http://dwl-flow-web-pc:80/", "dwl-flow"),
                seed(ns, "dwl_app-comm", "通信与门户运营", "QIANKUN_MICRO_APP", "/dwl_app-comm/", "/app-comm", "http://dwl-comm-web-pc:80/", "dwl-comm"),
                seed(ns, "dwl_app-ai", "AI 能力与知识库中心", "QIANKUN_MICRO_APP", "/dwl_app-ai/", "/app-ai", "http://dwl-ai-web-pc:80/", "dwl-ai"),
                seed(ns, "dwl_app-finance", "智能财务中心", "QIANKUN_MICRO_APP", "/dwl_app-finance/", "/app-finance", "http://dwl-finance-web-pc:80/", "dwl-finance,dwl-payment"),
                seed(ns, "dwl_app-iot", "物联网测控中心", "QIANKUN_MICRO_APP", "/dwl_app-iot/", "/app-iot", "http://dwl-iot-web-pc:80/", "dwl-iot"),
                seed(ns, "dwl_app-irrigation", "灌区信息化中心", "QIANKUN_MICRO_APP", "/dwl_app-irrigation/", "/app-irrigation", "http://dwl-irrigation-web-pc:80/", "dwl-irrigation"),
                seed(ns, "dwl_app-wms", "智能供销采一体化", "QIANKUN_MICRO_APP", "/dwl_app-wms/", "/app-wms", "http://dwl-wms-web-pc:80/", "dwl-wms"),
                seed(ns, "dwl_app-jx3", "剑网3运营后台", "QIANKUN_MICRO_APP", "/dwl_app-jx3/", "/app-jx3", "http://dwl-jx3-web-pc:80/", "dwl-jx3"),
                seed(ns, "dwl_app-mall", "预定自提商城后台", "QIANKUN_MICRO_APP", "/dwl_app-mall/", "/app-mall", "http://dwl-mall-web-pc:80/", "dwl-mall,dwl-payment"),
                seed(ns, "dwl_app-screen", "数字孪生值班大屏", "QIANKUN_MICRO_APP", "/dwl_app-screen/", "/app-screen", "http://dwl-screen-web-pc:80/", "dwl-iot,dwl-irrigation"),
                seed(ns, "dwl-website", "多网联官网门户 (Nuxt 4)", "STANDALONE_WEB", "https://www.duowanglian.cn/", "/", "http://dwl-website:80/", "dwl-comm"),
                seed(ns, "dwl-registry-console", "注册与配置中心控制台", "STANDALONE_WEB", "https://registry.example.com/", "/", "http://dwl-registry-console:80/", "dwl-registry"),
                seed(ns, "dwl-jx3-site", "剑网3侠士独立站 H5", "H5_APP", "https://jx3phb.duowanglian.cn/", "/", "http://dwl-jx3-site:80/", "dwl-jx3"),
                seed(ns, "dwl-mall-customer-h5", "商城客户端预定 H5", "H5_APP", "https://mall.duowanglian.cn/", "/", "http://dwl-mall-customer-h5:80/", "dwl-mall"),
                seed(ns, "dwl-mall-merchant-h5", "商城商户端核销 H5", "H5_APP", "https://merchant.duowanglian.cn/", "/", "http://dwl-mall-merchant-h5:80/", "dwl-mall")
        );
        int cnt = 0;
        for (FrontendApp app : seeds) {
            upsert(app, operator);
            cnt++;
        }
        return cnt;
    }

    public int countApps() {
        return listApps(null, null, null).size();
    }

    public int countHealthyApps() {
        return (int) listApps(null, null, null).stream().filter(a -> "HEALTHY".equals(a.getHealthStatus())).count();
    }

    private FrontendApp updateProbeResult(FrontendApp app, String status, int latencyMs, int httpStatus, String err) {
        String safeErr = err == null ? "" : (err.length() > 480 ? err.substring(0, 480) : err);
        LocalDateTime now = LocalDateTime.now();
        if (dbReady) {
            jdbc.update("UPDATE dwl_registry.reg_frontend_app SET health_status=?, last_latency_ms=?, last_http_status=?, last_check_time=CURRENT_TIMESTAMP, last_error=? WHERE namespace_id=? AND app_code=?",
                    status, latencyMs, httpStatus, safeErr, app.getNamespaceId(), app.getAppCode());
            return enrichUpstream(findByCode(app.getNamespaceId(), app.getAppCode()));
        }
        FrontendApp updated = app.toBuilder()
                .healthStatus(status).lastLatencyMs(latencyMs).lastHttpStatus(httpStatus)
                .lastCheckTime(now).lastError(safeErr).build();
        memApps.put(app.getNamespaceId() + "@@" + app.getAppCode(), updated);
        return enrichUpstream(updated);
    }

    private FrontendApp enrichUpstream(FrontendApp app) {
        if (app == null) return null;
        List<String> summary = new ArrayList<>();
        if (app.getUpstreamServices() != null && !app.getUpstreamServices().isBlank()) {
            for (String svc : app.getUpstreamServices().split(",")) {
                String s = svc.trim();
                if (s.isEmpty()) continue;
                ServiceSnapshot snap = instanceStore.getSnapshot(app.getNamespaceId(), "DEFAULT_GROUP", s, false);
                summary.add(s + "(" + snap.getHealthyCount() + "/" + snap.getTotalCount() + ")");
            }
        }
        app.setUpstreamSummary(summary);
        return app;
    }

    static boolean matchGrayTenant(String grayRules, String tenantCode) {
        if (grayRules == null || grayRules.isBlank() || tenantCode == null || tenantCode.isBlank()) {
            return false;
        }
        String t = tenantCode.trim().toLowerCase();
        return Arrays.stream(grayRules.split("[,\\s;]+"))
                .map(s -> s.trim().toLowerCase())
                .anyMatch(rule -> rule.equals("*") || rule.equals(t) || rule.equals("tenant:" + t));
    }

    /** SSRF 守卫：禁止探测云元数据 IP 与链路本地地址（允许 K8s 内网 Service 名与合规 HTTP/HTTPS）。 */
    static void validateProbeUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                throw new IllegalArgumentException("健康检查地址仅允许 http/https 协议");
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw new IllegalArgumentException("健康检查地址缺少主机名");
            }
            String lower = host.toLowerCase();
            if (lower.equals("169.254.169.254") || lower.startsWith("169.254.")
                    || lower.equals("metadata.google.internal") || lower.equals("100.100.100.200")) {
                throw new IllegalArgumentException("禁止探测云元数据敏感地址: " + host);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("非法的健康检查 URL: " + url);
        }
    }

    private static FrontendApp seed(String ns, String code, String name, String type,
                                    String entry, String rule, String health, String upstreams) {
        return FrontendApp.builder()
                .namespaceId(ns).appCode(code).appName(name).appType(type)
                .entryUrl(entry).activeRule(rule).healthUrl(health)
                .version("live").upstreamServices(upstreams).enabled(true)
                .description("DWL 全景前端纳管实例").build();
    }

    private static FrontendApp mapApp(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp checkTs = rs.getTimestamp("last_check_time");
        Timestamp updTs = rs.getTimestamp("update_time");
        return FrontendApp.builder()
                .id(rs.getLong("id"))
                .namespaceId(rs.getString("namespace_id"))
                .appCode(rs.getString("app_code"))
                .appName(rs.getString("app_name"))
                .appType(rs.getString("app_type"))
                .entryUrl(rs.getString("entry_url"))
                .activeRule(rs.getString("active_rule"))
                .healthUrl(rs.getString("health_url"))
                .version(rs.getString("version"))
                .grayVersion(rs.getString("gray_version"))
                .grayEntryUrl(rs.getString("gray_entry_url"))
                .grayRules(rs.getString("gray_rules"))
                .upstreamServices(rs.getString("upstream_services"))
                .enabled(rs.getBoolean("enabled"))
                .healthStatus(rs.getString("health_status"))
                .lastLatencyMs(rs.getInt("last_latency_ms"))
                .lastHttpStatus(rs.getInt("last_http_status"))
                .lastCheckTime(checkTs == null ? null : checkTs.toLocalDateTime())
                .lastError(rs.getString("last_error"))
                .description(rs.getString("description"))
                .updateBy(rs.getString("update_by"))
                .updateTime(updTs == null ? null : updTs.toLocalDateTime())
                .build();
    }

    private static String normNs(String ns) {
        return (ns == null || ns.isBlank()) ? "prod" : ns.trim();
    }

    private static String safeStr(String s) {
        return s == null ? "" : s.trim();
    }

    private static String safeStr(String s, String def) {
        return (s == null || s.isBlank()) ? def : s.trim();
    }
}
