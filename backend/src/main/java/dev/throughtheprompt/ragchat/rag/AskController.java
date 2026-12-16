package dev.throughtheprompt.ragchat.rag;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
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

    AskController(ChatClient chatClient, RetrievalAugmentationAdvisor ragAdvisor) {
        this.chatClient = chatClient;
        this.ragAdvisor = ragAdvisor;
    }

    record AskRequest(String question) {}

    /** One retrieved chunk. n matches the [n] citations; cited says whether the answer used it. */
    record Source(int n, String title, String section, String url, double score, boolean cited) {}

    record Answer(String answer, List<Source> sources, Integer promptTokens) {}

    record Token(String text) {}

    @PostMapping("/ask")
    Answer ask(@RequestBody AskRequest request) {
        ChatClientResponse response = chatClient.prompt()
                .advisors(ragAdvisor)
                .user(requireQuestion(request))
                .call()
                .chatClientResponse();

        var chatResponse = response.chatResponse();
        String text = chatResponse.getResult().getOutput().getText();
        return new Answer(
                text,
                markCited(sources(response), text),
                chatResponse.getMetadata().getUsage().getPromptTokens());
    }

    /**
     * Streams the answer as server-sent events: one "sources" event as soon as
     * retrieval is done, then "token" events as the model writes.
     */
    @PostMapping(path = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<?>> askStream(@RequestBody AskRequest request) {
        AtomicBoolean sourcesSent = new AtomicBoolean(false);
        return chatClient.prompt()
                .advisors(ragAdvisor)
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

    private static String requireQuestion(AskRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question is required");
        }
        return request.question();
    }
}
