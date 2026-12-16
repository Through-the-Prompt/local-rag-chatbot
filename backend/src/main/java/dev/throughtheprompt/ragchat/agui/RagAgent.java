package dev.throughtheprompt.ragchat.agui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import com.agui.community.core.agent.Agent;
import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.RunStartedEvent;
import com.agui.community.core.event.StateSnapshotEvent;
import com.agui.community.core.event.StepFinishedEvent;
import com.agui.community.core.event.StepStartedEvent;
import com.agui.community.core.event.TextMessageContentEvent;
import com.agui.community.core.event.TextMessageEndEvent;
import com.agui.community.core.event.TextMessageStartEvent;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.Role;
import com.agui.community.core.message.UserMessage;
import dev.throughtheprompt.ragchat.rag.Answers;
import dev.throughtheprompt.ragchat.rag.Answers.Source;
import dev.throughtheprompt.ragchat.rag.RetrievalListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

/**
 * The chatbot as an AG-UI agent, served at POST /agent/rag.
 *
 * Each run answers the newest user message in the run's input with the same
 * pipeline as /api/ask: memory, follow-up rewriting, retrieval, the model.
 * The thread ID is the conversation ID. The conversation itself is kept on the
 * server, so the history the client sends is not used.
 *
 * Events, in order:
 * RUN_STARTED, STEP_STARTED "search",
 * as soon as retrieval is done: STEP_FINISHED "search", STATE_SNAPSHOT {sources},
 * with the first piece of the answer: TEXT_MESSAGE_START,
 * TEXT_MESSAGE_CONTENT for every piece of text,
 * TEXT_MESSAGE_END, STATE_SNAPSHOT {sources, with the cited ones marked},
 * RUN_FINISHED. Or RUN_ERROR, once, if anything fails.
 */
@Component("rag")
class RagAgent implements Agent {

    private static final Logger log = LoggerFactory.getLogger(RagAgent.class);

    static final String SEARCH_STEP = "search";

    private final ChatClient chatClient;
    private final MessageChatMemoryAdvisor memoryAdvisor;
    private final RetrievalAugmentationAdvisor ragAdvisor;
    private final RetrievalListener retrievalListener;
    private final int maxQuestionLength;

    RagAgent(ChatClient chatClient, MessageChatMemoryAdvisor memoryAdvisor,
             RetrievalAugmentationAdvisor ragAdvisor, RetrievalListener retrievalListener,
             @Value("${ragchat.max-question-length}") int maxQuestionLength) {
        this.chatClient = chatClient;
        this.memoryAdvisor = memoryAdvisor;
        this.ragAdvisor = ragAdvisor;
        this.retrievalListener = retrievalListener;
        this.maxQuestionLength = maxQuestionLength;
    }

    @Override
    public Flow.Publisher<Event> run(RunAgentInput input) {
        return JdkFlowAdapter.publisherToFlowPublisher(events(input));
    }

    Flux<Event> events(RunAgentInput input) {
        String threadId = input.threadId();
        String runId = input.runId();
        return Flux.concat(
                        Flux.just(new RunStartedEvent(threadId, runId)),
                        Flux.defer(() -> {
                            // Check the input first: a bad run ends with RUN_ERROR, no step.
                            String conversationId = conversationId(threadId);
                            String question = question(input);
                            return Flux.concat(
                                    Flux.just(new StepStartedEvent(SEARCH_STEP)),
                                    answer(conversationId, question));
                        }),
                        Flux.just(new RunFinishedEvent(threadId, runId)))
                .onErrorResume(e -> Flux.just(new RunErrorEvent(describe(e))));
    }

    private Flux<Event> answer(String conversationId, String question) {
        String messageId = UUID.randomUUID().toString();
        return Flux.create(sink -> {
            AtomicReference<List<Source>> sources = new AtomicReference<>(List.of());
            AtomicBoolean started = new AtomicBoolean(false);
            StringBuilder text = new StringBuilder();

            // Called by the RetrievalListener advisor, before the model is.
            Consumer<List<Source>> onRetrieved = found -> {
                sources.set(found);
                sink.next(new StepFinishedEvent(SEARCH_STEP));
                sink.next(new StateSnapshotEvent(Map.of("sources", found)));
            };

            Disposable model = chatClient.prompt()
                    .advisors(memoryAdvisor, ragAdvisor, retrievalListener)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId)
                            .param(RetrievalListener.ON_RETRIEVED, onRetrieved))
                    .user(question)
                    .stream()
                    .chatClientResponse()
                    .subscribe(
                            response -> {
                                String delta = textOf(response);
                                if (delta.isEmpty()) {          // AG-UI requires a non-empty delta
                                    return;
                                }
                                if (started.compareAndSet(false, true)) {
                                    sink.next(new TextMessageStartEvent(messageId, Role.ASSISTANT));
                                }
                                text.append(delta);
                                sink.next(new TextMessageContentEvent(messageId, delta));
                            },
                            sink::error,
                            () -> {
                                if (started.compareAndSet(false, true)) {   // the model sent no text
                                    sink.next(new TextMessageStartEvent(messageId, Role.ASSISTANT));
                                }
                                sink.next(new TextMessageEndEvent(messageId));
                                // Now the whole answer is known, so are its citations.
                                sink.next(new StateSnapshotEvent(
                                        Map.of("sources", Answers.markCited(sources.get(), text.toString()))));
                                sink.complete();
                            });

            // The client went away: stop the model call, so Ollama stops generating.
            sink.onDispose(model);
        });
    }

    private static String textOf(ChatClientResponse response) {
        var chatResponse = response.chatResponse();
        if (chatResponse == null || chatResponse.getResult() == null) {
            return "";
        }
        String text = chatResponse.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    /** The thread ID is the conversation ID: a UUID, like the ones /api/ask creates. */
    static String conversationId(String threadId) {
        try {
            return UUID.fromString(threadId).toString();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadRunException("threadId must be a UUID");
        }
    }

    /** The newest user message. Earlier ones are already in the server's memory. */
    String question(RunAgentInput input) {
        List<Message> messages = input.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage user && user.content() != null && !user.content().isBlank()) {
                if (user.content().length() > maxQuestionLength) {
                    throw new BadRunException("The question is longer than " + maxQuestionLength + " characters.");
                }
                return user.content();
            }
        }
        throw new BadRunException("The run has no user message to answer.");
    }

    /** RUN_ERROR carries a message for the user, so it says what to do, not a stack trace. */
    static String describe(Throwable e) {
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof BadRunException) {
                return cause.getMessage();
            }
            if (cause instanceof java.net.ConnectException) {
                return "Can't reach Ollama. Is it running? Start the app, or run: ollama serve";
            }
            if (cause instanceof NonTransientAiException) {
                return "The model call failed: " + cause.getMessage();
            }
            cause = cause.getCause();
        }
        log.error("Run failed", e);
        return "Something went wrong while answering. Try again.";
    }

    static class BadRunException extends RuntimeException {
        BadRunException(String message) {
            super(message);
        }
    }
}
