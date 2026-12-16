package dev.throughtheprompt.ragchat.rag;

import java.util.List;
import java.util.function.Consumer;

import dev.throughtheprompt.ragchat.rag.Answers.Source;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;

/**
 * Reports the retrieved sources as soon as retrieval is done, before the model
 * is called. Ordered right after the RAG advisor, it finds the documents in the
 * request context and passes them to the callback in {@link #ON_RETRIEVED}, if
 * the request has one.
 *
 * Without it, streamed sources arrive with the first token, and that comes only
 * after the model has read the whole prompt: several seconds for a local model.
 */
public final class RetrievalListener implements BaseAdvisor {

    /** Advisor parameter: a {@code Consumer<List<Source>>} to call with the sources. */
    public static final String ON_RETRIEVED = "ragchat_on_retrieved";

    private final int order;

    public RetrievalListener(int order) {
        this.order = order;
    }

    @Override
    @SuppressWarnings("unchecked")
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
        if (request.context().get(ON_RETRIEVED) instanceof Consumer<?> callback) {
            ((Consumer<List<Source>>) callback).accept(Answers.sources(request.context()));
        }
        return request;
    }

    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) {
        return response;
    }

    @Override
    public int getOrder() {
        return order;
    }
}
