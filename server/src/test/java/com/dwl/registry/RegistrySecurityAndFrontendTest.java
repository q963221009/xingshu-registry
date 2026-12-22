package com.dwl.registry;

import com.dwl.registry.config.RegistryAdminAuthService;
import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.PushCoalescer;
import com.dwl.registry.core.RegistryFrontendStore;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryMetrics;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.SecurityModels.AuthPrincipal;
import com.dwl.registry.model.SecurityModels.FrontendApp;
import com.dwl.registry.model.SecurityModels.RegistryUser;
import com.dwl.registry.security.RegistryAuditStore;
import com.dwl.registry.security.RegistryPqcEnvelope;
import com.dwl.registry.security.RegistryPqcTransportService;
import com.dwl.registry.security.RegistryUserStore;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RegistrySecurityAndFrontendTest {

    @Test
    void pqcTransportTunnelHandshakeVerifyBidirectionalCipherAndAntiReplay() throws Exception {
        RegistryProperties props = new RegistryProperties();
        props.setAdminJwtSecret("shared-cluster-pqc-transport-secret-32!!");
        RegistryPqcTransportService svc = new RegistryPqcTransportService(props, emptyProvider());
        svc.init();

        // 1. 拉取双公钥并校验 ML-DSA-65 对 ML-KEM-768 公钥的背书签名
        Map<String, Object> bundle = svc.publicKeyBundle();
        String kemPubB64 = String.valueOf(bundle.get("kemPublicKeyBase64"));
        String kemKid = String.valueOf(bundle.get("kemKid"));
        byte[] endorseSig = Base64.getDecoder().decode(String.valueOf(bundle.get("endorsementSigBase64")));
        assertTrue(svc.verifyDsa(("dwl-reg-kem-endorse|" + kemKid + "|" + kemPubB64).getBytes(StandardCharsets.UTF_8), endorseSig));

        // 2. 模拟浏览器使用 ML-KEM-768 封装共享秘密并建立量子会话
        byte[] kemPubRaw = Base64.getDecoder().decode(kemPubB64);
        var enc = new MLKEMGenerator(new SecureRandom()).generateEncapsulated(
                new MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_768, kemPubRaw));
        Map<String, Object> sess = svc.establishSession(Base64.getEncoder().encodeToString(enc.getEncapsulation()));
        String sid = String.valueOf(sess.get("sid"));
        long expireAt = ((Number) sess.get("expireAt")).longValue();
        byte[] sessSig = Base64.getDecoder().decode(String.valueOf(sess.get("signature")));
        assertTrue(svc.verifyDsa(("dwl-reg-session|" + sid + "|" + kemKid + "|" + expireAt).getBytes(StandardCharsets.UTF_8), sessSig));

        // 3. 客户端加密请求 -> 服务端解密 -> 拒绝重放 Nonce
        byte[] reqNonce = new byte[12];
        new SecureRandom().nextBytes(reqNonce);
        byte[] reqKey = RegistryPqcTransportService.hkdfSha3_256(enc.getSecret(), reqNonce, "dwl-reg-req|" + sid, 32);
        Cipher reqCipher = Cipher.getInstance("AES/GCM/NoPadding");
        reqCipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(reqKey, "AES"), new GCMParameterSpec(128, reqNonce));
        reqCipher.updateAAD(("req|" + sid).getBytes(StandardCharsets.UTF_8));
        byte[] reqCt = reqCipher.doFinal("{\"username\":\"dwladmin\",\"password\":\"Hidden!99\"}".getBytes(StandardCharsets.UTF_8));

        String nB64 = Base64.getEncoder().encodeToString(reqNonce);
        String ctB64 = Base64.getEncoder().encodeToString(reqCt);
        String plain = new String(svc.decryptRequest(sid, nB64, ctB64), StandardCharsets.UTF_8);
        assertTrue(plain.contains("Hidden!99"));
        assertThrows(IllegalArgumentException.class, () -> svc.decryptRequest(sid, nB64, ctB64), "重复 Nonce 必须拦截防重放");

        // 4. 服务端加密响应 -> 客户端按对称方向子密钥解密还原
        Map<String, Object> respEnv = svc.encryptResponse(sid, "{\"code\":200,\"data\":{\"ok\":true}}".getBytes(StandardCharsets.UTF_8));
        assertEquals("pqc-v1", respEnv.get("v"));
        byte[] respNonce = Base64.getDecoder().decode(String.valueOf(respEnv.get("nonce")));
        byte[] respCt = Base64.getDecoder().decode(String.valueOf(respEnv.get("ciphertext")));
        byte[] respKey = RegistryPqcTransportService.hkdfSha3_256(enc.getSecret(), respNonce, "dwl-reg-resp|" + sid, 32);
        Cipher respCipher = Cipher.getInstance("AES/GCM/NoPadding");
        respCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(respKey, "AES"), new GCMParameterSpec(128, respNonce));
        respCipher.updateAAD(("resp|" + sid).getBytes(StandardCharsets.UTF_8));
        String respPlain = new String(respCipher.doFinal(respCt), StandardCharsets.UTF_8);
        assertTrue(respPlain.contains("\"ok\":true"));
    }

    @Test
    void pqcEnvelopeSealsOpensAndRejectsTamperedAad() {
        RegistryPqcEnvelope env = new RegistryPqcEnvelope("cluster-master-seed-32-bytes-ok!".getBytes(StandardCharsets.UTF_8));
        String plain = "spring:\n  datasource:\n    password: UltraSecretValue#99\n";
        String sealed = env.seal(plain, "prod@@DEFAULT_GROUP@@app.yml");

        assertTrue(sealed.startsWith("enc:pqc1:"), "应产出 NIST FIPS 203 抗量子信封前缀");
        assertEquals(5, sealed.split(":", -1).length);
        assertFalse(sealed.contains("UltraSecretValue"));
        assertEquals(plain, env.open(sealed, "prod@@DEFAULT_GROUP@@app.yml"));
        assertThrows(IllegalStateException.class, () -> env.open(sealed, "dev@@DEFAULT_GROUP@@app.yml"),
                "跨命名空间/篡改 AAD 必须解封失败");

        // 同种子多副本确定性派生可互通解密
        RegistryPqcEnvelope replica2 = new RegistryPqcEnvelope("cluster-master-seed-32-bytes-ok!".getBytes(StandardCharsets.UTF_8));
        assertEquals(plain, replica2.open(sealed, "prod@@DEFAULT_GROUP@@app.yml", true));
        assertThrows(IllegalStateException.class, () -> replica2.open("enc:v1:aaaa:bbbb", "prod@@DEFAULT_GROUP@@app.yml", true),
                "STRICT_PQC_ONLY 单轨模式下必须拒绝经典 enc:v1: 密文");
    }

    @Test
    void rbacUsersPwdResetGuardBruteForceLockoutAndTokenRevocation() {
        RegistryProperties props = new RegistryProperties();
        props.setAdminUsername("rootadmin");
        props.setAdminPassword("RootPass!2026");
        props.setAdminJwtSecret("shared-cluster-hmac-secret-32-bytes!");

        RegistryAuditStore audit = new RegistryAuditStore(props, emptyProvider());
        RegistryUserStore users = new RegistryUserStore(props, emptyProvider(), emptyProvider());
        users.init();
        RegistryAdminAuthService auth = new RegistryAdminAuthService(props, users, audit, emptyProvider());
        auth.init();

        // 1. 引导超管登录正常
        var adminLogin = auth.loginWithAudit("rootadmin", "RootPass!2026", "10.0.0.1");
        assertNotNull(adminLogin.token());
        assertEquals("SUPER_ADMIN", adminLogin.principal().roleCode());
        assertFalse(adminLogin.principal().pwdResetRequired());

        // 2. 创建需首登改密的运维人员（仅允许 prod 命名空间）
        RegistryUser op = users.createUser("ops_zhang", "张运维", "InitPass!123", "OPERATOR", "prod", true, "rootadmin");
        assertTrue(op.isPwdResetRequired());
        assertTrue(op.allowsNamespace("prod"));
        assertFalse(op.allowsNamespace("dev"));

        var opLogin = auth.loginWithAudit("ops_zhang", "InitPass!123", "10.0.0.2");
        assertNotNull(opLogin.token());
        assertTrue(opLogin.principal().pwdResetRequired());

        // 3. 自主改密后清除首登标识并自动吊销旧令牌
        users.changeSelfPassword("ops_zhang", "InitPass!123", "NewStrong!456");
        assertNull(auth.verifyPrincipal(opLogin.token()), "改密后旧 tokenVersion 令牌应立即失效");
        var opLogin2 = auth.loginWithAudit("ops_zhang", "NewStrong!456", "10.0.0.2");
        assertNotNull(opLogin2.token());
        assertFalse(opLogin2.principal().pwdResetRequired());

        // 4. 主动登出吊销令牌
        auth.logout(opLogin2.principal(), "10.0.0.2");
        assertNull(auth.verifyPrincipal(opLogin2.token()), "登出后令牌应立即被黑名单吊销");

        // 5. 防爆破锁定：连续失败 5 次锁定 15 分钟
        for (int i = 0; i < 5; i++) {
            var fail = auth.loginWithAudit("ops_zhang", "WrongPwd!0", "10.0.0.99");
            assertNull(fail.token());
        }
        var locked = auth.loginWithAudit("ops_zhang", "NewStrong!456", "10.0.0.99");
        assertNull(locked.token(), "锁定期间即使输入正确密码也必须拒绝");
        assertTrue(locked.lockedRemainingSec() > 0);

        // 6. 禁止删除或停用最后一名活跃超管
        RegistryUser admin = users.findByUsername("rootadmin");
        assertThrows(IllegalArgumentException.class, () -> users.updateUser(admin.getId(), null, "VIEWER", null, 1, "rootadmin"));
        assertFalse(audit.query(null, null, null, 20).isEmpty());
    }

    @Test
    void frontendPanoramicCatalogGrayManifestUpstreamAndSsrfGuard() {
        RegistryProperties props = new RegistryProperties();
        RegistryMetrics metrics = new RegistryMetrics();
        PushCoalescer coalescer = new PushCoalescer(props, metrics);
        try {
            RegistryInstanceStore instStore = new RegistryInstanceStore(props, metrics, coalescer, new ObjectMapper());
            instStore.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("ai-service")
                    .ip("10.244.1.8").port(9006).build(), false);

            RegistryFrontendStore feStore = new RegistryFrontendStore(props, instStore, emptyProvider());
            int seeded = feStore.seedDwlPanoramicCatalog("prod", "rootadmin");
            assertEquals(6, seeded);

            // 给 app-ai 配置灰度版本（按 tenant:vip01 命中）
            FrontendApp ai = feStore.findByCode("prod", "app-ai");
            assertNotNull(ai);
            feStore.upsert(ai.toBuilder()
                    .version("v1.0.0")
                    .grayVersion("v1.0.1-canary")
                    .grayEntryUrl("/app-ai-canary/")
                    .grayRules("tenant:vip01,demo")
                    .build(), "rootadmin");

            // 校验关联后端微服务拓扑联动
            List<FrontendApp> list = feStore.listApps("prod", "QIANKUN_MICRO_APP", "app-ai");
            assertEquals(1, list.size());
            assertTrue(list.get(0).getUpstreamSummary().contains("ai-service(1/1)"));

            // 校验灰度 Manifest 动态路由
            List<Map<String, Object>> normal = feStore.resolveManifest("prod", "QIANKUN_MICRO_APP", "normal_t");
            Map<String, Object> normalAi = normal.stream().filter(m -> "app-ai".equals(m.get("appCode"))).findFirst().orElseThrow();
            assertEquals(false, normalAi.get("grayHit"));
            assertEquals("/app-ai/", normalAi.get("entryUrl"));

            List<Map<String, Object>> canary = feStore.resolveManifest("prod", "QIANKUN_MICRO_APP", "vip01");
            Map<String, Object> canaryAi = canary.stream().filter(m -> "app-ai".equals(m.get("appCode"))).findFirst().orElseThrow();
            assertEquals(true, canaryAi.get("grayHit"));
            assertEquals("/app-ai-canary/", canaryAi.get("entryUrl"));
            assertEquals("v1.0.1-canary", canaryAi.get("version"));

            // 校验 SSRF 云元数据地址拦截
            assertThrows(IllegalArgumentException.class, () -> feStore.upsert(FrontendApp.builder()
                    .namespaceId("prod").appCode("bad-ssrf").appName("SSRF")
                    .appType("STANDALONE_WEB").healthUrl("http://169.254.169.254/latest/meta-data/")
                    .build(), "rootadmin"));
        } finally {
            coalescer.shutdown();
        }
    }

    @Test
    void appIntegrationHmacSsoTicketReplayAndInstantRevocation() {
        RegistryProperties props = new RegistryProperties();
        props.setAdminJwtSecret("integration-test-jwt-secret-32bytes!");
        props.setClientToken("cluster-client-token-xyz");
        props.setIntegrationPlatformAppKey("platform_ops");
        props.setIntegrationGatewayAppId("xingshu-registry-ops");

        RegistryAuditStore audit = new RegistryAuditStore(props, emptyProvider());
        RegistryUserStore users = new RegistryUserStore(props, emptyProvider(), emptyProvider());
        users.init();
        var integration = new com.dwl.registry.security.RegistryIntegrationService(
                props, emptyProvider(), emptyProvider(), new ObjectMapper(), audit);
        integration.init();

        ObjectProvider<com.dwl.registry.security.RegistryIntegrationService> intProvider = new ObjectProvider<>() {
            @Override public com.dwl.registry.security.RegistryIntegrationService getObject(Object... args) { return integration; }
            @Override public com.dwl.registry.security.RegistryIntegrationService getIfAvailable() { return integration; }
            @Override public com.dwl.registry.security.RegistryIntegrationService getIfUnique() { return integration; }
            @Override public com.dwl.registry.security.RegistryIntegrationService getObject() { return integration; }
        };
        RegistryAdminAuthService auth = new RegistryAdminAuthService(props, users, audit, intProvider);
        auth.init();

        // 1. 内置平台集成应用已自动引导，且使用 HMAC-SHA256 防重放签名签发一次性票据
        String secret = props.resolvePlatformIntegrationSecret();
        String body = "{\"username\":\"platform_admin\",\"displayName\":\"平台超管\",\"roleCode\":\"SUPER_ADMIN\"}";
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = "nonce-001";
        String sig = com.dwl.registry.security.RegistryIntegrationService.computeSignature(
                secret, "POST", "/v1/integration/sso/ticket", ts, nonce, body);

        Map<String, Object> issued = integration.issueSsoTicket(
                "platform_ops", ts, nonce, sig, body, "platform_admin", "平台超管", "SUPER_ADMIN", "*",
                "xingshu-registry-ops", "10.0.0.10");
        String ticket = String.valueOf(issued.get("ticket"));
        assertTrue(ticket.startsWith("DWLSST_"));
        assertEquals(true, issued.get("bidirectionalEnabled"));
        assertEquals("xingshu-registry-ops", issued.get("gatewayAppId"));
        assertNotNull(issued.get("gatewayAppKey"));
        assertTrue(integration.verifyGatewayBinding("platform_ops", "xingshu-registry-ops"));
        assertFalse(integration.verifyGatewayBinding("platform_ops", "evil-app-id"));

        // 2. 重放相同 Nonce 立即拒绝
        assertThrows(SecurityException.class, () -> integration.issueSsoTicket(
                "platform_ops", ts, nonce, sig, body, "platform_admin", "平台超管", "SUPER_ADMIN", "*",
                "xingshu-registry-ops", "10.0.0.10"));

        // 2.1 双向网关 AppId 不匹配立即拒绝
        String nonce2 = "nonce-002";
        String sig2 = com.dwl.registry.security.RegistryIntegrationService.computeSignature(
                secret, "POST", "/v1/integration/sso/ticket", ts, nonce2, body);
        assertThrows(SecurityException.class, () -> integration.issueSsoTicket(
                "platform_ops", ts, nonce2, sig2, body, "platform_admin", "平台超管", "SUPER_ADMIN", "*",
                "wrong-gw-app", "10.0.0.10"));

        // 3. 一次性消费票据（第二次消费返回 null）
        var consumed = integration.consumeSsoTicket(ticket);
        assertNotNull(consumed);
        assertEquals("platform_admin", consumed.username());
        assertEquals("SUPER_ADMIN", consumed.roleCode());
        assertNull(integration.consumeSsoTicket(ticket), "一次性票据消费后必须立即失效");

        // 4. 签发联邦令牌 DWLINT1. 并验签通过
        String fedToken = auth.issueFederatedToken(consumed.appKey(), consumed.username(), consumed.displayName(),
                consumed.roleCode(), consumed.allowedNamespaces());
        assertTrue(fedToken.startsWith("DWLINT1."));
        var principal = auth.verifyPrincipal(fedToken);
        assertNotNull(principal);
        assertEquals("APP_INTEGRATION", principal.authSource());
        assertEquals("platform_ops", principal.appKey());
        assertEquals("SUPER_ADMIN", principal.roleCode());

        // 5. 停用集成应用后，该应用签发的全部联邦令牌立即失效
        var builtIn = integration.findByAppKey("platform_ops");
        integration.updateApp(builtIn.getId(), null, null, null, null, 0, null,
                null, null, null, null, null, "rootadmin");
        assertNull(auth.verifyPrincipal(fedToken), "停用集成应用后其签发的联邦令牌必须立即失效");
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return null; }
            @Override public T getIfAvailable() { return null; }
            @Override public T getIfUnique() { return null; }
            @Override public T getObject() { return null; }
        };
    }
}
