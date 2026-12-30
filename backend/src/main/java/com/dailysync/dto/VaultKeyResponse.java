package com.dailysync.dto;

/**
 * 仓库加密状态与密钥包（GET/PUT /api/v1/sync/vault-key）。
 *
 * @param encrypted        是否开启云端端到端加密（0.40.28 起客户端同时本地加密存储）
 * @param keyBlob          客户端密码包裹 DEK 的密钥包（加密仓库才有；服务端只存不解析）
 * @param recoveryKeyBlob  客户端离线恢复密钥包裹（0.40.28；服务端只存不解析，可能为 null）
 */
public record VaultKeyResponse(boolean encrypted, String keyBlob, String recoveryKeyBlob) {
}
