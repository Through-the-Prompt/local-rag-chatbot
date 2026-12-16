package dev.throughtheprompt.ragchat.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ChatConfig {

    /**
     * One ChatClient for the whole app. Spring AI auto-configures the builder
     * for the Ollama chat model; we add the defaults every request shares.
     */
    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder
                .defaultSystem("""
                        You are a helpful assistant for software engineers.
                        Answer clearly and concisely. If you don't know something, say so.
                        """)
                .build();
    }
}
