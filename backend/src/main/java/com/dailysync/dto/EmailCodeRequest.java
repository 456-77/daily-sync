package com.dailysync.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 发送绑定恢复邮箱的验证码（POST /api/v1/me/email/send-code）。 */
public record EmailCodeRequest(
        @NotBlank @Email(message = "邮箱格式不正确") @Size(max = 128, message = "邮箱最长 128 个字符") String email) {
}
