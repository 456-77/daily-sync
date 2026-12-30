package com.dailysync.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dailysync.common.BizException;
import com.dailysync.dto.UserInfoResponse;
import com.dailysync.dto.VaultKeyResponse;
import com.dailysync.dto.VaultKeyUpdateRequest;
import com.dailysync.entity.User;
import com.dailysync.entity.Vault;
import com.dailysync.mapper.UserMapper;
import com.dailysync.mapper.VaultMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;

/**
 * 仓库加密访问的安全服务（0.40.24，用户需求「仓库进行加密访问」）。
 *
 * <p>职责：
 * <ul>
 *   <li>仓库密钥包的读取/写入（开启、改密、关闭加密）——服务端只存不解析 keyBlob；</li>
 *   <li>恢复邮箱的绑定（发送验证码 → 校验 → 写 users.email + email_verified=1）；</li>
 *   <li>忘记仓库密码的托管恢复（发码 → 校验 → 服务端主密钥解 recovery_blob 得 DEK 返回）。</li>
 * </ul>
 *
 * <p>用户确认的方案是「邮箱托管恢复」：服务端持有主密钥可解出 DEK，属于约定好的降级
 * 端到端加密（防云端存储外泄、不防服务端/邮箱持有人）。真正的密码包裹在 keyBlob 里，
 * 服务端永远解不开。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VaultSecurityService {

    private static final int DEK_BYTES = 32;

    private final VaultService vaultService;
    private final VaultMapper vaultMapper;
    private final UserMapper userMapper;
    private final AuditService auditService;
    private final VerificationCodeService codeService;
    private final MailService mailService;

    /** 托管恢复主密钥（服务端加密 recovery_blob）；生产用环境变量 VAULT_MASTER_KEY 覆盖。 */
    @Value("${daily-sync.vault.master-key:}")
    private String masterKey;

    // ------------------------------------------------------------ 仓库密钥包

    /** 读取仓库加密状态与密钥包（不建仓：仓库不存在按 404 由 ownedVaultByName 抛）。 */
    public VaultKeyResponse getKey(Long userId, String vaultName) {
        Vault vault = vaultService.ownedVaultByName(userId, vaultName);
        boolean encrypted = VaultService.isEncrypted(vault);
        return new VaultKeyResponse(encrypted, encrypted ? vault.getKeyBlob() : null,
                encrypted ? vault.getRecoveryKeyBlob() : null);
    }

    /**
     * 开启 / 更新密钥包 / 关闭加密。
     *
     * <p>encrypted=true：keyBlob 必须像样（客户端密码包裹 DEK 的 JSON）；recoveryDek（base64 32B）
     * 存在时用主密钥加密成 recovery_blob 存起来（邮箱托管恢复的落点），省略则保留旧值。
     * encrypted=false：清空 key_blob / recovery_blob 并解除标记（云端密文保留，客户端关闭时
     * 会重新以明文覆盖上传）。
     */
    @Transactional
    public VaultKeyResponse updateKey(Long userId, String vaultName, VaultKeyUpdateRequest req, String ip) {
        Vault vault = vaultService.findOrCreateVault(userId, vaultName);
        if (!req.encrypted()) {
            boolean was = VaultService.isEncrypted(vault);
            vaultMapper.update(null, Wrappers.<Vault>lambdaUpdate()
                    .eq(Vault::getId, vault.getId())
                    .set(Vault::getEncrypted, 0)
                    .set(Vault::getKeyBlob, null)
                    .set(Vault::getRecoveryBlob, null)
                    .set(Vault::getRecoveryKeyBlob, null));
            if (was) {
                auditService.record(userId, vault.getId(), AuditService.Action.VAULT_UNENCRYPT,
                        "关闭仓库加密访问: " + vault.getName(), ip);
            }
            return new VaultKeyResponse(false, null, null);
        }
        if (!VaultCrypto.looksLikeKeyBlob(req.keyBlob())) {
            throw new BizException(HttpStatus.BAD_REQUEST, "密钥包格式不正确");
        }
        String recoveryBlob = vault.getRecoveryBlob();
        String recoveryDek = req.recoveryDek();
        if (recoveryDek != null && !recoveryDek.isBlank()) {
            byte[] dek;
            try {
                dek = Base64.getDecoder().decode(recoveryDek.trim());
            } catch (IllegalArgumentException e) {
                dek = null;
            }
            if (dek == null || dek.length != DEK_BYTES) {
                throw new BizException(HttpStatus.BAD_REQUEST, "恢复密钥格式不正确（需要 32 字节 DEK 的 base64）");
            }
            if (masterKey == null || masterKey.isBlank()) {
                throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "服务端未配置恢复主密钥，无法启用邮箱恢复");
            }
            recoveryBlob = VaultCrypto.encryptRecovery(vault.getId(), dek, masterKey);
        }
        String recoveryKeyBlob = vault.getRecoveryKeyBlob();
        String incomingRecoveryKey = req.recoveryKeyBlob();
        if (incomingRecoveryKey != null && !incomingRecoveryKey.isBlank()) {
            if (!VaultCrypto.looksLikeRecoveryKeyBlob(incomingRecoveryKey)) {
                throw new BizException(HttpStatus.BAD_REQUEST, "离线恢复密钥包裹格式不正确");
            }
            recoveryKeyBlob = incomingRecoveryKey;
        }
        vaultMapper.update(null, Wrappers.<Vault>lambdaUpdate()
                .eq(Vault::getId, vault.getId())
                .set(Vault::getEncrypted, 1)
                .set(Vault::getKeyBlob, req.keyBlob())
                .set(Vault::getRecoveryBlob, recoveryBlob)
                .set(Vault::getRecoveryKeyBlob, recoveryKeyBlob));
        auditService.record(userId, vault.getId(), AuditService.Action.VAULT_ENCRYPT,
                "开启/更新仓库加密访问: " + vault.getName()
                        + (recoveryBlob != null ? "（含邮箱托管恢复）" : "")
                        + (recoveryKeyBlob != null ? "（含离线恢复密钥）" : ""), ip);
        return new VaultKeyResponse(true, req.keyBlob(), recoveryKeyBlob);
    }

    // ------------------------------------------------------------ 恢复邮箱绑定

    /** 发送绑定恢复邮箱的验证码（发到待绑定邮箱，验证成功后写入 users.email + email_verified=1）。 */
    public void sendEmailBindCode(Long userId, String email) {
        String target = normalizeEmail(email);
        User user = requireUser(userId);
        ensureEmailFree(userId, target);
        String code = codeService.issue(emailKey(userId), target);
        mailService.send(target, "Quick Note 恢复邮箱验证码",
                "您正在为 Quick Note 账号「" + user.getUsername() + "」绑定恢复邮箱。\n\n"
                        + "验证码：" + code + "\n\n"
                        + "10 分钟内有效。绑定后忘记加密仓库密码时可凭邮箱验证重置。\n"
                        + "如非本人操作请忽略本邮件。");
    }

    /** 校验验证码并把邮箱写为已验证的恢复邮箱. */
    @Transactional
    public UserInfoResponse verifyEmailBind(Long userId, String email, String code, String ip) {
        String target = normalizeEmail(email);
        if (!codeService.verify(emailKey(userId), target, code)) {
            throw new BizException(HttpStatus.BAD_REQUEST, "验证码错误或已过期，请重新获取");
        }
        User user = requireUser(userId);
        ensureEmailFree(userId, target);
        userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .eq(User::getId, userId)
                .set(User::getEmail, target)
                .set(User::getEmailVerified, 1));
        user.setEmail(target);
        user.setEmailVerified(1);
        auditService.record(userId, null, AuditService.Action.EMAIL_BIND,
                "绑定恢复邮箱: " + MailService.maskEmail(target), ip);
        return new UserInfoResponse(user.getId(), user.getUsername(), user.getNickName(),
                user.getEmail(), user.getRole(), user.getCreatedAt());
    }

    // ------------------------------------------------------------ 忘记仓库密码（邮箱托管恢复）

    /** 向已验证的恢复邮箱发送重置验证码，返回脱敏邮箱。 */
    public String sendRecoveryCode(Long userId, String vaultName) {
        Vault vault = vaultService.ownedVaultByName(userId, vaultName);
        requireRecoverable(vault);
        User user = requireVerifiedEmail(userId);
        String key = recoveryKey(userId, vault.getId());
        String code = codeService.issue(key, user.getEmail());
        mailService.send(user.getEmail(), "Quick Note 重置仓库访问密码",
                "您正在重置加密仓库「" + vault.getName() + "」的访问密码。\n\n"
                        + "验证码：" + code + "\n\n"
                        + "10 分钟内有效。重置后将设置新的仓库密码（原密码作废）。\n"
                        + "如非本人操作请忽略本邮件。");
        return MailService.maskEmail(user.getEmail());
    }

    /** 校验恢复验证码 → 服务端主密钥解 recovery_blob → 返回 DEK（base64）。 */
    @Transactional
    public String verifyRecovery(Long userId, String vaultName, String code, String ip) {
        Vault vault = vaultService.ownedVaultByName(userId, vaultName);
        requireRecoverable(vault);
        User user = requireVerifiedEmail(userId);
        if (!codeService.verify(recoveryKey(userId, vault.getId()), user.getEmail(), code)) {
            throw new BizException(HttpStatus.BAD_REQUEST, "验证码错误或已过期，请重新获取");
        }
        if (masterKey == null || masterKey.isBlank()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "服务端未配置恢复主密钥，无法恢复");
        }
        byte[] dek = VaultCrypto.decryptRecovery(vault.getId(), vault.getRecoveryBlob(), masterKey);
        if (dek == null || dek.length != DEK_BYTES) {
            throw new BizException(HttpStatus.INTERNAL_SERVER_ERROR, "恢复数据损坏（可能服务端主密钥已更换），无法恢复");
        }
        auditService.record(userId, vault.getId(), AuditService.Action.VAULT_RECOVERY,
                "邮箱验证重置仓库密码: " + vault.getName(), ip);
        return Base64.getEncoder().encodeToString(dek);
    }

    // ------------------------------------------------------------ 私有

    private void requireRecoverable(Vault vault) {
        if (!VaultService.isEncrypted(vault)) {
            throw new BizException(HttpStatus.BAD_REQUEST, "该仓库未开启加密访问");
        }
        if (vault.getRecoveryBlob() == null || vault.getRecoveryBlob().isBlank()) {
            throw new BizException(HttpStatus.BAD_REQUEST, "该仓库未设置邮箱恢复，无法通过邮箱重置密码");
        }
    }

    private User requireVerifiedEmail(Long userId) {
        User user = requireUser(userId);
        if (user.getEmail() == null || user.getEmail().isBlank()
                || user.getEmailVerified() == null || user.getEmailVerified() != 1) {
            throw new BizException(HttpStatus.BAD_REQUEST, "请先绑定并验证恢复邮箱");
        }
        return user;
    }

    private User requireUser(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(HttpStatus.UNAUTHORIZED, "用户不存在");
        }
        return user;
    }

    private void ensureEmailFree(Long userId, String email) {
        Long taken = userMapper.selectCount(Wrappers.<User>lambdaQuery()
                .eq(User::getEmail, email)
                .ne(User::getId, userId));
        if (taken != null && taken > 0) {
            throw new BizException(HttpStatus.CONFLICT, "邮箱已被占用");
        }
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    private static String emailKey(Long userId) {
        return "email:" + userId;
    }

    private static String recoveryKey(Long userId, Long vaultId) {
        return "recovery:" + userId + ":" + vaultId;
    }
}
