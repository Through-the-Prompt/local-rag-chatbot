# Local RAG chatbot

A chatbot that answers questions about your own documents and shows the sources it used, running entirely on your own machine.

This is the companion code for the series [**Building a RAG chatbot with local AI**](https://through-the-prompt.github.io/series/local-rag-chatbot/) on Through the Prompt. Every part of the series has a matching tag in this repository, so you can check out the code exactly as it is at the end of that part.

## Architecture

```mermaid
flowchart TB
    angular["<b>Angular</b><br/>Chat interface, AG-UI client"]
    spring["<b>Spring Boot + Spring AI</b><br/>Ingestion, retrieval, chat memory"]
    ollama["<b>Ollama</b><br/>Chat model and embedding model"]
    postgres["<b>PostgreSQL + pgvector</b><br/>Chunks and their embeddings"]

    angular <-->|AG-UI over SSE| spring
    spring <-->|HTTP| ollama
    spring <-->|JDBC| postgres
```

- **Ollama** runs the models: a chat model that writes the answers, and an embedding model that turns text into vectors.
- **Spring Boot with Spring AI** reads the documents, stores them as searchable chunks, finds the chunks that match a question and asks the model to answer from them.
- **PostgreSQL with pgvector** stores the chunks and their embeddings, and finds the closest ones to a question.
- **AG-UI** is the protocol between the backend and the browser: a stream of events for the answer text, the sources and any errors.
- **Angular** is the chat interface.

## The parts

| Part | Tag | What you have at the end |
|------|-----|--------------------------|
| 1. What we're building | `part-1` | This README, the database in `compose.yaml` and a setup check |
| 2. Spring AI meets Ollama | `part-2` | A Spring Boot service that streams answers from a local model |
| 3. Getting your documents in | `part-3` | Documents split, embedded and stored in pgvector |
| 4. Grounded answers | `part-4` | Answers from your documents, with their sources |
| 5. Conversations that remember | `part-5` | Chat memory, follow-up questions and limits |
| 6. AG-UI in Spring Boot | `part-6` | The backend speaks AG-UI |
| 7. The Angular chat | `part-7` | The complete chatbot in the browser |
| 8. Is it any good? | `part-8` | Evaluation, observability and one-command startup |

Parts that aren't written yet have no tag.

## What you need

- **Java 21** or newer
- **Docker**, for PostgreSQL with pgvector
- **Node** 22.22.3+, 24.15+ or 26+, for the Angular frontend (from part 7)
- **[Ollama](https://ollama.com/download)**, running natively, with two models:

  ```bash
  ollama pull llama3.1:8b
  ollama pull nomic-embed-text
  ```

- **Memory:** 16 GB is comfortable. With 8 GB, use a smaller chat model such as `llama3.2:3b`.

Then check your setup:

```bash
./scripts/check-setup.sh
```

If you use other models, set `CHAT_MODEL` and `EMBEDDING_MODEL` before running it. If Ollama runs elsewhere, set `OLLAMA_HOST`.

## Run the backend

The Spring Boot backend is in `backend/`. With Ollama and Docker running:

```bash
cd backend
./mvnw spring-boot:run
```

Then ask it something:

```bash
curl http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"question": "What is a vector database, in two sentences?"}'
```

Or stream the answer as it's written:

```bash
curl -N http://localhost:8080/api/chat/stream \
  -H "Content-Type: application/json" \
  -d '{"question": "Name three uses of embeddings."}'
```

Ask a question answered from the documents, with the sources it used:

```bash
curl http://localhost:8080/api/ask \
  -H "Content-Type: application/json" \
  -d '{"question": "Which port does LM Studio'\''s server listen on?"}'
```

`/api/ask/stream` streams the same answer as server-sent events: a `sources` event, then `token` events. `/api/chat` and `/api/chat/stream` from part 2 still answer without the documents, for comparison.

`/api/ask` remembers conversations. The first answer includes a `conversationId`; send it with the next question to ask a follow-up:

```bash
curl http://localhost:8080/api/ask \
  -H "Content-Type: application/json" \
  -d '{"question": "Which port does it use?", "conversationId": "<the id from the first answer>"}'
```

The last 10 messages of each conversation are kept in PostgreSQL, so they survive a restart. `GET /api/conversations/{id}` shows them and `DELETE /api/conversations/{id}` forgets them. The model's context window is set to 8,192 tokens; change it with `CHAT_CONTEXT_LENGTH`.

The chatbot is also an [AG-UI](https://docs.ag-ui.com) agent, at `POST /agent/rag`: the protocol the Angular chat in part 7 speaks. The AG-UI thread ID is the conversation ID. To try it from the command line with the official AG-UI client:

```bash
cd scripts/ag-ui-client
npm install
npm run chat -- "How do I use Ollama from code written for OpenAI?" "And how do I do that with LM Studio?"
```

It prints each event as it arrives: the search step, the sources, the answer, and the sources again with the cited ones marked.

On startup it starts PostgreSQL from `compose.yaml` and embeds the documents in `corpus/` (only new and changed ones on later starts). To see what retrieval finds for a question, without asking the model:

```bash
curl -G http://localhost:8080/api/search --data-urlencode "q=How do I use Ollama from code written for OpenAI?"
```

After changing files in `corpus/`, re-embed them without restarting:

```bash
curl -X POST http://localhost:8080/api/ingest
```

Use `./mvnw spring-boot:run` rather than `java -jar`: Spring Boot leaves its Docker Compose support out of packaged jars, so a jar won't start the database for you.

If your models have other names, start it with `CHAT_MODEL=your-model` or `EMBEDDING_MODEL=your-model` in front. If Ollama runs elsewhere, set `OLLAMA_BASE_URL`. A different embedding model may need a different `spring.ai.vectorstore.pgvector.dimensions`.

## Run the chat interface

With the backend running, in a second terminal:

```bash
cd frontend
npm install
npm start
```

Then open http://localhost:4200. The dev server passes `/agent` and `/api` on to the backend. See [`frontend/README.md`](frontend/README.md).

## The database

`compose.yaml` runs PostgreSQL with the pgvector extension. From part 3 on, Spring Boot starts it when the backend starts, and stops it when the backend stops. The data stays in a Docker volume; `docker compose down -v` removes it. To try it by hand:

```bash
docker compose up -d
docker compose exec postgres psql -U ragchat -d ragchat -c "CREATE EXTENSION IF NOT EXISTS vector; SELECT extversion FROM pg_extension WHERE extname = 'vector';"
docker compose down
```

The credentials in `compose.yaml` are for local development only.
