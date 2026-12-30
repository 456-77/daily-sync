package com.dailysync.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 校验恢复邮箱验证码并绑定（POST /api/v1/me/email/verify）。 */
public record EmailVerifyRequest(
        @NotBlank @Email(message = "邮箱格式不正确") @Size(max = 128, message = "邮箱最长 128 个字符") String email,
        @NotBlank @Size(max = 12) String code) {
}
