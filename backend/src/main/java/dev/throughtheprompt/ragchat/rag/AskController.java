package dev.throughtheprompt.ragchat.rag;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

/** Questions answered from the documents, with their sources. */
@RestController
@RequestMapping("/api")
class AskController {

    private final ChatClient chatClient;
    private final RetrievalAugmentationAdvisor ragAdvisor;
    private final MessageChatMemoryAdvisor memoryAdvisor;
    private final ChatMemory chatMemory;
    private final int maxQuestionLength;

    AskController(ChatClient chatClient, RetrievalAugmentationAdvisor ragAdvisor,
                  MessageChatMemoryAdvisor memoryAdvisor, ChatMemory chatMemory,
                  @org.springframework.beans.factory.annotation.Value("${ragchat.max-question-length}") int maxQuestionLength) {
        this.chatClient = chatClient;
        this.ragAdvisor = ragAdvisor;
        this.memoryAdvisor = memoryAdvisor;
        this.chatMemory = chatMemory;
        this.maxQuestionLength = maxQuestionLength;
    }

    /** conversationId is optional: leave it out to start a new conversation. */
    record AskRequest(String question, String conversationId) {}

    /** One retrieved chunk. n matches the [n] citations; cited says whether the answer used it. */
    record Source(int n, String title, String section, String url, double score, boolean cited) {}

    record Answer(String conversationId, String answer, List<Source> sources, Integer promptTokens) {}

    record Token(String text) {}

    @PostMapping("/ask")
    Answer ask(@RequestBody AskRequest request) {
        String conversationId = conversationId(request);
        ChatClientResponse response = chatClient.prompt()
                .advisors(memoryAdvisor, ragAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .user(requireQuestion(request))
                .call()
                .chatClientResponse();

        var chatResponse = response.chatResponse();
        String text = chatResponse.getResult().getOutput().getText();
        return new Answer(
                conversationId,
                text,
                markCited(sources(response), text),
                chatResponse.getMetadata().getUsage().getPromptTokens());
    }

    /**
     * Streams the answer as server-sent events: one "sources" event with the
     * first piece of the answer, then "token" events as the model writes.
     * The conversation ID comes back in the X-Conversation-Id header.
     */
    @PostMapping(path = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<?>> askStream(@RequestBody AskRequest request,
                                       jakarta.servlet.http.HttpServletResponse servletResponse) {
        String conversationId = conversationId(request);
        servletResponse.setHeader("X-Conversation-Id", conversationId);
        AtomicBoolean sourcesSent = new AtomicBoolean(false);
        return chatClient.prompt()
                .advisors(memoryAdvisor, ragAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .user(requireQuestion(request))
                .stream()
                .chatClientResponse()
                .concatMap(response -> {
                    Flux<ServerSentEvent<?>> events = Flux.empty();
                    if (sourcesSent.compareAndSet(false, true)) {
                        events = Flux.just(ServerSentEvent.builder(sources(response)).event("sources").build());
                    }
                    String text = response.chatResponse() == null || response.chatResponse().getResult() == null
                            ? null : response.chatResponse().getResult().getOutput().getText();
                    if (text != null && !text.isEmpty()) {
                        events = events.concatWith(Flux.just(ServerSentEvent.builder(new Token(text)).event("token").build()));
                    }
                    return events;
                });
    }

    @SuppressWarnings("unchecked")
    private static List<Source> sources(ChatClientResponse response) {
        Object context = response.context().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        List<Document> documents = context instanceof List<?> list ? (List<Document>) list : List.of();
        return java.util.stream.IntStream.range(0, documents.size())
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

    private static final java.util.regex.Pattern CITATION = java.util.regex.Pattern.compile("\\[(\\d+)]");

    /** Marks the sources the answer cites as [n]. */
    static List<Source> markCited(List<Source> sources, String answer) {
        java.util.Set<Integer> cited = CITATION.matcher(answer == null ? "" : answer).results()
                .map(m -> Integer.parseInt(m.group(1)))
                .collect(java.util.stream.Collectors.toSet());
        return sources.stream()
                .map(s -> new Source(s.n(), s.title(), s.section(), s.url(), s.score(), cited.contains(s.n())))
                .toList();
    }

    record StoredMessage(String role, String text) {}

    /** The remembered messages of a conversation: what the model sees as history. */
    @GetMapping("/conversations/{id}")
    List<StoredMessage> conversation(@PathVariable String id) {
        return chatMemory.get(id).stream()
                .map(m -> new StoredMessage(m.getMessageType().getValue(), m.getText()))
                .toList();
    }

    @DeleteMapping("/conversations/{id}")
    void forget(@PathVariable String id) {
        chatMemory.clear(id);
    }

    /** A UUID: the memory table's conversation_id column holds 36 characters. */
    private static String conversationId(AskRequest request) {
        if (request == null || request.conversationId() == null || request.conversationId().isBlank()) {
            return java.util.UUID.randomUUID().toString();
        }
        try {
            return java.util.UUID.fromString(request.conversationId()).toString();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "conversationId must be a UUID");
        }
    }

    private String requireQuestion(AskRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question is required");
        }
        if (request.question().length() > maxQuestionLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "question is longer than " + maxQuestionLength + " characters");
        }
        return request.question();
    }
}
