package com.dwl.registry.security;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.SecurityModels.RegistryUser;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 独立用户管理、RBAC 角色/命名空间权限、防爆破登录锁定与令牌吊销存储引擎。
 */
@Component
public class RegistryUserStore {

    private static final Logger log = LoggerFactory.getLogger(RegistryUserStore.class);
    private static final Set<String> VALID_ROLES = Set.of("SUPER_ADMIN", "OPERATOR", "VIEWER");
    private static final int MAX_LOGIN_FAILS = 5;
    private static final long LOCK_MINUTES = 15L;

    private final RegistryProperties props;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;

    private volatile boolean dbReady = false;
    private final ConcurrentHashMap<String, RegistryUser> memUsers = new ConcurrentHashMap<>();
    private final AtomicLong memId = new AtomicLong(1L);

    /** 本地降级防爆破计数器与令牌吊销黑名单（Redis 可用时优先走 Redis 跨副本共享） */
    private final Cache<String, Integer> memLoginFails = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(LOCK_MINUTES)).maximumSize(10_000).build();
    private final Cache<String, Long> memLockUntil = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(LOCK_MINUTES)).maximumSize(10_000).build();
    private final Cache<String, Boolean> memRevokedTokens = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(16)).maximumSize(50_000).build();

    public RegistryUserStore(RegistryProperties props,
                             ObjectProvider<JdbcTemplate> jdbcProvider,
                             ObjectProvider<StringRedisTemplate> redisProvider) {
        this.props = props;
        this.jdbc = jdbcProvider.getIfAvailable();
        this.redis = redisProvider.getIfAvailable();
    }

    @PostConstruct
    public void init() {
        if (jdbc != null) {
            try {
                if (props.isAutoInitSchema()) {
                    jdbc.execute("CREATE SCHEMA IF NOT EXISTS dwl_registry");
                    jdbc.execute("""
                            CREATE TABLE IF NOT EXISTS dwl_registry.reg_user (
                                id BIGSERIAL PRIMARY KEY,
                                username VARCHAR(64) NOT NULL UNIQUE,
                                display_name VARCHAR(128) NOT NULL DEFAULT '',
                                password_hash VARCHAR(256) NOT NULL,
                                role_code VARCHAR(32) NOT NULL DEFAULT 'VIEWER',
                                allowed_namespaces VARCHAR(500) NOT NULL DEFAULT '*',
                                status SMALLINT NOT NULL DEFAULT 1,
                                pwd_reset_required BOOLEAN NOT NULL DEFAULT FALSE,
                                token_version BIGINT NOT NULL DEFAULT 1,
                                last_login_at TIMESTAMP(6),
                                last_login_ip VARCHAR(64) NOT NULL DEFAULT '',
                                create_by VARCHAR(64) NOT NULL DEFAULT 'system',
                                create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                update_by VARCHAR(64) NOT NULL DEFAULT 'system',
                                update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
                            )""");
                }
                dbReady = true;
            } catch (Exception e) {
                dbReady = false;
                log.warn("[DWL-REG][USER] PG 暂不可达，用户中心回退内存模式: {}", e.getMessage());
            }
        }
        bootstrapInitialAdmin();
    }

    public void bootstrapInitialAdmin() {
        String user = props.getAdminUsername();
        String pwd = props.getAdminPassword();
        if (user == null || user.isBlank() || pwd == null || pwd.isBlank()) {
            return;
        }
        String u = user.trim();
        if (findByUsername(u) == null) {
            String hash = RegistryPqcEnvelope.hashPassword(pwd);
            if (dbReady) {
                jdbc.update(
                        "INSERT INTO dwl_registry.reg_user (username,display_name,password_hash,role_code,allowed_namespaces,status,pwd_reset_required,token_version,create_by,update_by) VALUES (?,?,?,?,?,1,FALSE,1,'bootstrap','bootstrap') ON CONFLICT (username) DO NOTHING",
                        u, "超级管理员", hash, "SUPER_ADMIN", "*"
                );
            } else {
                memUsers.put(u, RegistryUser.builder()
                        .id(memId.getAndIncrement()).username(u).displayName("超级管理员")
                        .passwordHash(hash).roleCode("SUPER_ADMIN").allowedNamespaces("*")
                        .status(1).pwdResetRequired(false).tokenVersion(1L)
                        .createBy("bootstrap").createTime(LocalDateTime.now())
                        .updateBy("bootstrap").updateTime(LocalDateTime.now())
                        .build());
            }
            log.info("[DWL-REG][USER] 已引导初始化独立超级管理员账号 username={}", u);
        }
    }

    public RegistryUser findByUsername(String username) {
        if (username == null || username.isBlank()) return null;
        String u = username.trim();
        if (dbReady) {
            List<RegistryUser> list = jdbc.query(
                    "SELECT id,username,display_name,password_hash,role_code,allowed_namespaces,status,pwd_reset_required,token_version,last_login_at,last_login_ip,create_by,create_time,update_by,update_time FROM dwl_registry.reg_user WHERE username=?",
                    (rs, i) -> mapUser(rs), u);
            return list.isEmpty() ? null : list.get(0);
        }
        return memUsers.get(u);
    }

    public RegistryUser findById(Long id) {
        if (id == null) return null;
        if (dbReady) {
            List<RegistryUser> list = jdbc.query(
                    "SELECT id,username,display_name,password_hash,role_code,allowed_namespaces,status,pwd_reset_required,token_version,last_login_at,last_login_ip,create_by,create_time,update_by,update_time FROM dwl_registry.reg_user WHERE id=?",
                    (rs, i) -> mapUser(rs), id);
            return list.isEmpty() ? null : list.get(0);
        }
        return memUsers.values().stream().filter(u -> id.equals(u.getId())).findFirst().orElse(null);
    }

    public List<RegistryUser> listUsers() {
        if (dbReady) {
            return jdbc.query(
                    "SELECT id,username,display_name,password_hash,role_code,allowed_namespaces,status,pwd_reset_required,token_version,last_login_at,last_login_ip,create_by,create_time,update_by,update_time FROM dwl_registry.reg_user ORDER BY id ASC",
                    (rs, i) -> mapUser(rs));
        }
        List<RegistryUser> list = new ArrayList<>(memUsers.values());
        list.sort(Comparator.comparingLong(u -> u.getId() == null ? 0L : u.getId()));
        return list;
    }

    public RegistryUser createUser(String username, String displayName, String rawPassword,
                                   String roleCode, String allowedNamespaces, boolean pwdResetRequired, String operator) {
        String u = username == null ? "" : username.trim();
        if (!u.matches("^[a-zA-Z0-9._-]{3,48}$")) {
            throw new IllegalArgumentException("用户名须为 3-48 位字母、数字或 ._- 组合");
        }
        if (findByUsername(u) != null) {
            throw new IllegalArgumentException("用户名已存在: " + u);
        }
        RegistryPqcEnvelope.validatePasswordStrength(rawPassword);
        String role = normalizeRole(roleCode);
        String ns = (allowedNamespaces == null || allowedNamespaces.isBlank()) ? "*" : allowedNamespaces.trim();
        String dn = (displayName == null || displayName.isBlank()) ? u : displayName.trim();
        String hash = RegistryPqcEnvelope.hashPassword(rawPassword);
        String op = operator == null ? "system" : operator;

        if (dbReady) {
            jdbc.update(
                    "INSERT INTO dwl_registry.reg_user (username,display_name,password_hash,role_code,allowed_namespaces,status,pwd_reset_required,token_version,create_by,update_by) VALUES (?,?,?,?,?,1,?,1,?,?)",
                    u, dn, hash, role, ns, pwdResetRequired, op, op);
            return findByUsername(u);
        }
        RegistryUser created = RegistryUser.builder()
                .id(memId.getAndIncrement()).username(u).displayName(dn).passwordHash(hash)
                .roleCode(role).allowedNamespaces(ns).status(1).pwdResetRequired(pwdResetRequired)
                .tokenVersion(1L).createBy(op).createTime(LocalDateTime.now())
                .updateBy(op).updateTime(LocalDateTime.now()).build();
        memUsers.put(u, created);
        return created;
    }

    public RegistryUser updateUser(Long id, String displayName, String roleCode,
                                   String allowedNamespaces, Integer status, String operator) {
        RegistryUser existing = findById(id);
        if (existing == null) throw new IllegalArgumentException("用户不存在");

        String newRole = roleCode == null ? existing.getRoleCode() : normalizeRole(roleCode);
        int newStatus = status == null ? existing.getStatus() : (status == 1 ? 1 : 0);
        String newDn = displayName == null ? existing.getDisplayName() : displayName.trim();
        String newNs = allowedNamespaces == null ? existing.getAllowedNamespaces() : allowedNamespaces.trim();

        boolean demotingOrDisablingAdmin = "SUPER_ADMIN".equals(existing.getRoleCode())
                && (!"SUPER_ADMIN".equals(newRole) || newStatus == 0);
        if (demotingOrDisablingAdmin && countActiveSuperAdmins() <= 1) {
            throw new IllegalArgumentException("禁止降权或停用最后一个活跃超级管理员");
        }

        boolean bumpTokenVer = !newRole.equals(existing.getRoleCode())
                || newStatus != existing.getStatus()
                || !newNs.equals(existing.getAllowedNamespaces());
        long nextVer = bumpTokenVer ? existing.getTokenVersion() + 1L : existing.getTokenVersion();

        if (dbReady) {
            jdbc.update(
                    "UPDATE dwl_registry.reg_user SET display_name=?, role_code=?, allowed_namespaces=?, status=?, token_version=?, update_by=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
                    newDn, newRole, newNs, newStatus, nextVer, operator, id);
            return findById(id);
        }
        RegistryUser updated = existing.toBuilder()
                .displayName(newDn).roleCode(newRole).allowedNamespaces(newNs)
                .status(newStatus).tokenVersion(nextVer).updateBy(operator).updateTime(LocalDateTime.now()).build();
        memUsers.put(existing.getUsername(), updated);
        return updated;
    }

    public void resetPassword(Long id, String newRawPassword, boolean pwdResetRequired, String operator) {
        RegistryUser existing = findById(id);
        if (existing == null) throw new IllegalArgumentException("用户不存在");
        RegistryPqcEnvelope.validatePasswordStrength(newRawPassword);
        String hash = RegistryPqcEnvelope.hashPassword(newRawPassword);
        long nextVer = existing.getTokenVersion() + 1L;
        if (dbReady) {
            jdbc.update(
                    "UPDATE dwl_registry.reg_user SET password_hash=?, pwd_reset_required=?, token_version=?, update_by=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
                    hash, pwdResetRequired, nextVer, operator, id);
        } else {
            memUsers.put(existing.getUsername(), existing.toBuilder()
                    .passwordHash(hash).pwdResetRequired(pwdResetRequired).tokenVersion(nextVer)
                    .updateBy(operator).updateTime(LocalDateTime.now()).build());
        }
    }

    public RegistryUser changeSelfPassword(String username, String oldPassword, String newPassword) {
        RegistryUser existing = findByUsername(username);
        if (existing == null) throw new IllegalArgumentException("用户不存在");
        if (!RegistryPqcEnvelope.verifyPassword(oldPassword, existing.getPasswordHash())) {
            throw new IllegalArgumentException("当前原密码不正确");
        }
        if (oldPassword.equals(newPassword)) {
            throw new IllegalArgumentException("新密码不得与原密码相同");
        }
        RegistryPqcEnvelope.validatePasswordStrength(newPassword);
        String hash = RegistryPqcEnvelope.hashPassword(newPassword);
        long nextVer = existing.getTokenVersion() + 1L;
        if (dbReady) {
            jdbc.update(
                    "UPDATE dwl_registry.reg_user SET password_hash=?, pwd_reset_required=FALSE, token_version=?, update_by=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
                    hash, nextVer, username, existing.getId());
            return findById(existing.getId());
        }
        RegistryUser updated = existing.toBuilder()
                .passwordHash(hash).pwdResetRequired(false).tokenVersion(nextVer)
                .updateBy(username).updateTime(LocalDateTime.now()).build();
        memUsers.put(username, updated);
        return updated;
    }

    public void revokeUserSessions(Long id, String operator) {
        RegistryUser existing = findById(id);
        if (existing == null) throw new IllegalArgumentException("用户不存在");
        long nextVer = existing.getTokenVersion() + 1L;
        if (dbReady) {
            jdbc.update("UPDATE dwl_registry.reg_user SET token_version=?, update_by=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
                    nextVer, operator, id);
        } else {
            memUsers.put(existing.getUsername(), existing.toBuilder().tokenVersion(nextVer).build());
        }
    }

    public void deleteUser(Long id, String currentUsername) {
        RegistryUser existing = findById(id);
        if (existing == null) throw new IllegalArgumentException("用户不存在");
        if (existing.getUsername().equals(currentUsername)) {
            throw new IllegalArgumentException("不可删除当前正在使用的账号");
        }
        if ("SUPER_ADMIN".equals(existing.getRoleCode()) && existing.getStatus() == 1 && countActiveSuperAdmins() <= 1) {
            throw new IllegalArgumentException("禁止删除最后一个活跃超级管理员");
        }
        if (dbReady) {
            jdbc.update("DELETE FROM dwl_registry.reg_user WHERE id=?", id);
        } else {
            memUsers.remove(existing.getUsername());
        }
    }

    public void recordLoginSuccess(String username, String ip) {
        clearLoginFails(username, ip);
        if (dbReady) {
            jdbc.update("UPDATE dwl_registry.reg_user SET last_login_at=CURRENT_TIMESTAMP, last_login_ip=? WHERE username=?",
                    ip == null ? "" : ip, username);
        } else {
            RegistryUser u = memUsers.get(username);
            if (u != null) {
                memUsers.put(username, u.toBuilder().lastLoginAt(LocalDateTime.now()).lastLoginIp(ip).build());
            }
        }
    }

    /** 检查是否处于防爆破锁定态，返回剩余锁定秒数（0 表示未锁定）。 */
    public long getLoginLockRemainingSec(String username, String ip) {
        String key = lockKey(username, ip);
        if (redis != null) {
            try {
                Long ttl = redis.getExpire("dwl:reg:lock:" + key);
                if (ttl != null && ttl > 0) return ttl;
            } catch (Exception ignored) {}
        }
        Long until = memLockUntil.getIfPresent(key);
        if (until == null) return 0L;
        long rem = (until - System.currentTimeMillis()) / 1000L;
        return Math.max(0L, rem);
    }

    /** 记录一次登录失败，达 5 次触发 15 分钟锁定。返回当前累计失败次数。 */
    public int recordLoginFailure(String username, String ip) {
        String key = lockKey(username, ip);
        if (redis != null) {
            try {
                String fk = "dwl:reg:fail:" + key;
                Long c = redis.opsForValue().increment(fk);
                redis.expire(fk, Duration.ofMinutes(LOCK_MINUTES));
                int cnt = c == null ? 1 : c.intValue();
                if (cnt >= MAX_LOGIN_FAILS) {
                    redis.opsForValue().set("dwl:reg:lock:" + key, "1", Duration.ofMinutes(LOCK_MINUTES));
                }
                return cnt;
            } catch (Exception ignored) {}
        }
        Integer prev = memLoginFails.getIfPresent(key);
        int cnt = (prev == null ? 0 : prev) + 1;
        memLoginFails.put(key, cnt);
        if (cnt >= MAX_LOGIN_FAILS) {
            memLockUntil.put(key, System.currentTimeMillis() + LOCK_MINUTES * 60_000L);
        }
        return cnt;
    }

    public void clearLoginFails(String username, String ip) {
        String key = lockKey(username, ip);
        memLoginFails.invalidate(key);
        memLockUntil.invalidate(key);
        if (redis != null) {
            try {
                redis.delete("dwl:reg:fail:" + key);
                redis.delete("dwl:reg:lock:" + key);
            } catch (Exception ignored) {}
        }
    }

    public void revokeTokenId(String tokenId, long ttlSec) {
        if (tokenId == null || tokenId.isBlank()) return;
        memRevokedTokens.put(tokenId, Boolean.TRUE);
        if (redis != null) {
            try {
                redis.opsForValue().set("dwl:reg:revoked:" + tokenId, "1", Duration.ofSeconds(Math.max(60L, ttlSec)));
            } catch (Exception ignored) {}
        }
    }

    public boolean isTokenRevoked(String tokenId) {
        if (tokenId == null || tokenId.isBlank()) return false;
        if (Boolean.TRUE.equals(memRevokedTokens.getIfPresent(tokenId))) return true;
        if (redis != null) {
            try {
                return Boolean.TRUE.equals(redis.hasKey("dwl:reg:revoked:" + tokenId));
            } catch (Exception ignored) {}
        }
        return false;
    }

    public int countUsers() {
        return listUsers().size();
    }

    private long countActiveSuperAdmins() {
        return listUsers().stream()
                .filter(u -> "SUPER_ADMIN".equals(u.getRoleCode()) && u.getStatus() == 1)
                .count();
    }

    private static String normalizeRole(String role) {
        String r = role == null ? "VIEWER" : role.trim().toUpperCase();
        if (!VALID_ROLES.contains(r)) {
            throw new IllegalArgumentException("不支持的角色类型: " + r + "（仅支持 SUPER_ADMIN / OPERATOR / VIEWER）");
        }
        return r;
    }

    private static String lockKey(String username, String ip) {
        return (username == null ? "" : username.trim().toLowerCase()) + "@" + (ip == null ? "local" : ip.trim());
    }

    private static RegistryUser mapUser(java.sql.ResultSet rs) throws java.sql.SQLException {
        return RegistryUser.builder()
                .id(rs.getLong("id"))
                .username(rs.getString("username"))
                .displayName(rs.getString("display_name"))
                .passwordHash(rs.getString("password_hash"))
                .roleCode(rs.getString("role_code"))
                .allowedNamespaces(rs.getString("allowed_namespaces"))
                .status(rs.getInt("status"))
                .pwdResetRequired(rs.getBoolean("pwd_reset_required"))
                .tokenVersion(rs.getLong("token_version"))
                .lastLoginAt(toLdt(rs.getTimestamp("last_login_at")))
                .lastLoginIp(rs.getString("last_login_ip"))
                .createBy(rs.getString("create_by"))
                .createTime(toLdt(rs.getTimestamp("create_time")))
                .updateBy(rs.getString("update_by"))
                .updateTime(toLdt(rs.getTimestamp("update_time")))
                .build();
    }

    private static LocalDateTime toLdt(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }
}
