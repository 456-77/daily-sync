package com.dailysync.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 忘记仓库密码：校验恢复验证码（POST /api/v1/me/vault-recovery/verify）。 */
public record VaultRecoveryVerifyRequest(
        @NotBlank @Size(max = 64) String vault,
        @NotBlank @Size(max = 12) String code) {
}
