package com.agentcli.cli;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 启动参数解析。
 */
final class CliArgs {

    final boolean help;
    final boolean version;
    final boolean hitl;
    final boolean lsp;
    final boolean mcp;
    final String prompt;
    final String provider;
    final String projectPath;
    final boolean noColor;

    private CliArgs(boolean help, boolean version, boolean hitl, boolean lsp, boolean mcp,
                    String prompt, String provider, String projectPath, boolean noColor) {
        this.help = help;
        this.version = version;
        this.hitl = hitl;
        this.lsp = lsp;
        this.mcp = mcp;
        this.prompt = prompt;
        this.provider = provider;
        this.projectPath = projectPath;
        this.noColor = noColor;
    }

    static CliArgs parse(String[] args) {
        boolean help = false;
        boolean version = false;
        boolean hitl = false;
        boolean lsp = false;
        boolean mcp = false;
        String prompt = null;
        String provider = null;
        String projectPath = null;
        boolean noColor = false;

        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if ("-h".equals(arg) || "--help".equals(arg)) {
                    help = true;
                } else if ("-v".equals(arg) || "--version".equals(arg)) {
                    version = true;
                } else if ("--hitl".equals(arg)) {
                    hitl = true;
                } else if ("--lsp".equals(arg)) {
                    lsp = true;
                } else if ("--mcp".equals(arg)) {
                    mcp = true;
                } else if ("-p".equals(arg) || "--prompt".equals(arg)) {
                    prompt = readValue(args, ++i, arg);
                } else if ("--provider".equals(arg)) {
                    provider = readValue(args, ++i, arg);
                } else if ("--project".equals(arg) || "-C".equals(arg)) {
                    projectPath = readValue(args, ++i, arg);
                } else if ("--no-color".equals(arg)) {
                    noColor = true;
                } else if (arg.startsWith("-")) {
                    throw new IllegalArgumentException("未知参数: " + arg);
                } else {
                    prompt = joinPromptTail(args, i);
                    break;
                }
            }
        }
        return new CliArgs(help, version, hitl, lsp, mcp, prompt, provider, projectPath, noColor);
    }

    /** 把剩余参数拼成单次 prompt（用于 -p 后跟多个词的场景）。 */
    static String joinPromptTail(String[] args, int fromIndex) {
        if (args == null || fromIndex >= args.length) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (int i = fromIndex; i < args.length; i++) {
            parts.add(args[i]);
        }
        return String.join(" ", parts).trim();
    }

    private static String readValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("缺少 " + flag + " 的参数值");
        }
        return args[index];
    }

    static String normalizeProvider(String provider) {
        if (provider == null || provider.isBlank()) {
            return provider;
        }
        return provider.trim().toLowerCase(Locale.ROOT);
    }
}
