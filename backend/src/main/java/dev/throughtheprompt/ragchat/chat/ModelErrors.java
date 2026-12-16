package dev.throughtheprompt.ragchat.chat;

import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

/** Turns the two most common local failures into errors that say what to do. */
@RestControllerAdvice
class ModelErrors {

    /** Ollama isn't running, or isn't where spring.ai.ollama.base-url says. */
    @ExceptionHandler(ResourceAccessException.class)
    ProblemDetail ollamaUnreachable(ResourceAccessException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Can't reach Ollama. Is it running? Start the app, or run: ollama serve");
    }

    /** Ollama answered with an error, such as a model that isn't pulled. */
    @ExceptionHandler(NonTransientAiException.class)
    ProblemDetail modelError(NonTransientAiException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY,
                "The model call failed: " + e.getMessage());
    }
}
