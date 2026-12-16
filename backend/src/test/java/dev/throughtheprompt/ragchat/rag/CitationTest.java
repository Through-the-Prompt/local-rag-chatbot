package dev.throughtheprompt.ragchat.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

class CitationTest {

    @Test
    void numbersTheSourcesInThePrompt() {
        String context = RagConfig.numbered(List.of(
                new Document("Ollama › Install\n\nbrew install ollama"),
                new Document("LM Studio › Install\n\nDownload the app")));
        assertThat(context).isEqualTo("""
                [1] Ollama › Install

                brew install ollama

                [2] LM Studio › Install

                Download the app""");
    }

    @Test
    void marksOnlyTheSourcesTheAnswerCites() {
        List<AskController.Source> sources = List.of(
                new AskController.Source(1, "A", "x", "u1", 0.8, false),
                new AskController.Source(2, "B", "y", "u2", 0.7, false),
                new AskController.Source(3, "C", "z", "u3", 0.6, false));

        List<AskController.Source> marked = AskController.markCited(sources, "It listens on 1234 [3][1].");

        assertThat(marked).extracting(AskController.Source::cited).containsExactly(true, false, true);
    }

    @Test
    void citesNothingWhenTheDocumentsDontCoverIt() {
        List<AskController.Source> sources = List.of(new AskController.Source(1, "A", "x", "u1", 0.7, false));
        assertThat(AskController.markCited(sources, "The documents don't cover that."))
                .extracting(AskController.Source::cited).containsExactly(false);
    }
}
