package com.dailysync.dto;

import java.time.LocalDateTime;

/**
 * 仓库信息。
 *
 * @param version   仓库当前版本号（拉取游标），客户端首次全量拉取用 since=0
 * @param encrypted 是否已开启云端端到端加密（网页端据此提示「请在客户端查看」）
 */
public record VaultResponse(Long id, String name, long version, boolean encrypted, LocalDateTime createdAt) {
}
