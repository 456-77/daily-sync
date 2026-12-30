package com.dailysync.dto;

/** 恢复验证码已发送的响应：脱敏后的接收邮箱（如 ab***@qq.com）。 */
public record VaultRecoveryCodeResponse(String email) {
}
