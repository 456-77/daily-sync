package com.dailysync.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
/** 登录请求。 */
public class LoginRequest {
    // 上限只为挡住超长输入（无鉴权入口，BCrypt 对超长密码会直接抛异常）：
    // 合法用户名是 3-32 位，密码注册时 8-64 位，这里放宽一档留余量
    @NotBlank
    @Size(max = 64)
    private String username;

    @NotBlank
    @Size(max = 128)
    private String password;
}
