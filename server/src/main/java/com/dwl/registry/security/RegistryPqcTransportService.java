package com.dwl.registry.security;

import com.dwl.registry.config.RegistryProperties;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 平台同源 NIST 后量子双向报文传输隧道核心服务：
 * - NIST FIPS 203 ML-KEM-768 密钥封装（1184B 公钥 / 1088B 封装密文 / 32B 共享秘密）
 * - NIST FIPS 204 ML-DSA-65 公钥背书与会话签章（1952B 公钥 / 3309B 签名）
 * - RFC 5869 HKDF-SHA3-256 逐次请求/响应方向隔离派生 + AES-256-GCM 认证加密 + Nonce 防重放
 * - 会话密钥经 Redis 跨集群全部节点共享（单节点无 Redis 时自动本地 Caffeine 内存运行）
 */
@Service
public class RegistryPqcTransportService {

    private static final Logger log = LoggerFactory.getLogger(RegistryPqcTransportService.class);
    private static final String SESSION_PREFIX = "dwl:reg:pqc:sid:";
    private static final long SESSION_TTL_SEC = 3600L;
    private static final SecureRandom RNG = new SecureRandom();

    private final RegistryProperties props;
    private final StringRedisTemplate redis;

    private byte[] kemPubBytes;
    private MLKEMPrivateKeyParameters kemPriv;
    private String kemKid;

    private byte[] dsaPubBytes;
    private MLDSAPrivateKeyParameters dsaPriv;
    private String dsaKid;
    private String kemEndorsementSigB64;

