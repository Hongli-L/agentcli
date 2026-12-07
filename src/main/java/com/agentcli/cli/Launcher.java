package com.agentcli.cli;

import com.agentcli.agent.ReActAgent;
import com.agentcli.audit.AuditLog;
import com.agentcli.audit.AuditLlmClient;
import com.agentcli.audit.OrchestrationTrace;
import com.agentcli.common.AppConfig;
import com.agentcli.common.SandboxPolicy;
import com.agentcli.hitl.HitlToolRegistry;
import com.agentcli.hitl.TerminalHitlHandler;
import com.agentcli.llm.LlmClient;
import com.agentcli.llm.LlmClientFactory;
import com.agentcli.common.AnsiStyle;
import com.agentcli.common.AgentCliHighlighter;
import com.agentcli.skill.Skill;
import com.agentcli.mcp.McpServer;
import com.agentcli.lsp.LspContextInjector;
import com.agentcli.lsp.LspDiagnosticsFormatter;
import com.agentcli.lsp.LspLanguageDetector;
import com.agentcli.lsp.LspServerManager;
import com.agentcli.lsp.config.LspConfig;
import com.agentcli.lsp.config.LspConfigLoader;
import com.agentcli.mcp.McpServerManager;
import com.agentcli.mcp.McpServerStatus;
import com.agentcli.mcp.mention.MentionResolver;
import com.agentcli.skill.SkillRegistry;
import com.agentcli.skill.SkillStateStore;
import com.agentcli.store.SqliteStore;
import com.agentcli.tool.ToolRegistry;
import com.agentcli.tool.builtin.LoadSkillTool;

import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;

/**
 * AgentCLI 程序入口。
 */
public final class Launcher {

    public static final String VERSION = "1.0.0";

    private Launcher() {
    }

    public static void main(String[] args) {
        bootstrapRuntime();
        try {
            run(args, System.out, System.err);
        } catch (IllegalArgumentException e) {
            System.err.println("参数错误: " + e.getMessage());
            System.err.println("使用 --help 查看帮助。");
            System.exit(2);
        } catch (Exception e) {
            System.err.println("启动失败: " + e.getMessage());
            System.exit(1);
        }
    }

    static void run(String[] args, java.io.PrintStream out, java.io.PrintStream err) throws Exception {
        CliArgs cli = CliArgs.parse(args);

        if (cli.help) {
            printHelp(out);
            return;
        }
        if (cli.version) {
            out.println("AgentCLI " + VERSION);
            return;
        }

        AppConfig config = AppConfig.load();
        if (cli.provider != null && !cli.provider.isBlank()) {
            config.setDefaultProvider(CliArgs.normalizeProvider(cli.provider));
        }

        LlmClient rawClient = LlmClientFactory.createFromConfig(config);
        if (rawClient == null) {
            err.println("未找到可用的 API Key。请在 .env 或 ~/.agentcli/config.json 中配置至少一个 provider。");
            err.println("示例: GLM_API_KEY=your_key  或  DEEPSEEK_API_KEY=your_key");
            System.exit(1);
            return;
        }

        // 审计层：基于 v0.9.0 的 SQLite 持久化，落盘失败则降级为无审计模式
        AuditLog auditLog = null;
        try {
            auditLog = new AuditLog(SqliteStore.defaultStore());
        } catch (SQLException e) {
            err.println("[audit] 审计持久化不可用，已降级为无审计模式: " + e.getMessage());
        }
        LlmClient client = auditLog != null ? new AuditLlmClient(rawClient, auditLog) : rawClient;

        String projectPath = cli.projectPath != null && !cli.projectPath.isBlank()
                ? cli.projectPath
                : System.getProperty("user.dir");
        TerminalHitlHandler hitlHandler = new TerminalHitlHandler(cli.hitl);

        // 技能系统：扫描 user / project 两级目录，注册 load_skill 工具
        Path userSkillsDir = Path.of(System.getProperty("user.home"), ".agentcli", "skills");
        Path projectSkillsDir = Path.of(projectPath, ".agentcli", "skills");
        Path skillsStateFile = Path.of(System.getProperty("user.home"), ".agentcli", "skills.json");
        SkillStateStore skillStateStore = new SkillStateStore(skillsStateFile);
        SkillRegistry skillRegistry = new SkillRegistry(userSkillsDir, projectSkillsDir, skillStateStore);
        skillRegistry.reload();

        ToolRegistry toolRegistry = auditLog != null
                ? new HitlToolRegistry(projectPath, hitlHandler, SandboxPolicy.secure(), auditLog)
                : new HitlToolRegistry(projectPath, hitlHandler, SandboxPolicy.secure());
        toolRegistry.register(new LoadSkillTool(skillRegistry));
        ReActAgent agent = new ReActAgent(client, toolRegistry);
        agent.setSkillRegistry(skillRegistry);

        LspServerManager lspManager = null;
        LspConfig lspConfig = null;
        if (cli.lsp) {
            lspConfig = new LspConfigLoader(projectPath).load();
            lspManager = new LspServerManager(lspConfig);
            LspContextInjector lspInjector = new LspContextInjector(
                    lspManager, lspConfig, new LspLanguageDetector(), new LspDiagnosticsFormatter());
            agent.setLspInjector(lspInjector);
        }

        InteractiveSession session = auditLog != null
                ? new InteractiveSession(agent, client, config, auditLog, skillRegistry, skillStateStore)
                : new InteractiveSession(agent, client, config, null, skillRegistry, skillStateStore);
        if (lspManager != null && lspConfig != null) {
            session.setLspManager(lspManager, lspConfig);
        }
        // v0.20.0：编排轨迹复用审计表落盘。无审计（SQLite 不可用）时保持 null，
        // 编排照常运行，只是不留时间线——观测能力降级，核心能力不降级。
        if (auditLog != null) {
            session.setOrchestrationTrace(new OrchestrationTrace(auditLog));
        }

        McpServerManager mcpManager = new McpServerManager(toolRegistry, Path.of(projectPath));
        session.setMcpManager(mcpManager);
        startMcpServers(cli.mcp, mcpManager, err);

        if (cli.prompt != null && !cli.prompt.isBlank()) {
            try {
                session.runTurn(cli.prompt, out);
            } finally {
                mcpManager.close();
            }
            return;
        }

        Charset consoleCharset = ConsoleCharsets.forConsole();
        PrintStream consoleOut = out == System.out
                ? new PrintStream(System.out, true, consoleCharset)
                : out;

        // 唯一接线点：仅 TTY 可用时组装 REPL 增强能力（补全 / 高亮 / 历史），
        // 非 TTY 传 null → BufferedReplReader，零副作用、不落盘。
        ReplEnhancements enh = null;
        if (ReplReader.isJlineAvailable()) {
            boolean colorEnabled = AnsiStyle.isEnabled() && !cli.noColor;
            ReplCompleter completer = new ReplCompleter(
                    LlmClientFactory::knownProviders,
                    () -> skillRegistry.allSkills().stream().map(Skill::name).toList(),
                    () -> mcpManager.servers().stream().map(McpServer::name).toList());
            AgentCliHighlighter highlighter = colorEnabled ? new AgentCliHighlighter(true) : null;
            ReplHistory history = new ReplHistory();
            enh = new ReplEnhancements(completer, highlighter, history);
        }
        ReplReader input = ReplReader.create(consoleCharset, consoleOut, enh);
        // v0.14.0：MCP 通知打印通道（复用 ReplReader.printAsync，安全不抢输入）+ REPL 自由文本 @mention 解析器
        mcpManager.setNotificationPrinter(input::printAsync);
        String home = System.getProperty("user.home");
        Path homePath = (home == null || home.isEmpty()) ? null : Paths.get(home);
        session.setMentionResolver(new MentionResolver(Path.of(projectPath), homePath));
        try {
            session.run(input, consoleOut);
        } finally {
            mcpManager.close();
        }
    }

