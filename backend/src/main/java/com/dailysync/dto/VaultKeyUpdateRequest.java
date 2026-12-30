package com.dailysync.dto;

/**
 * 开启/更新/关闭仓库加密访问（PUT /api/v1/sync/vault-key）。
 *
 * @param encrypted    true=开启或更新密钥包；false=关闭加密（服务端清空密钥包与恢复包裹）
 * @param keyBlob      客户端生成的密钥包（密码经 KDF 派生 KEK 包裹 DEK 的 JSON）；encrypted=true 时必填
 * @param recoveryDek  DEK 的 base64（32 字节）：服务端用主密钥加密后存 recovery_blob 供
 *                     「邮箱托管恢复」；省略时保留原有 recovery_blob
 * @param recoveryKeyBlob 离线恢复密钥包裹（0.40.28，客户端随机恢复密钥包裹 DEK 的 JSON）；
 *                        非空时校验并保存，省略/null 保留原有值
 */
public record VaultKeyUpdateRequest(boolean encrypted, String keyBlob, String recoveryDek,
                                    String recoveryKeyBlob) {
}
