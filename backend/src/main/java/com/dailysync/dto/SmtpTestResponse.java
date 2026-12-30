package com.dailysync.dto;

/** SMTP 测试邮件结果：to 为脱敏后的收件邮箱。 */
public record SmtpTestResponse(boolean sent, String to) {
}