    /** 在日志框架初始化前桥接环境变量到 JVM 系统属性。 */
    static void bootstrapRuntime() {
        bridgeEnvToSystemProperty("AGENTCLI_LOG_LEVEL", "agentcli.log.level");
        bridgeEnvToSystemProperty("AGENTCLI_LOG_DIR", "agentcli.log.dir");
    }

    private static void bridgeEnvToSystemProperty(String envKey, String propertyKey) {
        String value = System.getenv(envKey);
        if (value != null && !value.isBlank() && System.getProperty(propertyKey) == null) {
            System.setProperty(propertyKey, value.trim());
        }
    }

    /**
     * 按 {@code --mcp} 加载并拉起配置的 server。未开启时不读配置、不启动、零副作用；
     * 配置读取失败只打印提示并降级，不阻塞 REPL（单个 server 启动失败由 manager 标记为 ERROR）。
     */
    static void startMcpServers(boolean enabled, McpServerManager manager, java.io.PrintStream err) {
        if (!enabled) {
            return;
        }
        try {
            manager.loadConfiguredServers();
            manager.startAll();
            long ready = manager.servers().stream()
                    .filter(s -> s.status() == McpServerStatus.READY)
                    .count();
            err.println("[mcp] 已加载 " + manager.servers().size() + " 个服务器配置，" + ready + " 个就绪");
        } catch (Exception e) {
            err.println("[mcp] 配置加载失败，已跳过 MCP 启动: " + e.getMessage());
        }
    }

    private static void printHelp(java.io.PrintStream out) {
        out.println("AgentCLI " + VERSION);
        out.println("用法: agentcli [选项] [问题...]");
        out.println();
        out.println("选项:");
        out.println("  -h, --help            显示帮助并退出");
        out.println("  -v, --version         显示版本并退出");
        out.println("  -p, --prompt TEXT     单次提问后退出");
        out.println("  --provider NAME       指定模型 provider (glm/deepseek/openai)");
        out.println("  --project, -C DIR     指定项目根目录（工具沙箱范围）");
        out.println("  --hitl                启动时开启人工审批模式");
        out.println("  --lsp                 启动 LSP 诊断集成（可用 /lsp start 拉起语言服务器）");
        out.println("  --mcp                 加载并启动 MCP server（~/.agentcli/mcp.json 与项目 .agentcli/mcp.json）");
        out.println();
        out.println("不带参数启动时进入交互式 REPL。");
        InteractiveSession.printSessionHelp(out);
    }
}
