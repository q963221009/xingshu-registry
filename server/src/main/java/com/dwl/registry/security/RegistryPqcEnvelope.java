package com.dwl.registry.security;

import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.SecretWithEncapsulation;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * 沿用平台侧 NIST FIPS 203 抗量子混合加密信封（ML-KEM-768 + SHA3-256 + AES-256-GCM + AAD）与 PBKDF2 口令哈希引擎。
 * <p>格式对齐平台 SecretEnvelope：enc:pqc1:&lt;kemCtB64&gt;:&lt;nonceB64&gt;:&lt;cipherB64&gt;，兼顾经典 enc:v1: 读取。</p>
 */
public final class RegistryPqcEnvelope {

    public static final String PREFIX_PQC = "enc:pqc1:";
    public static final String PREFIX_V1 = "enc:v1:";
    private static final String PWD_PREFIX = "pbkdf2:120000:";
    private static final int PBKDF2_ITER = 120_000;
    private static final SecureRandom RNG = new SecureRandom();

    private final byte[] masterKey;
    private final MLKEMPublicKeyParameters kemPub;
    private final MLKEMPrivateKeyParameters kemPriv;

    public RegistryPqcEnvelope(byte[] masterSeed) {
        if (masterSeed == null || masterSeed.length < 16) {
            throw new IllegalArgumentException("主密钥种子长度不得小于 16 字节");
        }
        this.masterKey = sha3_256(concat(masterSeed, "dwl-reg-master-v1".getBytes(StandardCharsets.UTF_8)));
        byte[] d = sha3_256(concat(this.masterKey, "mlkem768-d".getBytes(StandardCharsets.UTF_8)));
        byte[] z = sha3_256(concat(this.masterKey, "mlkem768-z".getBytes(StandardCharsets.UTF_8)));
        MLKEMKeyPairGenerator gen = new MLKEMKeyPairGenerator();
        gen.init(new MLKEMKeyGenerationParameters(RNG, MLKEMParameters.ml_kem_768));
        AsymmetricCipherKeyPair pair = gen.internalGenerateKeyPair(d, z);
        this.kemPub = (MLKEMPublicKeyParameters) pair.getPublic();
        this.kemPriv = (MLKEMPrivateKeyParameters) pair.getPrivate();
        Arrays.fill(d, (byte) 0);
        Arrays.fill(z, (byte) 0);
    }

    public static boolean isEncrypted(String val) {
        return val != null && (val.startsWith(PREFIX_PQC) || val.startsWith(PREFIX_V1));
    }

    public String seal(String plaintext, String aad) {
        if (plaintext == null) return "";
        if (isEncrypted(plaintext)) return plaintext;
        try {
            MLKEMGenerator kemGen = new MLKEMGenerator(RNG);
            SecretWithEncapsulation enc = kemGen.generateEncapsulated(kemPub);
            byte[] kemCt = enc.getEncapsulation();
            byte[] pqSecret = enc.getSecret();
            byte[] dek = deriveDek(pqSecret, aad);
            byte[] nonce = new byte[12];
            RNG.nextBytes(nonce);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dek, "AES"), new GCMParameterSpec(128, nonce));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            Arrays.fill(pqSecret, (byte) 0);
            Arrays.fill(dek, (byte) 0);

            Base64.Encoder b64 = Base64.getEncoder();
            return PREFIX_PQC + b64.encodeToString(kemCt) + ":" + b64.encodeToString(nonce) + ":" + b64.encodeToString(ct);
        } catch (Exception e) {
            throw new IllegalStateException("抗量子信封加密失败", e);
        }
    }

    public String open(String maybeCipher, String aad) {
        return open(maybeCipher, aad, false);
    }

    public String open(String maybeCipher, String aad, boolean strictPqcOnly) {
        if (maybeCipher == null || !isEncrypted(maybeCipher)) {
            return maybeCipher;
        }
        if (strictPqcOnly && !maybeCipher.startsWith(PREFIX_PQC)) {
            throw new IllegalStateException("STRICT_PQC_ONLY 单轨模式下已拒绝经典密文 enc:v1:");
        }
        try {
            Base64.Decoder b64 = Base64.getDecoder();
            byte[] dek;
            byte[] nonce;
            byte[] ct;
            if (maybeCipher.startsWith(PREFIX_PQC)) {
                String[] parts = maybeCipher.split(":", -1);
                if (parts.length != 5) throw new IllegalArgumentException("非法抗量子信封格式");
                byte[] kemCt = b64.decode(parts[2]);
                nonce = b64.decode(parts[3]);
                ct = b64.decode(parts[4]);
                MLKEMExtractor extractor = new MLKEMExtractor(kemPriv);
                byte[] pqSecret = extractor.extractSecret(kemCt);
                dek = deriveDek(pqSecret, aad);
                Arrays.fill(pqSecret, (byte) 0);
            } else {
                String[] parts = maybeCipher.split(":", -1);
                if (parts.length != 4) throw new IllegalArgumentException("非法经典信封格式");
                nonce = b64.decode(parts[2]);
                ct = b64.decode(parts[3]);
                dek = Arrays.copyOf(masterKey, 32);
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dek, "AES"), new GCMParameterSpec(128, nonce));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] plain = cipher.doFinal(ct);
            Arrays.fill(dek, (byte) 0);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("加密信封解封失败（密钥或 AAD 不匹配）", e);
        }
    }

    public static String hashPassword(String rawPassword) {
        byte[] salt = new byte[16];
        RNG.nextBytes(salt);
        byte[] dk = pbkdf2(rawPassword, salt, PBKDF2_ITER);
        Base64.Encoder b64 = Base64.getEncoder();
        return PWD_PREFIX + b64.encodeToString(salt) + ":" + b64.encodeToString(dk);
    }

    public static boolean verifyPassword(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null || !storedHash.startsWith("pbkdf2:")) {
            return false;
        }
        String[] parts = storedHash.split(":", -1);
        if (parts.length != 4) return false;
        try {
            int iter = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            byte[] actual = pbkdf2(rawPassword, salt, iter);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    public static void validatePasswordStrength(String pwd) {
        if (pwd == null || pwd.length() < 8) {
            throw new IllegalArgumentException("密码长度不得少于 8 位");
        }
        int classes = 0;
        if (pwd.chars().anyMatch(Character::isUpperCase)) classes++;
        if (pwd.chars().anyMatch(Character::isLowerCase)) classes++;
        if (pwd.chars().anyMatch(Character::isDigit)) classes++;
        if (pwd.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) classes++;
        if (classes < 3) {
            throw new IllegalArgumentException("密码须至少包含大写字母、小写字母、数字、特殊符号中的 3 类");
        }
    }

    private byte[] deriveDek(byte[] pqSecret, String aad) {
        byte[] aadBytes = aad == null ? new byte[0] : aad.getBytes(StandardCharsets.UTF_8);
        return sha3_256(concat(pqSecret, concat(masterKey, aadBytes)));
    }

    private static byte[] pbkdf2(String pwd, byte[] salt, int iter) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pwd.toCharArray(), salt, iter, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 计算失败", e);
        }
    }

    private static byte[] sha3_256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA3-256").digest(input);
        } catch (Exception e) {
            throw new IllegalStateException("SHA3-256 不可用", e);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
