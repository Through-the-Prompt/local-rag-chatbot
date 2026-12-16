package dev.throughtheprompt.ragchat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Starts PostgreSQL from compose.yaml (Docker must run), but doesn't ingest,
// so the test doesn't need Ollama.
@SpringBootTest(properties = {
        "spring.docker.compose.skip.in-tests=false",
        "ragchat.ingestion.on-startup=false"
})
class RagchatApplicationTests {

	@Test
	void contextLoads() {
	}

}
