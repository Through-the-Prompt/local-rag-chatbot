package dev.throughtheprompt.ragchat.ingestion;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the site's MDX into plain Markdown before it's split and embedded.
 * Code fences are left exactly as they are; only the text between them changes:
 * <ul>
 *   <li>{@code <Terminal command="..." />} becomes a bash code block, so commands stay searchable;</li>
 *   <li>{@code <CodeBlock title="...">} and {@code <Prompt ...>} keep only their title;</li>
 *   <li>other components, MDX comments and top-level imports are removed.</li>
 * </ul>
 */
final class MdxCleaner {

    private static final Pattern FENCE = Pattern.compile("^```", Pattern.MULTILINE);
    private static final Pattern TERMINAL = Pattern.compile("<Terminal\\b(.*?)/>", Pattern.DOTALL);
    private static final Pattern WRAPPER_OPEN = Pattern.compile("<(CodeBlock|Prompt)\\b([^>]*)>");
    private static final Pattern WRAPPER_CLOSE = Pattern.compile("</(CodeBlock|Prompt)>");
    private static final Pattern OTHER_COMPONENT = Pattern.compile("<[A-Z][A-Za-z]*\\b[^>]*/>", Pattern.DOTALL);
    private static final Pattern MDX_COMMENT = Pattern.compile("\\{/\\*.*?\\*/}", Pattern.DOTALL);
    private static final Pattern IMPORT = Pattern.compile("^import .*$", Pattern.MULTILINE);
    private static final Pattern TITLE = Pattern.compile("title=\"([^\"]*)\"");
    private static final Pattern COMMAND = Pattern.compile("command=(?:\"([^\"]*)\"|\\{'([^']*)'})");
    private static final Pattern COMMANDS = Pattern.compile("commands=\\{\\[(.*?)]}", Pattern.DOTALL);
    private static final Pattern STRING = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"|`([^`]*)`");

    private MdxCleaner() {}

    static String clean(String mdx) {
        StringBuilder out = new StringBuilder();
        // Even-numbered parts are prose, odd-numbered parts are code fences.
        String[] parts = FENCE.split(mdx, -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) out.append("```");
            out.append(i % 2 == 0 ? cleanProse(parts[i]) : parts[i]);
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").strip() + "\n";
    }

    private static String cleanProse(String text) {
        text = MDX_COMMENT.matcher(text).replaceAll("");
        text = IMPORT.matcher(text).replaceAll("");
        text = replace(TERMINAL, text, m -> terminal(m.group(1)));
        text = replace(WRAPPER_OPEN, text, m -> title(m.group(2)).map(t -> t + ":").orElse(""));
        text = WRAPPER_CLOSE.matcher(text).replaceAll("");
        return OTHER_COMPONENT.matcher(text).replaceAll("");
    }

    private static String terminal(String attributes) {
        List<String> commands = new ArrayList<>();
        Matcher one = COMMAND.matcher(attributes);
        if (one.find()) commands.add(one.group(1) != null ? one.group(1) : one.group(2));
        Matcher many = COMMANDS.matcher(attributes);
        if (many.find()) {
            Matcher s = STRING.matcher(many.group(1));
            while (s.find()) commands.add(s.group(1) != null ? s.group(1).replace("\\\"", "\"") : s.group(2));
        }
        if (commands.isEmpty()) return "";
        String heading = title(attributes).map(t -> t + ":\n\n").orElse("");
        return heading + "```bash\n" + String.join("\n", commands) + "\n```";
    }

    private static java.util.Optional<String> title(String attributes) {
        Matcher m = TITLE.matcher(attributes);
        return m.find() ? java.util.Optional.of(m.group(1)) : java.util.Optional.empty();
    }

    private static String replace(Pattern p, String text, java.util.function.Function<java.util.regex.MatchResult, String> f) {
        return p.matcher(text).replaceAll(m -> Matcher.quoteReplacement(f.apply(m)));
    }
}
