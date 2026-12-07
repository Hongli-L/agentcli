package com.agentcli.cli;

import com.agentcli.mcp.McpServerManager;
import com.agentcli.mcp.testutil.FakeMcpTransport;
import com.agentcli.tool.ToolRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LauncherTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void helpFlagPrintsUsage() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Launcher.run(new String[]{"--help"}, new PrintStream(out, true, StandardCharsets.UTF_8), System.err);
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("AgentCLI"));
        assertTrue(text.contains("--prompt"));
        assertTrue(text.contains("--mcp"), "接线完成后 --help 必须重新列出 --mcp");
    }

    @Test
    void versionFlagPrintsVersion() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Launcher.run(new String[]{"-v"}, new PrintStream(out, true, StandardCharsets.UTF_8), System.err);
        assertTrue(out.toString(StandardCharsets.UTF_8).contains(Launcher.VERSION));
    }

    @Test
    void mcpFlagLoadsAndStartsConfiguredServer(@TempDir Path projectDir) throws Exception {
        writeConfig(projectDir, "{\"mcpServers\":{\"demo\":{\"command\":\"demo-cmd\"}}}");
        ToolRegistry registry = new ToolRegistry(projectDir.toString());
        McpServerManager manager = new McpServerManager(registry, projectDir, fakeTransport());

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            Launcher.startMcpServers(true, manager, new PrintStream(err, true, StandardCharsets.UTF_8));

            String status = manager.formatStatus();
            assertTrue(status.contains("ready"), status);
            assertTrue(status.contains("1 tool"), status);
            assertTrue(registry.hasTool("mcp__demo__echo"), "MCP 工具应注册进工具表");
            assertTrue(err.toString(StandardCharsets.UTF_8).contains("1 个就绪"),
                    err.toString(StandardCharsets.UTF_8));
        } finally {
            manager.close();
        }
    }

    @Test
    void withoutMcpFlagNothingIsLoadedOrStarted(@TempDir Path projectDir) throws Exception {
        writeConfig(projectDir, "{\"mcpServers\":{\"demo\":{\"command\":\"demo-cmd\"}}}");
        ToolRegistry registry = new ToolRegistry(projectDir.toString());
        McpServerManager manager = new McpServerManager(registry, projectDir, fakeTransport());

        Launcher.startMcpServers(false, manager, new PrintStream(new ByteArrayOutputStream()));

        assertTrue(manager.servers().isEmpty(), "未传 --mcp 不应读取配置");
        assertFalse(registry.hasTool("mcp__demo__echo"), "未传 --mcp 不应注册工具");
    }

    @Test
    void malformedConfigDegradesWithoutBlockingStartup(@TempDir Path projectDir) throws Exception {
        writeConfig(projectDir, "{ not-json");
        ToolRegistry registry = new ToolRegistry(projectDir.toString());
        McpServerManager manager = new McpServerManager(registry, projectDir, fakeTransport());

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Launcher.startMcpServers(true, manager, new PrintStream(err, true, StandardCharsets.UTF_8));

        assertTrue(err.toString(StandardCharsets.UTF_8).contains("已跳过 MCP 启动"),
                err.toString(StandardCharsets.UTF_8));
        assertTrue(manager.servers().isEmpty(), "配置失败时不应留下半启动状态");
    }

    private static void writeConfig(Path projectDir, String json) throws Exception {
        Path configDir = projectDir.resolve(".agentcli");
        Files.createDirectories(configDir);
        Files.writeString(configDir.resolve("mcp.json"), json);
    }

    private static McpServerManager.TransportFactory fakeTransport() {
        Map<String, JsonNode> responses = Map.of(
                "initialize", resultOf("{\"capabilities\":{\"tools\":{}}}"),
                "tools/list", resultOf("{\"tools\":[{\"name\":\"echo\","
                        + "\"description\":\"echo tool\",\"inputSchema\":{\"type\":\"object\"}}]}"));
        return config -> new FakeMcpTransport(responses);
    }

    private static JsonNode resultOf(String json) {
        try {
            ObjectNode root = MAPPER.createObjectNode();
            root.set("result", MAPPER.readTree(json));
            return root;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
