package com.dailysync.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 服务端软件内可配置项（app_settings 表，0.40.25/服务端 0.40.24 配套）：
 * 键值对存储，目前只有 `smtp` 一行（邮件发送 SMTP 配置 JSON，管理员在客户端设置里保存）。
 * 值里含 SMTP 授权码明文——与服务器 .env 同级机密，只存在服务端库、接口永不回显密码。
 */
@Data
@TableName("app_settings")
public class AppSetting {
    @TableId(type = IdType.INPUT)
    private String k;
    private String v;
    private LocalDateTime updatedAt;
}
