package com.dailysync.dto;

/**
 * 服务端邮件发送（SMTP）配置视图（GET/PUT /api/v1/admin/smtp）。
 *
 * @param configured 是否已配置可用（DB 或环境变量）
 * @param source     来源：db=软件内保存（app_settings.smtp）；env=服务器环境变量 SMTP_*；none=未配置
 * @param hasPassword 是否已有密码（不回显；客户端编辑时留空表示沿用）
 */
public record SmtpSettingsResponse(
        boolean configured,
        String source,
        String host,
        int port,
        String username,
        String from,
        boolean ssl,
        boolean starttls,
        boolean hasPassword) {
}
