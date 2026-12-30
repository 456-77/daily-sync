package com.dailysync.dto;

/** 发送 SMTP 测试邮件（POST /api/v1/admin/smtp/test，仅管理员）；to 省略时用管理员账号邮箱。 */
public record SmtpTestRequest(String to) {
}
