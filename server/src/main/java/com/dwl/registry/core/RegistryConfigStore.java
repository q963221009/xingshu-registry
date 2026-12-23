package com.dwl.registry.core;

import com.dwl.registry.config.RegistryAdminAuthService;
import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.HubModels.ConfigGray;
import com.dwl.registry.security.RegistryPqcEnvelope;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * 配置中心引擎：PostgreSQL 强一致持久化 + Caffeine L1 热点缓存 + 全量历史回滚 + 敏感项脱敏预览。
 * <p>当未连接 PG 数据库（如纯单测或本地极简启动）时，自动平滑回退内存存储模式保证核心逻辑 100% 可用。</p>
 */
@Component
public class RegistryConfigStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryConfigStore.class);

    private static final Pattern SENSITIVE_LINE = Pattern.compile(
            "^(\\s*(?:-\\s+)?[\"]?[a-zA-Z0-9_.-]*(?:password|passwd|pwd|secret|token|private[-_]?key|access[-_]?key|app[-_]?secret|api[-_]?key|key[-_]?base64|signing[-_]?key|master[-_]?key|credential|salt|hmac|jwt|apiv3|mch[-_]?key)[a-zA-Z0-9_.-]*[\"]?\\s*[:=]\\s*)(.*)$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern URI_CREDENTIAL = Pattern.compile("([a-zA-Z][a-zA-Z0-9+.-]*://[^/\\s:@]*:)([^@\\s]+)(@)");

    private final RegistryProperties properties;
    private final RegistryMetrics metrics;
    private final RegistryWsSessionHub sessionHub;
    private final RegistryClusterSync clusterSync;
    private final JdbcTemplate jdbcTemplate;
    private final RegistryAdminAuthService authService;

    private volatile boolean dbReady = false;

    /** L1 热点配置缓存（读流量 99.9% 命中内存，零 PG IO） */
    private final Cache<String, ConfigEntry.Item> l1Cache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(10))
            .build();

    private static final int MAX_MEM_HISTORY_PER_KEY = 200;

    /** 无库降级内存存储（供离线/单元测试无缝运行） */
    private final ConcurrentHashMap<String, ConfigEntry.Item> memConfigs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConfigGray> memGrayConfigs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<ConfigEntry.History>> memHistory = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConfigEntry.Namespace> memNamespaces = new ConcurrentHashMap<>();
    private final AtomicLong memIdGen = new AtomicLong(1000L);

    @Autowired
    public RegistryConfigStore(RegistryProperties properties,
                               RegistryMetrics metrics,
                               RegistryWsSessionHub sessionHub,
                               RegistryClusterSync clusterSync,
                               ObjectProvider<JdbcTemplate> jdbcProvider,
                               ObjectProvider<RegistryAdminAuthService> authProvider) {
        this.properties = properties;
        this.metrics = metrics;
        this.sessionHub = sessionHub;
        this.clusterSync = clusterSync;
        this.jdbcTemplate = jdbcProvider.getIfAvailable();
        this.authService = authProvider == null ? null : authProvider.getIfAvailable();
        initDefaultMemNamespaces();
    }

    /** 兼容无容器单测构造 */
    public RegistryConfigStore(RegistryProperties properties,
                               RegistryMetrics metrics,
                               RegistryWsSessionHub sessionHub,
                               RegistryClusterSync clusterSync,
                               ObjectProvider<JdbcTemplate> jdbcProvider) {
        this(properties, metrics, sessionHub, clusterSync, jdbcProvider, null);
    }

    private void initDefaultMemNamespaces() {
        memNamespaces.put("public", ConfigEntry.Namespace.builder().id(1L).namespaceId("public").namespaceName("公共空间 (public)").description("默认公共命名空间").status(1).build());
        memNamespaces.put("dev", ConfigEntry.Namespace.builder().id(2L).namespaceId("dev").namespaceName("开发环境 (dev)").description("开发与联调环境").status(1).build());
        memNamespaces.put("prod", ConfigEntry.Namespace.builder().id(3L).namespaceId("prod").namespaceName("生产环境 (prod)").description("生产集群环境").status(1).build());
    }

    @PostConstruct
    public void init() {
        clusterSync.setConfigInvalidateHook(l1Cache::invalidate);
        if (jdbcTemplate == null) {
            log.info("[DWL-REG] 未配置 JdbcTemplate，配置中心以内存模式运行");
            return;
        }
        try {
            if (properties.isAutoInitSchema()) {
                ensureSchema();
            }
            jdbcTemplate.queryForObject("SELECT 1 FROM dwl_registry.reg_namespace LIMIT 1", Integer.class);
            dbReady = true;
            log.info("[DWL-REG] 配置中心 PostgreSQL 持久化就绪 (schema=dwl_registry)");
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG] PostgreSQL 暂不可达，配置中心自动降级为内存模式: {}", e.getMessage());
        }
    }

    private void ensureSchema() {
        jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dwl_registry.reg_namespace (
                    id BIGSERIAL PRIMARY KEY,
                    namespace_id VARCHAR(64) NOT NULL UNIQUE,
                    namespace_name VARCHAR(128) NOT NULL,
                    description VARCHAR(500) NOT NULL DEFAULT '',
                    status SMALLINT NOT NULL DEFAULT 1,
                    create_by VARCHAR(64) NOT NULL DEFAULT 'system',
                    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                    update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
                )""");
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dwl_registry.reg_config (
                    id BIGSERIAL PRIMARY KEY,
                    namespace_id VARCHAR(64) NOT NULL DEFAULT 'public',
                    group_name VARCHAR(128) NOT NULL DEFAULT 'DEFAULT_GROUP',
                    data_id VARCHAR(256) NOT NULL,
                    content TEXT NOT NULL DEFAULT '',
                    content_type VARCHAR(32) NOT NULL DEFAULT 'yaml',
                    md5 VARCHAR(64) NOT NULL DEFAULT '',
                    revision BIGINT NOT NULL DEFAULT 1,
                    encrypted BOOLEAN NOT NULL DEFAULT FALSE,
                    description VARCHAR(500) NOT NULL DEFAULT '',
                    gray_rules TEXT NOT NULL DEFAULT '',
                    create_by VARCHAR(64) NOT NULL DEFAULT 'system',
                    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                    update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE (namespace_id, group_name, data_id)
                )""");
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dwl_registry.reg_config_history (
                    id BIGSERIAL PRIMARY KEY,
                    config_id BIGINT NOT NULL DEFAULT 0,
                    namespace_id VARCHAR(64) NOT NULL DEFAULT 'public',
                    group_name VARCHAR(128) NOT NULL DEFAULT 'DEFAULT_GROUP',
                    data_id VARCHAR(256) NOT NULL,
                    content TEXT NOT NULL DEFAULT '',
                    content_type VARCHAR(32) NOT NULL DEFAULT 'yaml',
                    md5 VARCHAR(64) NOT NULL DEFAULT '',
                    revision BIGINT NOT NULL DEFAULT 1,
                    encrypted BOOLEAN NOT NULL DEFAULT FALSE,
                    op_type VARCHAR(32) NOT NULL DEFAULT 'PUBLISH',
                    change_summary VARCHAR(500) NOT NULL DEFAULT '',
                    operator VARCHAR(64) NOT NULL DEFAULT 'system',
                    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
                )""");
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dwl_registry.reg_config_gray (
                    id BIGSERIAL PRIMARY KEY,
                    namespace_id VARCHAR(64) NOT NULL DEFAULT 'public',
                    group_name VARCHAR(128) NOT NULL DEFAULT 'DEFAULT_GROUP',
                    data_id VARCHAR(256) NOT NULL,
                    gray_name VARCHAR(64) NOT NULL DEFAULT 'canary',
                    gray_rule_type VARCHAR(32) NOT NULL DEFAULT 'IP_OR_LANE',
                    gray_rule_expr TEXT NOT NULL DEFAULT '',
                    content TEXT NOT NULL DEFAULT '',
                    content_type VARCHAR(32) NOT NULL DEFAULT 'yaml',
                    md5 VARCHAR(64) NOT NULL DEFAULT '',
                    encrypted BOOLEAN NOT NULL DEFAULT FALSE,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE,
                    operator VARCHAR(64) NOT NULL DEFAULT 'system',
                    update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    CONSTRAINT uk_reg_config_gray UNIQUE (namespace_id, group_name, data_id)
                )""");
        jdbcTemplate.execute("""
                INSERT INTO dwl_registry.reg_namespace (namespace_id, namespace_name, description)
                VALUES ('public','公共空间 (public)','默认公共命名空间'),
                       ('dev','开发环境 (dev)','开发与联调环境'),
                       ('prod','生产环境 (prod)','生产集群环境')
                ON CONFLICT (namespace_id) DO NOTHING""");
    }

    /**
     * 客户端拉取配置（支持灰度命中）：若存在活跃灰度配置且 clientIp / lane / 百分比命中规则，则优先返回灰度内容。
     */
    public ConfigEntry.Item getConfigForClient(String namespaceId, String groupName, String dataId,
                                               String clientIp, String lane) {
        ConfigEntry.Item formal = getConfig(namespaceId, groupName, dataId);
        ConfigGray gray = getGrayConfig(namespaceId, groupName, dataId);
        if (gray != null && gray.isEnabled() && matchesGrayRule(gray, clientIp, lane)) {
            long rev = formal == null ? 1L : formal.getRevision();
            return ConfigEntry.Item.builder()
                    .id(formal == null ? gray.getId() : formal.getId())
                    .namespaceId(gray.getNamespaceId())
                    .groupName(gray.getGroupName())
                    .dataId(gray.getDataId())
                    .content(gray.getContent())
                    .contentType(gray.getContentType())
                    .md5(gray.getMd5())
                    .revision(rev)
                    .encrypted(gray.isEncrypted())
                    .hasGray(true)
                    .grayHit(true)
                    .grayName(gray.getGrayName())
                    .updateBy(gray.getOperator())
                    .updateTime(gray.getUpdateTime())
                    .build();
        }
        if (formal != null && gray != null && gray.isEnabled()) {
            // 返回浅拷贝，避免并发原地修改 l1Cache 中的共享实例导致灰度标记陈旧或竞态
            return ConfigEntry.Item.builder()
                    .id(formal.getId())
                    .namespaceId(formal.getNamespaceId())
                    .groupName(formal.getGroupName())
                    .dataId(formal.getDataId())
                    .content(formal.getContent())
                    .contentType(formal.getContentType())
                    .md5(formal.getMd5())
                    .revision(formal.getRevision())
                    .encrypted(formal.isEncrypted())
                    .description(formal.getDescription())
                    .grayRules(formal.getGrayRules())
                    .hasGray(true)
                    .grayHit(false)
                    .grayName(gray.getGrayName())
                    .createBy(formal.getCreateBy())
                    .createTime(formal.getCreateTime())
                    .updateBy(formal.getUpdateBy())
                    .updateTime(formal.getUpdateTime())
                    .build();
        }
        return formal;
    }

    public ConfigGray publishGrayConfig(String namespaceId, String groupName, String dataId,
                                        String grayName, String grayRuleType, String grayRuleExpr,
                                        String content, String contentType, String operator, boolean encrypted) {
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        if (did.isEmpty()) throw new IllegalArgumentException("dataId 不能为空");
        String gName = (grayName == null || grayName.isBlank()) ? "canary" : grayName.trim();
        String rType = (grayRuleType == null || grayRuleType.isBlank()) ? "IP_OR_LANE" : grayRuleType.trim().toUpperCase();
        String rExpr = grayRuleExpr == null ? "" : grayRuleExpr.trim();
        String body = content == null ? "" : content;
        String type = normalizeContentType(contentType, did);
        String op = (operator == null || operator.isBlank()) ? "ops-admin" : operator.trim();
        String md5 = md5Hex(body);
        String key = ConfigEntry.buildConfigKey(ns, grp, did);
        boolean usePqc = (encrypted || properties.isStrictPqcOnly()) && authService != null;
        String storedBody = usePqc ? authService.pqcEnvelope().seal(body, key + "@@gray") : body;
        LocalDateTime now = LocalDateTime.now();

        if (dbReady) {
            jdbcTemplate.update("""
                    INSERT INTO dwl_registry.reg_config_gray
                    (namespace_id, group_name, data_id, gray_name, gray_rule_type, gray_rule_expr,
                     content, content_type, md5, encrypted, enabled, operator, update_time)
                    VALUES (?,?,?,?,?,?,?,?,?,?,TRUE,?,CURRENT_TIMESTAMP)
                    ON CONFLICT (namespace_id, group_name, data_id) DO UPDATE SET
                        gray_name=EXCLUDED.gray_name, gray_rule_type=EXCLUDED.gray_rule_type,
                        gray_rule_expr=EXCLUDED.gray_rule_expr, content=EXCLUDED.content,
                        content_type=EXCLUDED.content_type, md5=EXCLUDED.md5,
                        encrypted=EXCLUDED.encrypted, enabled=TRUE, operator=EXCLUDED.operator,
                        update_time=CURRENT_TIMESTAMP""",
                    ns, grp, did, gName, rType, rExpr, storedBody, type, md5, usePqc, op);
        } else {
            memGrayConfigs.put(key, ConfigGray.builder()
                    .id(memIdGen.incrementAndGet()).namespaceId(ns).groupName(grp).dataId(did)
                    .grayName(gName).grayRuleType(rType).grayRuleExpr(rExpr)
                    .content(body).contentType(type).md5(md5).encrypted(usePqc).enabled(true)
                    .operator(op).updateTime(now).build());
        }
        l1Cache.invalidate(key);
        sessionHub.broadcastConfigChanged(ns, grp, did, md5, 0L);
        clusterSync.publishConfigChanged(ns, grp, did, md5, 0L);
        return getGrayConfig(ns, grp, did);
    }

    public ConfigGray getGrayConfig(String namespaceId, String groupName, String dataId) {
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        String key = ConfigEntry.buildConfigKey(ns, grp, did);
        if (dbReady) {
            List<ConfigGray> rows = jdbcTemplate.query(
                    "SELECT * FROM dwl_registry.reg_config_gray WHERE namespace_id=? AND group_name=? AND data_id=?",
                    (rs, i) -> {
                        Timestamp ut = rs.getTimestamp("update_time");
                        String raw = rs.getString("content");
                        boolean enc = rs.getBoolean("encrypted");
                        String plain = (enc && authService != null && RegistryPqcEnvelope.isEncrypted(raw))
                                ? authService.pqcEnvelope().open(raw, key + "@@gray") : raw;
                        return ConfigGray.builder()
                                .id(rs.getLong("id")).namespaceId(rs.getString("namespace_id"))
                                .groupName(rs.getString("group_name")).dataId(rs.getString("data_id"))
                                .grayName(rs.getString("gray_name")).grayRuleType(rs.getString("gray_rule_type"))
                                .grayRuleExpr(rs.getString("gray_rule_expr")).content(plain)
                                .contentType(rs.getString("content_type")).md5(rs.getString("md5"))
                                .encrypted(enc).enabled(rs.getBoolean("enabled"))
                                .operator(rs.getString("operator"))
                                .updateTime(ut == null ? null : ut.toLocalDateTime()).build();
                    }, ns, grp, did);
            return rows.isEmpty() ? null : rows.get(0);
        }
        return memGrayConfigs.get(key);
    }

    public boolean stopGrayConfig(String namespaceId, String groupName, String dataId) {
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        String key = ConfigEntry.buildConfigKey(ns, grp, did);
        boolean ok = dbReady
                ? jdbcTemplate.update("DELETE FROM dwl_registry.reg_config_gray WHERE namespace_id=? AND group_name=? AND data_id=?", ns, grp, did) > 0
                : memGrayConfigs.remove(key) != null;
        if (ok) {
            l1Cache.invalidate(key);
            ConfigEntry.Item formal = getConfig(ns, grp, did);
            if (formal != null) {
                sessionHub.broadcastConfigChanged(ns, grp, did, formal.getMd5(), formal.getRevision());
                clusterSync.publishConfigChanged(ns, grp, did, formal.getMd5(), formal.getRevision());
            }
        }
        return ok;
    }

    public ConfigEntry.Item promoteGrayToFormal(String namespaceId, String groupName, String dataId, String operator) {
        ConfigGray gray = getGrayConfig(namespaceId, groupName, dataId);
        if (gray == null) {
            throw new IllegalArgumentException("当前配置不存在活跃灰度版本: " + dataId);
        }
        ConfigEntry.Item formal = publishConfig(
                gray.getNamespaceId(), gray.getGroupName(), gray.getDataId(),
                gray.getContent(), gray.getContentType(), "",
                "灰度版本 [" + gray.getGrayName() + "] 一键转全量发布",
                operator, gray.isEncrypted());
        stopGrayConfig(gray.getNamespaceId(), gray.getGroupName(), gray.getDataId());
        return formal;
    }

    public boolean hasActiveGray(String namespaceId, String groupName, String dataId) {
        ConfigGray g = getGrayConfig(namespaceId, groupName, dataId);
        return g != null && g.isEnabled();
    }

    private static boolean matchesGrayRule(ConfigGray gray, String clientIp, String lane) {
        String expr = gray.getGrayRuleExpr() == null ? "" : gray.getGrayRuleExpr().trim();
        if (expr.isEmpty()) return false;
        String ip = clientIp == null ? "" : clientIp.trim();
        String ln = lane == null ? "" : lane.trim().toLowerCase();
        if ("PERCENTAGE".equalsIgnoreCase(gray.getGrayRuleType()) || expr.toLowerCase().startsWith("percentage:")) {
            try {
                int pct = Integer.parseInt(expr.replaceAll("[^0-9]", ""));
                String seed = !ip.isEmpty() ? ip : (!ln.isEmpty() ? ln : "anon");
                return RegistryFeatureFlagStore.computeBucket(gray.getDataId(), seed) < Math.max(0, Math.min(100, pct));
            } catch (Exception e) {
                return false;
            }
        }
        for (String tok : expr.split("[,;\\s]+")) {
            String t = tok.trim();
            if (t.isEmpty()) continue;
            if (t.equals("*")) return true;
            if (!ip.isEmpty() && (t.equals(ip) || t.equalsIgnoreCase("ip:" + ip))) return true;
            if (!ln.isEmpty() && (t.equalsIgnoreCase(ln) || t.equalsIgnoreCase("lane:" + ln) || t.equalsIgnoreCase("tag:" + ln))) return true;
        }
        return false;
    }

    public ConfigEntry.Item getConfig(String namespaceId, String groupName, String dataId) {
        metrics.incConfigRead();
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        String key = ConfigEntry.buildConfigKey(ns, grp, did);

        ConfigEntry.Item cached = l1Cache.getIfPresent(key);
        if (cached != null) {
            return cached;
        }
        ConfigEntry.Item loaded = dbReady ? queryDbConfig(ns, grp, did) : memConfigs.get(key);
        if (loaded != null) {
            l1Cache.put(key, loaded);
        }
        return loaded;
    }

    public ConfigEntry.Item publishConfig(String namespaceId, String groupName, String dataId,
                                          String content, String contentType, String description,
                                          String changeSummary, String operator) {
        return publishConfig(namespaceId, groupName, dataId, content, contentType, description, changeSummary, operator, false);
    }

    public ConfigEntry.Item publishConfig(String namespaceId, String groupName, String dataId,
                                          String content, String contentType, String description,
                                          String changeSummary, String operator, boolean encrypted) {
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        if (did.isEmpty()) {
            throw new IllegalArgumentException("dataId 不能为空");
        }
        String body = content == null ? "" : content;
        String type = normalizeContentType(contentType, did);
        String op = (operator == null || operator.isBlank()) ? "ops-admin" : operator.trim();
        String summary = changeSummary == null ? "" : changeSummary.trim();
        String desc = description == null ? "" : description.trim();
        String md5 = md5Hex(body);
        String key = ConfigEntry.buildConfigKey(ns, grp, did);
        LocalDateTime now = LocalDateTime.now();

        boolean usePqc = (encrypted || properties.isStrictPqcOnly()) && authService != null;
        String storedBody = usePqc ? authService.pqcEnvelope().seal(body, key) : body;

        ConfigEntry.Item saved;
        if (dbReady) {
            saved = publishToDb(ns, grp, did, storedBody, type, md5, desc, summary, op, "PUBLISH", usePqc);
        } else {
            ConfigEntry.Item prev = memConfigs.get(key);
            long rev = prev == null ? 1L : prev.getRevision() + 1L;
            long id = prev == null ? memIdGen.incrementAndGet() : prev.getId();
            saved = ConfigEntry.Item.builder()
                    .id(id)
                    .namespaceId(ns)
                    .groupName(grp)
                    .dataId(did)
                    .content(body)
                    .contentType(type)
                    .md5(md5)
                    .revision(rev)
                    .encrypted(usePqc)
                    .description(desc)
                    .createBy(prev == null ? op : prev.getCreateBy())
                    .createTime(prev == null ? now : prev.getCreateTime())
                    .updateBy(op)
                    .updateTime(now)
                    .build();
            memConfigs.put(key, saved);
            CopyOnWriteArrayList<ConfigEntry.History> histList =
                    memHistory.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>());
            histList.add(0, ConfigEntry.History.builder()
                    .id(memIdGen.incrementAndGet())
                    .configId(id)
                    .namespaceId(ns)
                    .groupName(grp)
                    .dataId(did)
                    .content(body)
                    .contentType(type)
                    .md5(md5)
                    .revision(rev)
                    .encrypted(usePqc)
                    .opType("PUBLISH")
                    .changeSummary(summary)
                    .operator(op)
                    .createTime(now)
                    .build());
            while (histList.size() > MAX_MEM_HISTORY_PER_KEY) {
                histList.remove(histList.size() - 1);
            }
        }

        l1Cache.put(key, saved);
        metrics.incConfigPublish();
        sessionHub.broadcastConfigChanged(ns, grp, did, saved.getMd5(), saved.getRevision());
        clusterSync.publishConfigChanged(ns, grp, did, saved.getMd5(), saved.getRevision());
        return saved;
    }

    public boolean deleteConfig(String namespaceId, String groupName, String dataId, String operator) {
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        String key = ConfigEntry.buildConfigKey(ns, grp, did);
        String op = (operator == null || operator.isBlank()) ? "ops-admin" : operator.trim();

        ConfigEntry.Item prev = getConfig(ns, grp, did);
        if (prev == null) return false;

        if (dbReady) {
            // 修复高危安全缺陷：prev 经 L1 缓存返回的是明文，删除写入历史表前若为加密配置必须重新 PQC 密封落库
            String historyContent = (prev.isEncrypted() && authService != null)
                    ? authService.pqcEnvelope().seal(prev.getContent(), key)
                    : prev.getContent();
            jdbcTemplate.update(
                    "INSERT INTO dwl_registry.reg_config_history (config_id, namespace_id, group_name, data_id, content, content_type, md5, revision, encrypted, op_type, change_summary, operator) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                    prev.getId(), ns, grp, did, historyContent, prev.getContentType(), prev.getMd5(), prev.getRevision(), prev.isEncrypted(), "DELETE", "删除配置", op
            );
            jdbcTemplate.update("DELETE FROM dwl_registry.reg_config WHERE namespace_id=? AND group_name=? AND data_id=?", ns, grp, did);
            // 同步清理可能残留的活跃灰度记录，避免正式配置删除后幽灵灰度继续下发
            jdbcTemplate.update("DELETE FROM dwl_registry.reg_config_gray WHERE namespace_id=? AND group_name=? AND data_id=?", ns, grp, did);
        } else {
            memConfigs.remove(key);
            memGrayConfigs.remove(key);
        }
        l1Cache.invalidate(key);
        sessionHub.broadcastConfigChanged(ns, grp, did, "", prev.getRevision() + 1L);
        clusterSync.publishConfigChanged(ns, grp, did, "", prev.getRevision() + 1L);
        return true;
    }

    public ConfigEntry.Item rollbackConfig(String namespaceId, String groupName, String dataId, long targetRevision, String operator) {
        List<ConfigEntry.History> list = listHistory(namespaceId, groupName, dataId, 100);
        ConfigEntry.History hit = list.stream().filter(h -> h.getRevision() == targetRevision).findFirst().orElse(null);
        if (hit == null) {
            throw new IllegalArgumentException("未找到历史版本 revision=" + targetRevision);
        }
        return publishConfig(namespaceId, groupName, dataId, hit.getContent(), hit.getContentType(),
                "", "回滚至历史版本 v" + targetRevision, operator, hit.isEncrypted());
    }

    public List<ConfigEntry.Item> listConfigs(String namespaceId, String groupName, String keyword, boolean maskSensitive) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? null : namespaceId.trim();
        String grp = (groupName == null || groupName.isBlank()) ? null : groupName.trim();
        String kw = (keyword == null || keyword.isBlank()) ? null : keyword.trim().toLowerCase();

        List<ConfigEntry.Item> raw;
        if (dbReady) {
            StringBuilder sql = new StringBuilder("SELECT id,namespace_id,group_name,data_id,content,content_type,md5,revision,encrypted,description,gray_rules,create_by,create_time,update_by,update_time FROM dwl_registry.reg_config WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (ns != null) { sql.append(" AND namespace_id=?"); args.add(ns); }
            if (grp != null) { sql.append(" AND group_name=?"); args.add(grp); }
            if (kw != null) { sql.append(" AND LOWER(data_id) LIKE ?"); args.add("%" + kw + "%"); }
            sql.append(" ORDER BY data_id ASC");
            raw = jdbcTemplate.query(sql.toString(), (rs, i) -> mapItem(rs), args.toArray());
        } else {
            raw = new ArrayList<>();
            for (ConfigEntry.Item item : memConfigs.values()) {
                if (ns != null && !ns.equals(item.getNamespaceId())) continue;
                if (grp != null && !grp.equals(item.getGroupName())) continue;
                if (kw != null && !item.getDataId().toLowerCase().contains(kw)) continue;
                raw.add(item);
            }
            raw.sort(Comparator.comparing(ConfigEntry.Item::getDataId));
        }

        if (!maskSensitive) {
            return raw;
        }
        List<ConfigEntry.Item> masked = new ArrayList<>(raw.size());
        for (ConfigEntry.Item it : raw) {
            masked.add(ConfigEntry.Item.builder()
                    .id(it.getId()).namespaceId(it.getNamespaceId()).groupName(it.getGroupName())
                    .dataId(it.getDataId()).content(maskSensitiveText(it.getContent()))
                    .contentType(it.getContentType()).md5(it.getMd5()).revision(it.getRevision())
                    .encrypted(it.isEncrypted()).description(it.getDescription()).grayRules(it.getGrayRules())
                    .createBy(it.getCreateBy()).createTime(it.getCreateTime())
                    .updateBy(it.getUpdateBy()).updateTime(it.getUpdateTime())
                    .build());
        }
        return masked;
    }

    public List<ConfigEntry.History> listHistory(String namespaceId, String groupName, String dataId, int limit) {
        String ns = normNs(namespaceId);
        String grp = normGrp(groupName);
        String did = dataId == null ? "" : dataId.trim();
        int cap = Math.max(1, Math.min(limit, 100));
        if (dbReady) {
            return jdbcTemplate.query(
                    "SELECT id,config_id,namespace_id,group_name,data_id,content,content_type,md5,revision,encrypted,op_type,change_summary,operator,create_time FROM dwl_registry.reg_config_history WHERE namespace_id=? AND group_name=? AND data_id=? ORDER BY id DESC LIMIT ?",
                    (rs, i) -> {
                        String rawContent = rs.getString("content");
                        String hNs = rs.getString("namespace_id");
                        String hGrp = rs.getString("group_name");
                        String hDid = rs.getString("data_id");
                        boolean enc = rs.getBoolean("encrypted");
                        String plain = openIfEncrypted(rawContent, ConfigEntry.buildConfigKey(hNs, hGrp, hDid));
                        return ConfigEntry.History.builder()
                                .id(rs.getLong("id"))
                                .configId(rs.getLong("config_id"))
                                .namespaceId(hNs)
                                .groupName(hGrp)
                                .dataId(hDid)
                                .content(plain)
                                .contentType(rs.getString("content_type"))
                                .md5(rs.getString("md5"))
                                .revision(rs.getLong("revision"))
                                .encrypted(enc)
                                .opType(rs.getString("op_type"))
                                .changeSummary(rs.getString("change_summary"))
                                .operator(rs.getString("operator"))
                                .createTime(toLdt(rs.getTimestamp("create_time")))
                                .build();
                    },
                    ns, grp, did, cap
            );
        }
        List<ConfigEntry.History> hist = memHistory.get(ConfigEntry.buildConfigKey(ns, grp, did));
        if (hist == null || hist.isEmpty()) {
            return List.of();
        }
        return hist.subList(0, Math.min(cap, hist.size()));
    }

    public List<ConfigEntry.Namespace> listNamespaces(RegistryInstanceStore instanceStore) {
        List<ConfigEntry.Namespace> list;
        if (dbReady) {
            list = jdbcTemplate.query(
                    "SELECT n.id,n.namespace_id,n.namespace_name,n.description,n.status,(SELECT COUNT(1) FROM dwl_registry.reg_config c WHERE c.namespace_id=n.namespace_id) AS cfg_cnt FROM dwl_registry.reg_namespace n ORDER BY n.id ASC",
                    (rs, i) -> ConfigEntry.Namespace.builder()
                            .id(rs.getLong("id"))
                            .namespaceId(rs.getString("namespace_id"))
                            .namespaceName(rs.getString("namespace_name"))
                            .description(rs.getString("description"))
                            .status(rs.getInt("status"))
                            .configCount(rs.getLong("cfg_cnt"))
                            .build()
            );
        } else {
            list = new ArrayList<>(memNamespaces.values());
            list.sort(Comparator.comparingLong(ConfigEntry.Namespace::getId));
            for (ConfigEntry.Namespace ns : list) {
                long cfgCnt = memConfigs.values().stream().filter(c -> ns.getNamespaceId().equals(c.getNamespaceId())).count();
                ns.setConfigCount(cfgCnt);
            }
        }
        for (ConfigEntry.Namespace ns : list) {
            ns.setServiceCount(instanceStore.countServicesByNamespace(ns.getNamespaceId()));
        }
        return list;
    }

    public ConfigEntry.Namespace createNamespace(String namespaceId, String namespaceName, String description) {
        String id = namespaceId == null ? "" : namespaceId.trim();
        String name = namespaceName == null ? "" : namespaceName.trim();
        if (id.isEmpty() || name.isEmpty()) {
            throw new IllegalArgumentException("namespaceId 与 namespaceName 不能为空");
        }
        String desc = description == null ? "" : description.trim();
        if (dbReady) {
            jdbcTemplate.update(
                    "INSERT INTO dwl_registry.reg_namespace (namespace_id, namespace_name, description) VALUES (?,?,?) ON CONFLICT (namespace_id) DO UPDATE SET namespace_name=EXCLUDED.namespace_name, description=EXCLUDED.description, update_time=CURRENT_TIMESTAMP",
                    id, name, desc
            );
        } else {
            memNamespaces.put(id, ConfigEntry.Namespace.builder()
                    .id(memIdGen.incrementAndGet()).namespaceId(id).namespaceName(name).description(desc).status(1).build());
        }
        return ConfigEntry.Namespace.builder().namespaceId(id).namespaceName(name).description(desc).status(1).build();
    }

    public boolean deleteNamespace(String namespaceId, RegistryInstanceStore instanceStore) {
        String id = namespaceId == null ? "" : namespaceId.trim();
        if (id.isEmpty()) {
            throw new IllegalArgumentException("namespaceId 不能为空");
        }
        if ("public".equals(id) || "dev".equals(id) || "prod".equals(id)) {
            throw new IllegalArgumentException("内置默认命名空间不允许删除: " + id);
        }
        if (instanceStore != null && instanceStore.countServicesByNamespace(id) > 0) {
            throw new IllegalArgumentException("该命名空间下仍有在线服务，无法删除: " + id);
        }
        if (dbReady) {
            Integer cfgCnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM dwl_registry.reg_config WHERE namespace_id=?", Integer.class, id);
            if (cfgCnt != null && cfgCnt > 0) {
                throw new IllegalArgumentException("该命名空间下仍有 " + cfgCnt + " 项配置，请先清空后再删除");
            }
            return jdbcTemplate.update("DELETE FROM dwl_registry.reg_namespace WHERE namespace_id=?", id) > 0;
        }
        long cfgCnt = memConfigs.values().stream().filter(c -> id.equals(c.getNamespaceId())).count();
        if (cfgCnt > 0) {
            throw new IllegalArgumentException("该命名空间下仍有 " + cfgCnt + " 项配置，请先清空后再删除");
        }
        return memNamespaces.remove(id) != null;
    }

    public int countConfigs() {
        if (dbReady) {
            Integer c = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM dwl_registry.reg_config", Integer.class);
            return c == null ? 0 : c;
        }
        return memConfigs.size();
    }

    public int countEncryptedConfigs() {
        if (dbReady) {
            Integer c = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM dwl_registry.reg_config WHERE encrypted=TRUE", Integer.class);
            return c == null ? 0 : c;
        }
        return (int) memConfigs.values().stream().filter(ConfigEntry.Item::isEncrypted).count();
    }

    public boolean isDbReady() {
        return dbReady;
    }

    private ConfigEntry.Item queryDbConfig(String ns, String grp, String did) {
        List<ConfigEntry.Item> rows = jdbcTemplate.query(
                "SELECT id,namespace_id,group_name,data_id,content,content_type,md5,revision,encrypted,description,gray_rules,create_by,create_time,update_by,update_time FROM dwl_registry.reg_config WHERE namespace_id=? AND group_name=? AND data_id=?",
                (rs, i) -> mapItem(rs), ns, grp, did
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    private ConfigEntry.Item publishToDb(String ns, String grp, String did, String storedContent, String type,
                                         String md5, String desc, String summary, String operator, String opType, boolean encrypted) {
        // 原子 UPSERT 消除并发首次发布时的唯一键冲突竞态
        jdbcTemplate.update("""
                INSERT INTO dwl_registry.reg_config
                    (namespace_id, group_name, data_id, content, content_type, md5, revision, encrypted, description, create_by, update_by)
                VALUES (?,?,?,?,?,?,1,?,?,?,?)
                ON CONFLICT (namespace_id, group_name, data_id) DO UPDATE SET
                    content=EXCLUDED.content,
                    content_type=EXCLUDED.content_type,
                    md5=EXCLUDED.md5,
                    revision=dwl_registry.reg_config.revision + 1,
                    encrypted=EXCLUDED.encrypted,
                    description=CASE WHEN EXCLUDED.description <> '' THEN EXCLUDED.description ELSE dwl_registry.reg_config.description END,
                    update_by=EXCLUDED.update_by,
                    update_time=CURRENT_TIMESTAMP""",
                ns, grp, did, storedContent, type, md5, encrypted, desc, operator, operator
        );
        ConfigEntry.Item current = queryDbConfig(ns, grp, did);
        long cid = current != null && current.getId() != null ? current.getId() : 0L;
        long rev = current != null ? current.getRevision() : 1L;
        jdbcTemplate.update(
                "INSERT INTO dwl_registry.reg_config_history (config_id, namespace_id, group_name, data_id, content, content_type, md5, revision, encrypted, op_type, change_summary, operator) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                cid, ns, grp, did, storedContent, type, md5, rev, encrypted, opType, summary, operator
        );
        return current;
    }

    private ConfigEntry.Item mapItem(java.sql.ResultSet rs) throws java.sql.SQLException {
        String ns = rs.getString("namespace_id");
        String grp = rs.getString("group_name");
        String did = rs.getString("data_id");
        String raw = rs.getString("content");
        String plain = openIfEncrypted(raw, ConfigEntry.buildConfigKey(ns, grp, did));
        return ConfigEntry.Item.builder()
                .id(rs.getLong("id"))
                .namespaceId(ns)
                .groupName(grp)
                .dataId(did)
                .content(plain)
                .contentType(rs.getString("content_type"))
                .md5(rs.getString("md5"))
                .revision(rs.getLong("revision"))
                .encrypted(rs.getBoolean("encrypted"))
                .description(rs.getString("description"))
                .grayRules(rs.getString("gray_rules"))
                .createBy(rs.getString("create_by"))
                .createTime(toLdt(rs.getTimestamp("create_time")))
                .updateBy(rs.getString("update_by"))
                .updateTime(toLdt(rs.getTimestamp("update_time")))
                .build();
    }

    private String openIfEncrypted(String raw, String aad) {
        if (raw == null || !RegistryPqcEnvelope.isEncrypted(raw) || authService == null) {
            return raw;
        }
        try {
            return authService.pqcEnvelope().open(raw, aad, properties.isStrictPqcOnly());
        } catch (Exception e) {
            log.warn("[DWL-REG][PQC] 解封加密配置失败 aad={}: {}", aad, e.getMessage());
            return raw;
        }
    }

    private static LocalDateTime toLdt(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }

    /**
     * 敏感字段脱敏预览（与 OpsMiddlewareControlService 保持同等安全强度）。
     */
    public static String maskSensitiveText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String[] lines = raw.split("\\r?\\n", -1);
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            var m = SENSITIVE_LINE.matcher(line);
            if (m.matches()) {
                String val = m.group(2).trim();
                if (val.isEmpty() || val.startsWith("#")) {
                    sb.append(line);
                } else {
                    sb.append(m.group(1)).append("\"<REDACTED_BY_DWL_REGISTRY>\"");
                }
            } else {
                sb.append(URI_CREDENTIAL.matcher(line).replaceAll("$1<REDACTED>$3"));
            }
            if (i < lines.length - 1) sb.append('\n');
        }
        return sb.toString();
    }

    public static String md5Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            return HexFormat.of().formatHex(md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    public static String normalizeContentType(String contentType, String dataId) {
        if (contentType == null || contentType.isBlank()) {
            return inferContentType(dataId == null ? "" : dataId);
        }
        String lower = contentType.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (lower) {
            case "yml", "yaml" -> "yaml";
            case "json" -> "json";
            case "properties", "prop", "env", "conf", "cfg" -> "properties";
            case "xml", "xsd", "xsl", "pom" -> "xml";
            case "toml" -> "toml";
            case "ini", "cnf" -> "ini";
            case "html", "htm" -> "html";
            case "text", "txt", "md", "sh", "sql" -> "text";
            default -> lower;
        };
    }

    public static String inferContentType(String dataId) {
        String lower = (dataId == null ? "" : dataId).trim().toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".yml") || lower.endsWith(".yaml")) return "yaml";
        if (lower.endsWith(".json")) return "json";
        if (lower.endsWith(".properties") || lower.endsWith(".env") || lower.endsWith(".conf") || lower.endsWith(".cfg")) return "properties";
        if (lower.endsWith(".xml") || lower.endsWith(".xsd") || lower.endsWith(".xsl") || lower.endsWith(".pom")) return "xml";
        if (lower.endsWith(".toml")) return "toml";
        if (lower.endsWith(".ini") || lower.endsWith(".cnf")) return "ini";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "html";
        if (lower.endsWith(".txt") || lower.endsWith(".text") || lower.endsWith(".md") || lower.endsWith(".sh") || lower.endsWith(".sql")) return "text";
        return "yaml";
    }

    private static String normNs(String ns) {
        return (ns == null || ns.isBlank()) ? "public" : ns.trim();
    }

    private static String normGrp(String grp) {
        return (grp == null || grp.isBlank()) ? "DEFAULT_GROUP" : grp.trim();
    }
}
