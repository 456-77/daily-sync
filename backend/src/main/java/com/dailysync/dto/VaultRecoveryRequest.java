package com.dailysync.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 忘记仓库密码：向已验证的恢复邮箱发送恢复验证码（POST /api/v1/me/vault-recovery/send-code）。 */
public record VaultRecoveryRequest(@NotBlank @Size(max = 64) String vault) {
}
