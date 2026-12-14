# Changelog

## Unreleased

### Fixed

- CLI 启动参数拼写错误不再被静默忽略：遇到未知的 `-` / `--` 参数会抛出 `IllegalArgumentException`，由入口打印「参数错误」并以退出码 2 结束。

### Added

- `--mcp` 启动接线：读取 `~/.agentcli/mcp.json` 与项目 `.agentcli/mcp.json`，启动 stdio / HTTP server 并自动注册工具；配置解析失败只提示并降级，不阻塞 REPL。
- MCP 启动链路增加确定性测试（READY 状态、工具注册、未配置零副作用、坏配置降级）。
- MCP resource / prompt 通过虚拟工具 `list_resources` / `read_resource` / `get_prompt` 暴露，工具名统一为 `mcp__<server>__<tool>`。
- README 补充 MCP 配置、降级行为与 Windows `npx.cmd` 限制说明。
