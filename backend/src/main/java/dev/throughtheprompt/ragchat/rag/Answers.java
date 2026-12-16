package dev.throughtheprompt.ragchat.rag;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;

/** The sources behind an answer, shared by /api/ask and the AG-UI agent. */
public final class Answers {

    private Answers() {
    }

    /** One retrieved chunk. n matches the [n] citations; cited says whether the answer used it. */
    public record Source(int n, String title, String section, String url, double score, boolean cited) {}

    private static final Pattern CITATION = Pattern.compile("\\[(\\d+)]");

    /** The chunks the RAG advisor put in the prompt, numbered as the model saw them. */
    public static List<Source> sources(ChatClientResponse response) {
        return sources(response.context());
    }

    /** The same, from a request or response context. */
    @SuppressWarnings("unchecked")
    public static List<Source> sources(java.util.Map<String, Object> context) {
        Object documentContext = context.get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        List<Document> documents = documentContext instanceof List<?> list ? (List<Document>) list : List.of();
        return IntStream.range(0, documents.size())
                .mapToObj(i -> {
                    Document d = documents.get(i);
                    return new Source(i + 1,
                            (String) d.getMetadata().get("document_title"),
                            (String) d.getMetadata().get("section"),
                            (String) d.getMetadata().get("url"),
                            d.getScore() == null ? 0 : Math.round(d.getScore() * 1000) / 1000.0,
                            false);
                })
                .toList();
    }

    /** Marks the sources the answer cites as [n]. */
    public static List<Source> markCited(List<Source> sources, String answer) {
        Set<Integer> cited = CITATION.matcher(answer == null ? "" : answer).results()
                .map(m -> Integer.parseInt(m.group(1)))
                .collect(Collectors.toSet());
        return sources.stream()
                .map(s -> new Source(s.n(), s.title(), s.section(), s.url(), s.score(), cited.contains(s.n())))
                .toList();
    }
}
