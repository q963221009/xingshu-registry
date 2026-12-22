package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.HubModels.FeatureFlag;
import com.dwl.registry.model.HubModels.FlagEvaluationResult;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * CNCF OpenFeature 标准兼容特性开关与渐进式放量引擎：
 * <ul>
 *   <li>支持 BOOLEAN / STRING / NUMBER / JSON 四类多变体开关；</li>
 *   <li>支持有序条件规则（EQUALS / IN / CONTAINS / PREFIX）与确定性 SHA-256 百分比分桶（同一 targetingKey 永远命中同一放量桶）；</li>
 *   <li>统一服务后端微服务与前端微应用，实现代码发布与业务放量解耦。</li>
 * </ul>
 */
@Component
public class RegistryFeatureFlagStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryFeatureFlagStore.class);

    private final RegistryProperties props;
    private final RegistryTimelineStore timelineStore;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    private volatile boolean dbReady = false;
    private final ConcurrentHashMap<String, FeatureFlag> memFlags = new ConcurrentHashMap<>();
    private final AtomicLong memIdGen = new AtomicLong(1L);

    public RegistryFeatureFlagStore(RegistryProperties props,
                                    ObjectProvider<RegistryTimelineStore> timelineProvider,
                                    ObjectProvider<JdbcTemplate> jdbcProvider,
                                    ObjectMapper mapper) {
        this.props = props;
        this.timelineStore = timelineProvider == null ? null : timelineProvider.getIfAvailable();
        this.jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() {
        if (jdbc == null) return;
        try {
            if (props.isAutoInitSchema()) {
                jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                jdbc.execute("""
                        CREATE TABLE IF NOT EXISTS dwl_registry.reg_feature_flag (
                            id BIGSERIAL PRIMARY KEY,
                            namespace_id VARCHAR(64) NOT NULL DEFAULT 'prod',
                            flag_key VARCHAR(128) NOT NULL,
                            flag_name VARCHAR(160) NOT NULL,
                            value_type VARCHAR(24) NOT NULL DEFAULT 'BOOLEAN',
                            default_variant VARCHAR(64) NOT NULL DEFAULT 'off',
                            variants_json TEXT NOT NULL DEFAULT '{"on":true,"off":false}',
                            rules_json TEXT NOT NULL DEFAULT '[]',
                            rollout_percent INT NOT NULL DEFAULT 0,
                            linked_service VARCHAR(128) NOT NULL DEFAULT '',
                            enabled BOOLEAN NOT NULL DEFAULT TRUE,
                            revision BIGINT NOT NULL DEFAULT 1,
                            description VARCHAR(500) NOT NULL DEFAULT '',
                            update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                            update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                            CONSTRAINT uk_reg_feature_flag UNIQUE (namespace_id, flag_key)
                        )""");
            }
            dbReady = true;
        } catch (Exception e) {
            dbReady = false;
            log.warn("[DWL-REG][FLAGS] PostgreSQL 不可用，特性开关降级为内存存储: {}", e.getMessage());
        }
    }

    public FeatureFlag upsert(FeatureFlag req, String operator) {
        if (req == null || req.getFlagKey() == null || req.getFlagKey().isBlank()) {
            throw new IllegalArgumentException("特性开关键 flagKey 不能为空");
        }
        String ns = normNs(req.getNamespaceId());
        String key = req.getFlagKey().trim();
        String name = (req.getFlagName() == null || req.getFlagName().isBlank()) ? key : req.getFlagName().trim();
        String vType = (req.getValueType() == null || req.getValueType().isBlank()) ? "BOOLEAN" : req.getValueType().trim().toUpperCase();
        String defVar = (req.getDefaultVariant() == null || req.getDefaultVariant().isBlank()) ? "off" : req.getDefaultVariant().trim();
        String variantsJson = validateJson(req.getVariantsJson(), "{\"on\":true,\"off\":false}");
        String rulesJson = validateJson(req.getRulesJson(), "[]");
        int rollout = Math.max(0, Math.min(100, req.getRolloutPercent()));
        String op = (operator == null || operator.isBlank()) ? "system" : operator.trim();

        FeatureFlag existing = findByKey(ns, key);
        long nextRev = existing == null ? 1L : existing.getRevision() + 1L;

        if (dbReady) {
            jdbc.update("""
                    INSERT INTO dwl_registry.reg_feature_flag
                    (namespace_id, flag_key, flag_name, value_type, default_variant, variants_json, rules_json,
                     rollout_percent, linked_service, enabled, revision, description, update_by, update_time)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
                    ON CONFLICT (namespace_id, flag_key) DO UPDATE SET
                        flag_name=EXCLUDED.flag_name, value_type=EXCLUDED.value_type, default_variant=EXCLUDED.default_variant,
                        variants_json=EXCLUDED.variants_json, rules_json=EXCLUDED.rules_json,
                        rollout_percent=EXCLUDED.rollout_percent, linked_service=EXCLUDED.linked_service,
                        enabled=EXCLUDED.enabled, revision=dwl_registry.reg_feature_flag.revision + 1,
                        description=EXCLUDED.description, update_by=EXCLUDED.update_by, update_time=CURRENT_TIMESTAMP""",
                    ns, key, name, vType, defVar, variantsJson, rulesJson, rollout,
                    trim(req.getLinkedService()), req.isEnabled(), nextRev, trim(req.getDescription()), op);
            FeatureFlag saved = findByKey(ns, key);
            recordTimeline(ns, "FLAG_UPSERT", key, "INFO", op,
                    "发布特性开关 " + key + " (enabled=" + saved.isEnabled() + ", rollout=" + saved.getRolloutPercent() + "%, v" + saved.getRevision() + ")", saved);
            return saved;
        }

        FeatureFlag saved = FeatureFlag.builder()
                .id(existing != null ? existing.getId() : memIdGen.getAndIncrement())
                .namespaceId(ns).flagKey(key).flagName(name).valueType(vType)
                .defaultVariant(defVar).variantsJson(variantsJson).rulesJson(rulesJson)
                .rolloutPercent(rollout).linkedService(trim(req.getLinkedService()))
                .enabled(req.isEnabled()).revision(nextRev).description(trim(req.getDescription()))
                .updateBy(op).updateTime(LocalDateTime.now())
                .build();
        memFlags.put(ns + "@@" + key, saved);
        recordTimeline(ns, "FLAG_UPSERT", key, "INFO", op,
                "发布特性开关 " + key + " (enabled=" + saved.isEnabled() + ", rollout=" + saved.getRolloutPercent() + "%, v" + saved.getRevision() + ")", saved);
        return saved;
    }

    public boolean delete(String namespaceId, String flagKey, String operator) {
        String ns = normNs(namespaceId);
        boolean ok = dbReady
                ? jdbc.update("DELETE FROM dwl_registry.reg_feature_flag WHERE namespace_id=? AND flag_key=?", ns, flagKey) > 0
                : memFlags.remove(ns + "@@" + flagKey) != null;
        if (ok) {
            recordTimeline(ns, "FLAG_DELETE", flagKey, "WARN", operator, "删除特性开关 " + flagKey, Map.of("flagKey", flagKey));
        }
        return ok;
    }

    public FeatureFlag findByKey(String namespaceId, String flagKey) {
        String ns = normNs(namespaceId);
        if (dbReady) {
            List<FeatureFlag> rows = jdbc.query(
                    "SELECT * FROM dwl_registry.reg_feature_flag WHERE namespace_id=? AND flag_key=?",
                    (rs, i) -> mapRow(rs), ns, flagKey);
            return rows.isEmpty() ? null : rows.get(0);
        }
        return memFlags.get(ns + "@@" + flagKey);
    }

    public List<FeatureFlag> listFlags(String namespaceId, String keyword) {
        List<FeatureFlag> raw;
        if (dbReady) {
            if (namespaceId != null && !namespaceId.isBlank()) {
                raw = jdbc.query("SELECT * FROM dwl_registry.reg_feature_flag WHERE namespace_id=? ORDER BY flag_key ASC",
                        (rs, i) -> mapRow(rs), namespaceId.trim());
            } else {
                raw = jdbc.query("SELECT * FROM dwl_registry.reg_feature_flag ORDER BY namespace_id ASC, flag_key ASC",
                        (rs, i) -> mapRow(rs));
            }
        } else {
            raw = new ArrayList<>(memFlags.values());
            raw.sort(Comparator.comparing(FeatureFlag::getNamespaceId).thenComparing(FeatureFlag::getFlagKey));
        }
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<FeatureFlag> out = new ArrayList<>();
        for (FeatureFlag f : raw) {
            if (!dbReady && namespaceId != null && !namespaceId.isBlank() && !namespaceId.trim().equals(f.getNamespaceId())) continue;
            if (!kw.isEmpty() && !((f.getFlagKey() + " " + f.getFlagName() + " " + trim(f.getLinkedService())).toLowerCase(Locale.ROOT).contains(kw))) continue;
            out.add(f);
        }
        return out;
    }

    /**
     * CNCF OpenFeature 实时规则求值：
     * 1) 若关闭直接返回 defaultVariant (reason=DISABLED)；
     * 2) 顺序求值 rulesJson 中每条条件规则（支持 EQUALS / IN / CONTAINS / PREFIX）；
     * 3) 若未命中显式规则且 rolloutPercent > 0，使用 SHA-256(flagKey + ":" + targetingKey) % 100 确定性分桶；
     * 4) 否则返回 defaultVariant (reason=DEFAULT)。
     */
    public FlagEvaluationResult evaluate(String namespaceId, String flagKey, String targetingKey, Map<String, Object> context) {
        FeatureFlag flag = findByKey(namespaceId, flagKey);
        if (flag == null) {
            return FlagEvaluationResult.builder()
                    .flagKey(flagKey).variant("").value(null).reason("NOT_FOUND").revision(0L).build();
        }
        Map<String, Object> variants = parseVariants(flag.getVariantsJson());
        Object defaultVal = variants.getOrDefault(flag.getDefaultVariant(), Boolean.FALSE);
        if (!flag.isEnabled()) {
            return FlagEvaluationResult.builder()
                    .flagKey(flagKey).variant(flag.getDefaultVariant()).value(defaultVal)
                    .reason("DISABLED").revision(flag.getRevision()).build();
        }

        Map<String, Object> ctx = context == null ? Map.of() : context;
        // 1. 顺序匹配条件规则
        try {
            JsonNode rules = mapper.readTree(flag.getRulesJson());
            if (rules.isArray()) {
                for (JsonNode rule : rules) {
                    String attr = rule.path("attribute").asText("");
                    String op = rule.path("operator").asText("EQUALS").toUpperCase(Locale.ROOT);
                    String expected = rule.path("value").asText("");
                    String targetVariant = rule.path("variant").asText("");
                    if (attr.isBlank() || targetVariant.isBlank()) continue;
                    Object actualObj = "targetingKey".equals(attr) ? targetingKey : ctx.get(attr);
                    if (actualObj == null) continue;
                    String actual = String.valueOf(actualObj).trim();
                    if (matchCondition(actual, op, expected)) {
                        return FlagEvaluationResult.builder()
                                .flagKey(flagKey)
                                .variant(targetVariant)
                                .value(variants.getOrDefault(targetVariant, defaultVal))
                                .reason("RULE_MATCH")
                                .matchedRule(attr + " " + op + " " + expected)
                                .revision(flag.getRevision())
                                .build();
                    }
                }
            }
        } catch (Exception ignored) {}

        // 2. 确定性百分比灰度分桶（同一 targetingKey 在同一开关下始终落入相同 0..99 桶）
        if (flag.getRolloutPercent() > 0) {
            String bucketKey = (targetingKey == null || targetingKey.isBlank()) ? "anonymous" : targetingKey.trim();
            int bucket = computeBucket(flag.getFlagKey(), bucketKey);
            if (bucket < flag.getRolloutPercent()) {
                String activeVariant = variants.containsKey("on") ? "on"
                        : variants.keySet().stream().filter(k -> !k.equals(flag.getDefaultVariant())).findFirst().orElse(flag.getDefaultVariant());
                return FlagEvaluationResult.builder()
                        .flagKey(flagKey)
                        .variant(activeVariant)
                        .value(variants.getOrDefault(activeVariant, Boolean.TRUE))
                        .reason("ROLLOUT_BUCKET")
                        .matchedRule("bucket=" + bucket + " < " + flag.getRolloutPercent() + "%")
                        .revision(flag.getRevision())
                        .build();
            }
        }

        return FlagEvaluationResult.builder()
                .flagKey(flagKey).variant(flag.getDefaultVariant()).value(defaultVal)
                .reason("DEFAULT").revision(flag.getRevision()).build();
    }

    public Map<String, FlagEvaluationResult> evaluateAll(String namespaceId, String targetingKey, Map<String, Object> context) {
        Map<String, FlagEvaluationResult> out = new LinkedHashMap<>();
        for (FeatureFlag f : listFlags(normNs(namespaceId), null)) {
            out.put(f.getFlagKey(), evaluate(f.getNamespaceId(), f.getFlagKey(), targetingKey, context));
        }
        return out;
    }

    public static int computeBucket(String flagKey, String targetingKey) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((flagKey + ":" + targetingKey).getBytes(StandardCharsets.UTF_8));
            int val = ((hash[0] & 0x7F) << 24) | ((hash[1] & 0xFF) << 16) | ((hash[2] & 0xFF) << 8) | (hash[3] & 0xFF);
            return val % 100;
        } catch (Exception e) {
            return Math.abs((flagKey + ":" + targetingKey).hashCode()) % 100;
        }
    }

    private static boolean matchCondition(String actual, String op, String expected) {
        return switch (op) {
            case "EQUALS", "EQ" -> actual.equalsIgnoreCase(expected.trim());
            case "CONTAINS" -> actual.toLowerCase(Locale.ROOT).contains(expected.trim().toLowerCase(Locale.ROOT));
            case "PREFIX" -> actual.toLowerCase(Locale.ROOT).startsWith(expected.trim().toLowerCase(Locale.ROOT));
            case "IN" -> {
                for (String item : expected.split("[,;\\s]+")) {
                    if (!item.isBlank() && actual.equalsIgnoreCase(item.trim())) yield true;
                }
                yield false;
            }
            default -> false;
        };
    }

    private Map<String, Object> parseVariants(String json) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            JsonNode n = mapper.readTree(json);
            if (n.isObject()) {
                n.properties().forEach(e -> {
                    try {
                        out.put(e.getKey(), mapper.treeToValue(e.getValue(), Object.class));
                    } catch (Exception ignored) {}
                });
            }
        } catch (Exception ignored) {}
        return out;
    }

    private String validateJson(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            mapper.readTree(raw.trim());
            return raw.trim();
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 格式非法: " + e.getMessage());
        }
    }

    private FeatureFlag mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp ut = rs.getTimestamp("update_time");
        return FeatureFlag.builder()
                .id(rs.getLong("id"))
                .namespaceId(rs.getString("namespace_id"))
                .flagKey(rs.getString("flag_key"))
                .flagName(rs.getString("flag_name"))
                .valueType(rs.getString("value_type"))
                .defaultVariant(rs.getString("default_variant"))
                .variantsJson(rs.getString("variants_json"))
                .rulesJson(rs.getString("rules_json"))
                .rolloutPercent(rs.getInt("rollout_percent"))
                .linkedService(rs.getString("linked_service"))
                .enabled(rs.getBoolean("enabled"))
                .revision(rs.getLong("revision"))
                .description(rs.getString("description"))
                .updateBy(rs.getString("update_by"))
                .updateTime(ut == null ? null : ut.toLocalDateTime())
                .build();
    }

    private void recordTimeline(String ns, String type, String target, String sev, String op, String summary, Object snap) {
        if (timelineStore != null) {
            timelineStore.record(ns, "FLAG", type, target, sev, op, summary, snap);
        }
    }

    private static String normNs(String ns) { return (ns == null || ns.isBlank()) ? "prod" : ns.trim(); }
    private static String trim(String s) { return s == null ? "" : s.trim(); }
}
