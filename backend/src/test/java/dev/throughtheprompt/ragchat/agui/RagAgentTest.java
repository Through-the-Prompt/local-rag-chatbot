package dev.throughtheprompt.ragchat.agui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.EventType;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.StateSnapshotEvent;
import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.UserMessage;
import dev.throughtheprompt.ragchat.rag.Answers.Source;
import dev.throughtheprompt.ragchat.rag.RetrievalListener;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import reactor.core.publisher.Flux;

class RagAgentTest {

    /** Streams a fixed answer in two pieces, citing source 1. */
    static class FakeModel implements ChatModel {
        @Override
        public ChatResponse call(Prompt prompt) {
            throw new UnsupportedOperationException("the agent streams");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just("It listens on ", "http://localhost:1234 [1].")
                    .map(text -> new ChatResponse(List.of(new Generation(
                            new org.springframework.ai.chat.messages.AssistantMessage(text)))));
        }
    }

    private final ChatMemory memory = MessageWindowChatMemory.builder()
            .chatMemoryRepository(new InMemoryChatMemoryRepository())
            .build();

    private final RetrievalAugmentationAdvisor rag = RetrievalAugmentationAdvisor.builder()
            .documentRetriever(query -> List.of(Document.builder()
                    .text("Running AI locally with LM Studio › LM Studio speaks OpenAI\n\nThe server listens on http://localhost:1234")
                    .metadata(Map.of("document_title", "Running AI locally with LM Studio",
                            "section", "LM Studio speaks OpenAI",
                            "url", "https://through-the-prompt.github.io/lab/experiments/running-ai-locally-with-lm-studio/"))
                    .score(0.634)
                    .build()))
            .build();

    private final RagAgent agent = new RagAgent(
            ChatClient.builder(new FakeModel()).build(),
            MessageChatMemoryAdvisor.builder(memory).build(),
            rag,
            new RetrievalListener(rag.getOrder() + 1),
            2000);

    private List<Event> run(String threadId, List<Message> messages) {
        return agent.events(new RunAgentInput(threadId, "run-1", messages, List.of())).collectList().block();
    }

    @SuppressWarnings("unchecked")
    private static List<Source> sources(Event event) {
        return (List<Source>) ((Map<String, Object>) ((StateSnapshotEvent) event).snapshot()).get("sources");
    }

    @Test
    void sendsTheSourcesBeforeTheAnswerAndMarksTheCitedOnesAfterIt() {
        List<Event> events = run(UUID.randomUUID().toString(),
                List.of(new UserMessage("u1", "Which port does LM Studio's server listen on?")));

        assertThat(events).extracting(Event::type).containsExactly(
                EventType.RUN_STARTED,
                EventType.STEP_STARTED,
                EventType.STEP_FINISHED,
                EventType.STATE_SNAPSHOT,
                EventType.TEXT_MESSAGE_START,
                EventType.TEXT_MESSAGE_CONTENT,
                EventType.TEXT_MESSAGE_CONTENT,
                EventType.TEXT_MESSAGE_END,
                EventType.STATE_SNAPSHOT,
                EventType.RUN_FINISHED);

        assertThat(sources(events.get(3))).singleElement()
                .satisfies(s -> assertThat(s.cited()).isFalse());
        assertThat(sources(events.get(8))).singleElement()
                .satisfies(s -> {
                    assertThat(s.section()).isEqualTo("LM Studio speaks OpenAI");
                    assertThat(s.cited()).isTrue();
                });
    }

    @Test
    void answersTheNewestUserMessageAndRemembersTheConversationByThreadId() {
        String threadId = UUID.randomUUID().toString();
        run(threadId, List.of(
                new UserMessage("u1", "How do I use Ollama from OpenAI code?"),
                new AssistantMessage("a1", "Change the base URL."),
                new UserMessage("u2", "Which port does LM Studio use?")));

        assertThat(memory.get(threadId)).extracting(m -> m.getText())
                .containsExactly("Which port does LM Studio use?", "It listens on http://localhost:1234 [1].");
    }

    @Test
    void endsABadRunWithRunError() {
        List<Event> events = run("not-a-uuid", List.of(new UserMessage("u1", "Hi")));

        assertThat(events).extracting(Event::type)
                .containsExactly(EventType.RUN_STARTED, EventType.RUN_ERROR);
        assertThat(((RunErrorEvent) events.get(1)).message()).isEqualTo("threadId must be a UUID");
    }
}
