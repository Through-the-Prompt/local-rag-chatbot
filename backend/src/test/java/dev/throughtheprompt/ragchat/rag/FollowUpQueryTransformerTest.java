package dev.throughtheprompt.ragchat.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.rag.Query;

class FollowUpQueryTransformerTest {

    /** A chat model that records what it was asked and always gives the same reply. */
    static class FakeModel implements ChatModel {
        final List<String> prompts = new ArrayList<>();
        final String reply;

        FakeModel(String reply) {
            this.reply = reply;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt.getContents());
            return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        }
    }

    private static Query query(String text, Message... history) {
        return Query.builder().text(text).history(List.of(history)).build();
    }

    @Test
    void leavesAFirstQuestionAlone() {
        FakeModel model = new FakeModel("should not be used");
        var transformer = new FollowUpQueryTransformer(ChatClient.builder(model));

        // As Spring AI passes it: the system prompt, then the current question.
        Query first = query("How do I install Ollama?",
                new SystemMessage("You are a helpful assistant."),
                new UserMessage("How do I install Ollama?"));

        assertThat(transformer.transform(first).text()).isEqualTo("How do I install Ollama?");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void rewritesAFollowUpUsingThePreviousQuestion() {
        FakeModel model = new FakeModel("Here is the rewritten question:\n\"Which port does LM Studio use?\"");
        var transformer = new FollowUpQueryTransformer(ChatClient.builder(model));

        Query followUp = query("Which port does it use?",
                new SystemMessage("You are a helpful assistant."),
                new UserMessage("How do I use Ollama from code written for OpenAI?"),
                new AssistantMessage("Change the base URL..."),
                new UserMessage("And how do I do that with LM Studio?"),
                new AssistantMessage("Change the base URL to http://localhost:1234/v1..."),
                new UserMessage("Which port does it use?"));

        assertThat(transformer.transform(followUp).text()).isEqualTo("Which port does LM Studio use?");
        assertThat(model.prompts).singleElement().asString()
                .contains("Question before: And how do I do that with LM Studio?")
                .contains("Question: Which port does it use?")
                .doesNotContain("Ollama");
    }

    @Test
    void keepsOnlyTheLastLineOfTheReply() {
        assertThat(FollowUpQueryTransformer.lastLine("Which port does LM Studio use?"))
                .isEqualTo("Which port does LM Studio use?");
        assertThat(FollowUpQueryTransformer.lastLine("Here is the query:\n\n\"How do I install Ollama on Windows?\"\n"))
                .isEqualTo("How do I install Ollama on Windows?");
    }
}
