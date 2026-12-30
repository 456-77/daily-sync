package com.dailysync.dto;

/**
 * 更新服务端邮件发送配置（PUT /api/v1/admin/smtp，仅管理员）。
 *
 * <p>host 留空 = 清空软件内配置（回落服务器环境变量 SMTP_* / 未配置）；
 * password 留空 = 沿用已保存的密码（接口不回显密码，编辑时不必重输）。
 */
public record SmtpSettingsUpdateRequest(
        String host,
        Integer port,
        String username,
        String password,
        String from,
        Boolean ssl,
        Boolean starttls) {
}
