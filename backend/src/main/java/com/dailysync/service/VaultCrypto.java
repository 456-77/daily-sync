package com.dailysync.service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 仓库端到端加密（0.40.24 用户需求「仓库进行加密访问」）的服务端纯工具。
 *
 * <p>服务端**不持有**客户端密码派生的 KEK/DEK，只做三件事：
 * <ol>
 *   <li>密文信封 / 附件密文魔数 / 密钥包的格式校验——拦住未升级的旧客户端把明文
 *       推进入加密仓库（那会打穿端到端加密）；</li>
 *   <li>托管恢复包裹的加解密：服务端主密钥（{@code daily-sync.vault.master-key}，
 *       SHA-256 派生 256 位）AES-256-GCM 加密 DEK，AAD 绑定 vaultId——这是用户选择的
 *       「邮箱托管恢复」的落点（服务端可解，属约定好的降级 E2EE）；</li>
 *   <li>内容上限常量。</li>
 * </ol>
 *
 * <p>客户端密文格式（任一改动必须两侧同步）：
 * <ul>
 *   <li>正文信封：{@code {"qnEnc":1,"ct":"<base64(iv[12]|tag[16]|ciphertext)>"}}；</li>
 *   <li>附件密文：以 ASCII 魔数 {@code QNC1} 开头（分块 AES-GCM，客户端自解析）；</li>
 *   <li>密钥包 keyBlob：客户端 JSON（{@code qnVaultKey/kdf/iter/salt/wrapped}），服务端只存不解析。</li>
 * </ul>
 */
public final class VaultCrypto {

    /** 普通仓库单条正文上限（按字符，2026-12-14 从 1MB 放宽到 4MB——保持原语义）。 */
    public static final int MAX_PLAIN_CONTENT_CHARS = 4_194_304;

    /**
     * 加密仓库单条信封上限（按字符）：明文最多 4M 字符（中文 UTF-8 约 12MB 字节），
     * AES-GCM 密文再 base64 约 ×1.33 → 留给 12M 字符余量；DB content 为 MEDIUMTEXT（16MB）。
     */
    public static final int MAX_ENCRYPTED_CONTENT_CHARS = 12_000_000;

    /** 附件密文魔数（客户端上传的加密附件必须以它开头）。 */
    public static final byte[] ATTACHMENT_MAGIC = {'Q', 'N', 'C', '1'};

    /** 正文密文信封的固定前缀；客户端按 {@code {"qnEnc":1,"ct":"…"}} 原样写出。 */
    private static final String ENVELOPE_PREFIX = "{\"qnEnc\":1,\"ct\":\"";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;

    private VaultCrypto() {
    }

    /**
     * 正文是否是合法的密文信封：固定形状 {@code {"qnEnc":1,"ct":"<base64>"}}，
     * ct 为 base64（长度 ≥28 字节 = iv+tag，且 4 的倍数）。纯字符扫描，不解 JSON
     *（单条可达数 MB，逐条 parse 太贵）。
     */
    public static boolean isEnvelope(String content) {
        if (content == null) {
            return false;
        }
        if (!content.startsWith(ENVELOPE_PREFIX) || !content.endsWith("\"}")) {
            return false;
        }
        int end = content.length() - 2;
        int len = end - ENVELOPE_PREFIX.length();
        // iv(12)+tag(16)=28 字节 → base64 至少 40 字符（含 4 的倍数）
        if (len < 40 || len % 4 != 0) {
            return false;
        }
        for (int i = ENVELOPE_PREFIX.length(); i < end; i++) {
            char c = content.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '=';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /**
     * keyBlob 基本形状校验：客户端密码包裹 DEK 的 JSON（服务端不解析字段语义——
     * 用密码解开只能由客户端完成——只挡空串/垃圾/超大值）。
     */
    public static boolean looksLikeKeyBlob(String keyBlob) {
        if (keyBlob == null || keyBlob.isEmpty()) {
            return false;
        }
        if (keyBlob.length() < 60 || keyBlob.length() > 8192) {
            return false;
        }
        return keyBlob.startsWith("{") && keyBlob.endsWith("}")
                && keyBlob.contains("\"qnVaultKey\"")
                && keyBlob.contains("\"salt\"")
                && keyBlob.contains("\"wrapped\"");
    }

    /**
     * 离线恢复密钥包裹基本形状校验（0.40.28）：与 `qnVaultKey` 同构的 `qnRecoveryKey` JSON，
     * 服务端只挡垃圾/空串/超大值，不解析内容。
     */
    public static boolean looksLikeRecoveryKeyBlob(String blob) {
        if (blob == null || blob.isEmpty()) {
            return false;
        }
        if (blob.length() < 60 || blob.length() > 8192) {
            return false;
        }
        return blob.startsWith("{") && blob.endsWith("}")
                && blob.contains("\"qnRecoveryKey\"")
                && blob.contains("\"salt\"")
                && blob.contains("\"wrapped\"");
    }

    /** 托管恢复包裹的 AAD：绑定仓库 id（防止把 A 仓库的 recovery_blob 挪到 B 仓库使用）。 */
    private static byte[] recoveryAad(long vaultId) {
        return ("qn-recovery-v1|" + vaultId).getBytes(StandardCharsets.UTF_8);
    }

    /** 主密钥派生：SHA-256(secret) → AES-256 密钥（任意长度口令都行，生产用 ≥32 字节随机串）。 */
    private static SecretKeySpec masterKey(String masterSecret) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(masterSecret.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(digest, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /**
     * 加密托管恢复包裹：AES-256-GCM(masterKey, DEK)，返回 base64(iv[12]|tag[16]|ciphertext)。
     */
    public static String encryptRecovery(long vaultId, byte[] dek, String masterSecret) {
        try {
            byte[] iv = new byte[GCM_IV_LEN];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, masterKey(masterSecret), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(recoveryAad(vaultId));
            byte[] ct = cipher.doFinal(dek);
            byte[] out = new byte[GCM_IV_LEN + ct.length];
            System.arraycopy(iv, 0, out, 0, GCM_IV_LEN);
            System.arraycopy(ct, 0, out, GCM_IV_LEN, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("恢复包裹加密失败", e);
        }
    }

    /**
     * 解密托管恢复包裹（邮箱验证码通过后调用）→ 原始 DEK 字节（通常 32 字节）。
     * 解不开（密文损坏/主密钥换过）返回 null，由调用方报错。
     */
    public static byte[] decryptRecovery(long vaultId, String recoveryBlob, String masterSecret) {
        try {
            byte[] raw = Base64.getDecoder().decode(recoveryBlob);
            if (raw.length <= GCM_IV_LEN) {
                return null;
            }
            byte[] iv = new byte[GCM_IV_LEN];
            System.arraycopy(raw, 0, iv, 0, GCM_IV_LEN);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, masterKey(masterSecret), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(recoveryAad(vaultId));
            return cipher.doFinal(raw, GCM_IV_LEN, raw.length - GCM_IV_LEN);
        } catch (Exception e) {
            return null;
        }
    }
}
