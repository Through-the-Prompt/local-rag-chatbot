package dev.throughtheprompt.ragchat.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

class CorpusReaderTest {

    private final CorpusReader reader = new CorpusReader(Path.of("../corpus"), "https://example.com");

    @Test
    void turnsTerminalComponentsIntoCodeBlocks() {
        String md = MdxCleaner.clean("""
                Intro.

                <Terminal title="Pull it" commands={["ollama pull llama3.2", "ollama list"]} />

                <Terminal command={'lms chat -p "Hi"'} />
                """);
        assertThat(md).contains("Pull it:\n\n```bash\nollama pull llama3.2\nollama list\n```");
        assertThat(md).contains("```bash\nlms chat -p \"Hi\"\n```");
        assertThat(md).doesNotContain("<Terminal");
    }

    @Test
    void leavesCodeInsideFencesAlone() {
        String md = MdxCleaner.clean("""
                <CodeBlock title="chat.ts">
                ```ts
                import OpenAI from "openai";
                ```
                </CodeBlock>
                """);
        assertThat(md).contains("chat.ts:").contains("import OpenAI from \"openai\";");
        assertThat(md).doesNotContain("<CodeBlock").doesNotContain("</CodeBlock>");
    }

    @Test
    void readsTheCorpusWithMetadata() {
        List<CorpusReader.SourceFile> files = reader.read();
        assertThat(files).extracting(CorpusReader.SourceFile::source).containsExactly(
                "articles/understanding-ai-agents.mdx",
                "lab/experiments/running-ai-locally-with-lm-studio.mdx",
                "lab/experiments/running-ai-locally.mdx");

        CorpusReader.SourceFile ollama = files.get(2);
        assertThat(ollama.url()).isEqualTo("https://example.com/lab/experiments/running-ai-locally/");
        assertThat(ollama.sections()).isNotEmpty();
        assertThat(ollama.sections()).allSatisfy(d -> {
            assertThat(d.getMetadata()).containsEntry("document_title", "Running AI locally with Ollama");
            assertThat(d.getText()).doesNotContain("<Terminal");
        });

        assertThat(ollama.sections()).extracting(d -> d.getMetadata().get("section"))
                .startsWith("The idea", "Install Ollama");

        // Print what the reader made, to see how it splits.
        for (CorpusReader.SourceFile f : files) {
            System.out.printf("%n== %s: %d sections%n", f.source(), f.sections().size());
            f.sections().forEach(d -> System.out.printf("  %-5d %s%n",
                    d.getText().length(), d.getMetadata().get("section")));
        }
    }
}
