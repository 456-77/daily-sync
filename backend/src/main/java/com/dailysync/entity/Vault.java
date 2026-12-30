package com.dailysync.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 仓库（vaults 表）：一个 Obsidian 库。
 * 记录按仓库隔离，同一用户可建多个仓库（用户内名称唯一）。
 */
@Data
@TableName("vaults")
public class Vault {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String name;
    /** 仓库级单调递增版本号，兼作拉取游标：推送产生实际变更时 +1，客户端以它做增量拉取 */
    private Long version;
    /**
     * 1=已开启云端端到端加密（0.40.24）：正文/附件只收密文信封，服务端不解析；
     * 网页端读接口对该仓库关闭（见 VaultService#ownedVaultForWeb）。
     */
    private Integer encrypted;
    /**
     * 密钥包（客户端密码派生的 KEK 包裹 DEK 的 JSON，服务端只存不解析）。
     * 加密仓库必有；关闭加密时清空。
     */
    private String keyBlob;
    /**
     * 托管恢复包裹：服务端主密钥（daily-sync.vault.master-key）加密的 DEK，
     * 邮箱验证码通过后可解出 —— 「邮箱托管恢复」的落点（降级 E2EE，按用户选择）。
     */
    private String recoveryBlob;
    /**
     * 离线恢复密钥包裹（0.40.28）：客户端用随机恢复密钥派生 KEK 包裹 DEK 的 JSON，
     * 服务端只存不解析——忘记密码且收不到邮箱验证码时，客户端凭离线保存的恢复密钥解出 DEK。
     */
    private String recoveryKeyBlob;
    private LocalDateTime createdAt;
}
