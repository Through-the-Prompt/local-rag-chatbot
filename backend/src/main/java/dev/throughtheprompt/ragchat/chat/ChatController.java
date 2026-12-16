package dev.throughtheprompt.ragchat.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api")
class ChatController {

    private final ChatClient chatClient;

    ChatController(ChatClient chatClient) {
        this.chatClient = chatClient;
    }

    record ChatRequest(String question) {}

    record ChatAnswer(String answer, String model, Integer promptTokens, Integer completionTokens) {}

    /** A streamed piece of the answer. Wrapped in JSON so leading spaces survive SSE. */
    record Token(String text) {}

    /** Waits for the whole answer, then returns it with the model and token usage. */
    @PostMapping("/chat")
    ChatAnswer chat(@RequestBody ChatRequest request) {
        ChatResponse response = chatClient.prompt()
                .user(requireQuestion(request))
                .call()
                .chatResponse();

        Usage usage = response.getMetadata().getUsage();
        return new ChatAnswer(
                response.getResult().getOutput().getText(),
                response.getMetadata().getModel(),
                usage.getPromptTokens(),
                usage.getCompletionTokens());
    }

    /** Streams the answer as server-sent events, one event per piece of text. */
    @PostMapping(path = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<Token> stream(@RequestBody ChatRequest request) {
        return chatClient.prompt()
                .user(requireQuestion(request))
                .stream()
                .content()
                .map(Token::new);
    }

    /** A prompt template: {topic} is filled in from the request. */
    @GetMapping("/explain")
    String explain(@RequestParam String topic) {
        return chatClient.prompt()
                .user(u -> u.text("Explain {topic} to a Java developer in three sentences.")
                        .param("topic", topic))
                .call()
                .content();
    }

    private static String requireQuestion(ChatRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question is required");
        }
        return request.question();
    }
}
