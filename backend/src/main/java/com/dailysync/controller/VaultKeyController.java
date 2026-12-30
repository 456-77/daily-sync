package com.dailysync.controller;

import com.dailysync.auth.UserContext;
import com.dailysync.common.ApiResponse;
import com.dailysync.common.ClientIp;
import com.dailysync.dto.VaultKeyResponse;
import com.dailysync.dto.VaultKeyUpdateRequest;
import com.dailysync.service.VaultSecurityService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 仓库加密访问的密钥包接口（0.40.24，JWT 保护，按仓库名寻址与同步接口一致）。
 *
 * <p>GET 不建仓（仓库不存在 404）；PUT 走 findOrCreate（与同步首次建仓语义一致）。
 * 密钥包是客户端密码派生 KEK 包裹 DEK 的 JSON——服务端只存不解析（见 VaultCrypto）。
 */
@RestController
@RequestMapping("/api/v1/sync/vault-key")
@RequiredArgsConstructor
public class VaultKeyController {

    private final VaultSecurityService vaultSecurityService;
    private final ClientIp clientIp;

    /** 读取仓库加密状态与密钥包。 */
    @GetMapping
    public ApiResponse<VaultKeyResponse> get(@RequestParam("vault") String vault) {
        return ApiResponse.ok(vaultSecurityService.getKey(UserContext.userId(), vault));
    }

    /** 开启 / 更新密钥包 / 关闭仓库加密。 */
    @PutMapping
    public ApiResponse<VaultKeyResponse> update(@RequestParam("vault") String vault,
                                                @RequestBody VaultKeyUpdateRequest req,
                                                HttpServletRequest request) {
        return ApiResponse.ok(vaultSecurityService.updateKey(
                UserContext.userId(), vault, req, clientIp.of(request)));
    }
}
