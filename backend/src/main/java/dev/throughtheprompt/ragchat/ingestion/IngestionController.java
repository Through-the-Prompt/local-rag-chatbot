package dev.throughtheprompt.ragchat.ingestion;

import java.util.List;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class IngestionController {

    private final IngestionService ingestion;
    private final VectorStore vectorStore;

    IngestionController(IngestionService ingestion, VectorStore vectorStore) {
        this.ingestion = ingestion;
        this.vectorStore = vectorStore;
    }

    /** Re-reads the corpus and embeds what changed. */
    @PostMapping("/ingest")
    IngestionService.Report ingest() {
        return ingestion.ingest();
    }

    record Match(double score, String title, String section, String url, String text) {}

    /** Similarity search only, no model: shows what retrieval would hand the model. */
    @GetMapping("/search")
    List<Match> search(@RequestParam String q, @RequestParam(defaultValue = "4") int topK) {
        List<Document> results = vectorStore.similaritySearch(SearchRequest.builder()
                .query(q)
                .topK(topK)
                .build());
        return results.stream()
                .map(d -> new Match(
                        Math.round(d.getScore() * 1000) / 1000.0,
                        (String) d.getMetadata().get("document_title"),
                        (String) d.getMetadata().get("section"),
                        (String) d.getMetadata().get("url"),
                        d.getText()))
                .toList();
    }

    @Configuration
    static class OnStartup {

        /** Ingest when the app starts, unless ragchat.ingestion.on-startup is false. */
        @Bean
        @ConditionalOnBooleanProperty(name = "ragchat.ingestion.on-startup", matchIfMissing = true)
        ApplicationRunner ingestOnStartup(IngestionService ingestion) {
            return args -> ingestion.ingest();
        }
    }
}
