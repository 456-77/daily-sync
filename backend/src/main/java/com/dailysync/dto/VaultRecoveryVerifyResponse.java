package com.dailysync.dto;

/**
 * 邮箱验证码通过后的恢复响应：托管恢复包裹解出的 DEK（base64，32 字节）。
 * 客户端用它重新设置仓库密码（重新包裹成新的 keyBlob 再 PUT vault-key）。
 */
public record VaultRecoveryVerifyResponse(String dek) {
}
