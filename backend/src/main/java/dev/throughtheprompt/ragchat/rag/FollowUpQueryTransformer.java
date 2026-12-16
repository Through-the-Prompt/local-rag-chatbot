package dev.throughtheprompt.ragchat.rag;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.preretrieval.query.transformation.QueryTransformer;

/**
 * Rewrites a follow-up like "Which port does it use?" into a question that
 * makes sense on its own, so the vector search knows what "it" is.
 *
 * - Only follow-ups are rewritten. A first question goes to the search as
 *   the user wrote it: rewriting costs a model call and can only lose detail.
 * - The model sees only the previous question. With the whole conversation,
 *   Llama 3.1 8B resolved "it" to the first subject instead of the latest.
 * - Temperature 0, so the same conversation always gives the same search.
 */
class FollowUpQueryTransformer implements QueryTransformer {

    private static final Logger log = LoggerFactory.getLogger(FollowUpQueryTransformer.class);

    static final PromptTemplate PROMPT = new PromptTemplate("""
            Here is a question from a conversation, and the question asked just before it.
            Rewrite the question so it makes sense without the one before:
            - Replace words like "it", "that", "there" and "the same" with what they refer to.
            - If the question names a different product, tool or platform, it replaces the one
              in the question before. For example, after "How do I back up a PostgreSQL
              database?", the question "And how do I do that with MySQL?" becomes
              "How do I back up a MySQL database?"
            Don't add details that aren't in the two questions, and don't answer it.
            Reply with the rewritten question only.

            Question before: {previous}
            Question: {question}
            """);

    private final ChatClient chatClient;

    FollowUpQueryTransformer(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder
                .defaultOptions(ChatOptions.builder().temperature(0.0))
                .build();
    }

    @Override
    public Query transform(Query query) {
        String previous = previousQuestion(query.history());
        if (previous == null) {
            return query;
        }
        long start = System.nanoTime();
        String reply = chatClient.prompt()
                .user(PROMPT.render(java.util.Map.of("previous", previous, "question", query.text())))
                .call()
                .content();
        String rewritten = lastLine(reply);
        log.info("Searching for \"{}\" instead of \"{}\" ({} ms)",
                rewritten, query.text(), (System.nanoTime() - start) / 1_000_000);
        return rewritten.isBlank() ? query : query.mutate().text(rewritten).build();
    }

    /**
     * The user's question before this one. The history Spring AI passes holds the
     * system prompt, the conversation and, last, the current question: skip that one.
     */
    static String previousQuestion(List<Message> history) {
        for (int i = history.size() - 2; i >= 0; i--) {
            if (history.get(i).getMessageType() == MessageType.USER) {
                return history.get(i).getText();
            }
        }
        return null;
    }

    /** Small models sometimes start with "Here is the rewritten question:". Keep the last line. */
    static String lastLine(String reply) {
        if (reply == null) {
            return "";
        }
        String[] lines = reply.strip().split("\\R");
        String line = lines[lines.length - 1].strip();
        if (line.length() > 1 && line.startsWith("\"") && line.endsWith("\"")) {
            line = line.substring(1, line.length() - 1);
        }
        return line;
    }
}