    private final Cache<String, byte[]> localSessions = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(SESSION_TTL_SEC))
            .maximumSize(50_000)
            .build();
    private final Cache<String, Boolean> usedNonces = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(15))
            .maximumSize(200_000)
            .build();

    private final AtomicLong encryptedReqCount = new AtomicLong(0L);
    private final AtomicLong encryptedRespCount = new AtomicLong(0L);

    public RegistryPqcTransportService(RegistryProperties props,
                                       ObjectProvider<StringRedisTemplate> redisProvider) {
        this.props = props;
        this.redis = redisProvider == null ? null : redisProvider.getIfAvailable();
    }

    @PostConstruct
    public void init() {
        String secret = props.getAdminJwtSecret();
        byte[] seed;
        if (secret != null && secret.length() >= 16) {
            seed = secret.getBytes(StandardCharsets.UTF_8);
        } else {
            seed = new byte[32];
            RNG.nextBytes(seed);
        }

        // 1. 确定性派生 ML-KEM-768 密钥对（多节点集群共享完全一致的密钥对）
        byte[] dz = hkdfSha3_256(seed, "dwl-reg-kem-salt".getBytes(StandardCharsets.UTF_8), "ml-kem-768|transport", 64);
        MLKEMKeyPairGenerator kemGen = new MLKEMKeyPairGenerator();
        kemGen.init(new MLKEMKeyGenerationParameters(RNG, MLKEMParameters.ml_kem_768));
        AsymmetricCipherKeyPair kemPair = kemGen.internalGenerateKeyPair(Arrays.copyOfRange(dz, 0, 32), Arrays.copyOfRange(dz, 32, 64));
        this.kemPubBytes = ((MLKEMPublicKeyParameters) kemPair.getPublic()).getEncoded();
        this.kemPriv = (MLKEMPrivateKeyParameters) kemPair.getPrivate();
        this.kemKid = "mlkem768-" + sha3Hex(kemPubBytes).substring(0, 12);
        Arrays.fill(dz, (byte) 0);

        // 2. 确定性派生 ML-DSA-65 签名密钥对（FIPS 204）
        byte[] xi = hkdfSha3_256(seed, "dwl-reg-dsa-salt".getBytes(StandardCharsets.UTF_8), "ml-dsa-65|transport", 32);
        MLDSAKeyPairGenerator dsaGen = new MLDSAKeyPairGenerator();
        dsaGen.init(new MLDSAKeyGenerationParameters(new FixedSeedRandom(xi), MLDSAParameters.ml_dsa_65));
        AsymmetricCipherKeyPair dsaPair = dsaGen.generateKeyPair();
        this.dsaPubBytes = ((MLDSAPublicKeyParameters) dsaPair.getPublic()).getEncoded();
        this.dsaPriv = (MLDSAPrivateKeyParameters) dsaPair.getPrivate();
        this.dsaKid = "mldsa65-" + sha3Hex(dsaPubBytes).substring(0, 12);
        Arrays.fill(xi, (byte) 0);

        // 3. 使用 ML-DSA-65 对 KEM 公钥生成背书签名，杜绝中间人替换公钥
        String kemPubB64 = Base64.getEncoder().encodeToString(kemPubBytes);
        byte[] endorseMsg = ("dwl-reg-kem-endorse|" + kemKid + "|" + kemPubB64).getBytes(StandardCharsets.UTF_8);
        this.kemEndorsementSigB64 = Base64.getEncoder().encodeToString(signDsa(endorseMsg));

        log.info("[DWL-REG][PQC-TUNNEL] 后量子双向传输隧道就绪 kemKid={}, dsaKid={}", kemKid, dsaKid);
    }

    public Map<String, Object> publicKeyBundle() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("transportVersion", "pqc-v1");
        m.put("cipher", "ML-KEM-768+AES-256-GCM");
        m.put("kemAlg", "ML-KEM-768");
        m.put("kemKid", kemKid);
        m.put("kemPublicKeyBase64", Base64.getEncoder().encodeToString(kemPubBytes));
        m.put("dsaAlg", "ML-DSA-65");
        m.put("dsaKid", dsaKid);
        m.put("dsaPublicKeyBase64", Base64.getEncoder().encodeToString(dsaPubBytes));
        m.put("endorsementSigBase64", kemEndorsementSigB64);
        return m;
    }

    public Map<String, Object> establishSession(String kemCtBase64) {
        if (kemCtBase64 == null || kemCtBase64.isBlank()) {
            throw new IllegalArgumentException("缺少 ML-KEM-768 封装密文 kemCt");
        }
        byte[] kemCt = Base64.getDecoder().decode(kemCtBase64.trim());
        if (kemCt.length != 1088) {
            throw new IllegalArgumentException("ML-KEM-768 密文长度必须为 1088 字节");
        }
        MLKEMExtractor extractor = new MLKEMExtractor(kemPriv);
        byte[] sharedSecret = extractor.extractSecret(kemCt);

        byte[] sidBytes = new byte[16];
        RNG.nextBytes(sidBytes);
        String sid = "pqc_" + HexFormat.of().formatHex(sidBytes);
        long expireAt = System.currentTimeMillis() + SESSION_TTL_SEC * 1000L;

        saveSessionSecret(sid, sharedSecret);

        String sigPayload = "dwl-reg-session|" + sid + "|" + kemKid + "|" + expireAt;
        String sigB64 = Base64.getEncoder().encodeToString(signDsa(sigPayload.getBytes(StandardCharsets.UTF_8)));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sid", sid);
        out.put("kemKid", kemKid);
        out.put("dsaKid", dsaKid);
        out.put("cipher", "ML-KEM-768+AES-256-GCM");
        out.put("expireAt", expireAt);
        out.put("signature", sigB64);
        return out;
    }

    public byte[] resolveSessionSecret(String sid) {
        if (sid == null || sid.isBlank()) return null;
        byte[] local = localSessions.getIfPresent(sid);
        if (local != null) return local;
        if (redis != null) {
            try {
                String b64 = redis.opsForValue().get(SESSION_PREFIX + sid);
                if (b64 != null && !b64.isBlank()) {
                    byte[] raw = Base64.getDecoder().decode(b64);
                    localSessions.put(sid, raw);
                    return raw;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    public byte[] decryptRequest(String sid, String nonceB64, String ciphertextB64) {
        byte[] secret = resolveSessionSecret(sid);
        if (secret == null) {
            throw new SessionExpiredException("量子会话已过期或不存在");
        }
        if (nonceB64 == null || ciphertextB64 == null) {
            throw new IllegalArgumentException("加密信封缺少 nonce 或 ciphertext");
        }
        String replayKey = sid + ":" + nonceB64;
        if (usedNonces.asMap().putIfAbsent(replayKey, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("检测到重放 Nonce 请求，已安全拒绝");
        }
        try {
            byte[] nonce = Base64.getDecoder().decode(nonceB64);
            byte[] ct = Base64.getDecoder().decode(ciphertextB64);
            byte[] key = hkdfSha3_256(secret, nonce, "dwl-reg-req|" + sid, 32);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(("req|" + sid).getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(ct);
            Arrays.fill(key, (byte) 0);
            encryptedReqCount.incrementAndGet();
            return plain;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("后量子请求报文解密失败");
        }
    }

    public Map<String, Object> encryptResponse(String sid, byte[] plainBytes) {
        byte[] secret = resolveSessionSecret(sid);
        if (secret == null) {
            throw new SessionExpiredException("量子会话已过期");
        }
        try {
            byte[] nonce = new byte[12];
            RNG.nextBytes(nonce);
            byte[] key = hkdfSha3_256(secret, nonce, "dwl-reg-resp|" + sid, 32);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(("resp|" + sid).getBytes(StandardCharsets.UTF_8));
            byte[] ct = cipher.doFinal(plainBytes == null ? new byte[0] : plainBytes);
            Arrays.fill(key, (byte) 0);
            encryptedRespCount.incrementAndGet();

            Map<String, Object> env = new LinkedHashMap<>();
            env.put("v", "pqc-v1");
            env.put("mode", "quantum-session");
            env.put("alg", "ML-KEM-768+AES-256-GCM");
            env.put("sid", sid);
            env.put("kid", kemKid);
            env.put("nonce", Base64.getEncoder().encodeToString(nonce));
            env.put("ciphertext", Base64.getEncoder().encodeToString(ct));
            return env;
        } catch (Exception e) {
            throw new IllegalStateException("后量子响应报文加密失败", e);
        }
    }

    public long getEncryptedReqCount() { return encryptedReqCount.get(); }
    public long getEncryptedRespCount() { return encryptedRespCount.get(); }
    public String getKemKid() { return kemKid; }
    public String getDsaKid() { return dsaKid; }
    public String getDsaPublicKeyBase64() {
        return dsaPubBytes == null ? "" : Base64.getEncoder().encodeToString(dsaPubBytes);
    }

    public byte[] signDsa(byte[] message) {
        try {
            MLDSASigner signer = new MLDSASigner();
            signer.init(true, dsaPriv);
            signer.update(message, 0, message.length);
            return signer.generateSignature();
        } catch (Exception e) {
            throw new IllegalStateException("ML-DSA-65 签名失败", e);
        }
    }

    public boolean verifyDsa(byte[] message, byte[] signature) {
        try {
            MLDSAPublicKeyParameters pub = new MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, dsaPubBytes);
            MLDSASigner verifier = new MLDSASigner();
            verifier.init(false, pub);
            verifier.update(message, 0, message.length);
            return verifier.verifySignature(signature);
        } catch (Exception e) {
            return false;
        }
    }

    private void saveSessionSecret(String sid, byte[] secret) {
        localSessions.put(sid, secret);
        if (redis != null) {
            try {
                redis.opsForValue().set(SESSION_PREFIX + sid, Base64.getEncoder().encodeToString(secret), Duration.ofSeconds(SESSION_TTL_SEC));
            } catch (Exception ignored) {}
        }
    }

    public static byte[] hkdfSha3_256(byte[] ikm, byte[] salt, String info, int outLen) {
        try {
            byte[] actualSalt = (salt == null || salt.length == 0) ? new byte[32] : salt;
            Mac extractMac = Mac.getInstance("HmacSHA3-256");
            extractMac.init(new SecretKeySpec(actualSalt, "HmacSHA3-256"));
            byte[] prk = extractMac.doFinal(ikm);

            byte[] infoBytes = info == null ? new byte[0] : info.getBytes(StandardCharsets.UTF_8);
            byte[] out = new byte[outLen];
            byte[] prev = new byte[0];
            int pos = 0;
            byte counter = 1;
            while (pos < outLen) {
                Mac expandMac = Mac.getInstance("HmacSHA3-256");
                expandMac.init(new SecretKeySpec(prk, "HmacSHA3-256"));
                expandMac.update(prev);
                expandMac.update(infoBytes);
                expandMac.update(counter++);
                prev = expandMac.doFinal();
                int take = Math.min(prev.length, outLen - pos);
                System.arraycopy(prev, 0, out, pos, take);
                pos += take;
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("HKDF-SHA3-256 计算失败", e);
        }
    }

    private static String sha3Hex(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA3-256").digest(raw));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static final class SessionExpiredException extends RuntimeException {
        public SessionExpiredException(String msg) { super(msg); }
    }

    private static final class FixedSeedRandom extends SecureRandom {
        private final byte[] seed;
        private int offset = 0;
        private int block = 0;
        private byte[] cur;

        FixedSeedRandom(byte[] seed32) {
            this.seed = Arrays.copyOf(seed32, seed32.length);
            this.cur = Arrays.copyOf(seed32, seed32.length);
        }

        @Override
        public void nextBytes(byte[] bytes) {
            int i = 0;
            while (i < bytes.length) {
                if (offset >= cur.length) {
                    block++;
                    try {
                        MessageDigest md = MessageDigest.getInstance("SHA3-256");
                        md.update(seed);
                        md.update((byte) (block >>> 24));
                        md.update((byte) (block >>> 16));
                        md.update((byte) (block >>> 8));
                        md.update((byte) block);
                        cur = md.digest();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    offset = 0;
                }
                bytes[i++] = cur[offset++];
            }
        }
    }
}
