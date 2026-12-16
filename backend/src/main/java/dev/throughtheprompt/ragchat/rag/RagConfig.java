package dev.throughtheprompt.ragchat.rag;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RagConfig {

    /** What the model is told, with the retrieved chunks in {context}. */
    static final PromptTemplate ANSWER_PROMPT = new PromptTemplate("""
            Answer the question using only the numbered sources below.

            Rules:
            - Use only facts from the sources. Don't add anything from your own knowledge.
            - After each fact, cite its source number in square brackets, like [1] or [2][3].
            - If the sources don't answer the question, say "The documents don't cover that."
              and stop. Don't guess.
            - Keep the answer short and practical. Show commands or code when the sources do.

            Sources:
            {context}

            Question: {query}
            """);

    /**
     * Sent instead of the question when retrieval found nothing above the
     * similarity threshold. It replaces the question entirely and gets no
     * variables, so it can't contain {query}.
     */
    static final PromptTemplate NOTHING_FOUND_PROMPT = new PromptTemplate("""
            The user asked a question that the documents you can search don't cover.
            Tell them that in one short sentence, and suggest asking about running
            AI models locally, Ollama, LM Studio or AI agents instead.
            Don't answer the question itself.
            """);

    @Bean
    RetrievalAugmentationAdvisor ragAdvisor(
            VectorStore vectorStore,
            @Value("${ragchat.rag.top-k}") int topK,
            @Value("${ragchat.rag.similarity-threshold}") double similarityThreshold) {

        return RetrievalAugmentationAdvisor.builder()
                .documentRetriever(VectorStoreDocumentRetriever.builder()
                        .vectorStore(vectorStore)
                        .topK(topK)
                        .similarityThreshold(similarityThreshold)
                        .build())
                .queryAugmenter(ContextualQueryAugmenter.builder()
                        .promptTemplate(ANSWER_PROMPT)
                        .emptyContextPromptTemplate(NOTHING_FOUND_PROMPT)
                        .allowEmptyContext(false)
                        .documentFormatter(RagConfig::numbered)
                        .build())
                .build();
    }

    /** [1] Title › Section, then the chunk. The numbers match the sources we return. */
    static String numbered(List<Document> documents) {
        return IntStream.range(0, documents.size())
                .mapToObj(i -> "[" + (i + 1) + "] " + documents.get(i).getText())
                .collect(Collectors.joining("\n\n"));
    }
}
