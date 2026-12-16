package dev.throughtheprompt.ragchat.ingestion;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Reads the corpus, splits it into chunks and stores them with their
 * embeddings in pgvector. Running it again only re-embeds files that changed,
 * and removes the chunks of files that were deleted.
 */
@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    public record Report(int files, int embedded, int unchanged, int removed, int chunks) {}

    private final VectorStore vectorStore;
    private final JdbcClient jdbc;
    private final CorpusReader reader;
    private final TokenTextSplitter splitter;

    IngestionService(VectorStore vectorStore, JdbcClient jdbc,
                     @Value("${ragchat.ingestion.corpus-dir}") String corpusDir,
                     @Value("${ragchat.ingestion.site-url}") String siteUrl,
                     @Value("${ragchat.ingestion.chunk-size}") int chunkSize) {
        this.vectorStore = vectorStore;
        this.jdbc = jdbc;
        this.reader = new CorpusReader(Path.of(corpusDir), siteUrl);
        this.splitter = TokenTextSplitter.builder()
                .withChunkSize(chunkSize)       // tokens per chunk, roughly
                .withKeepSeparator(true)        // keep line breaks, so code stays readable
                .build();
    }

    public synchronized Report ingest() {
        Map<String, String> stored = storedHashes();
        List<CorpusReader.SourceFile> files = reader.read();
        int embedded = 0, unchanged = 0, chunks = 0;

        for (CorpusReader.SourceFile file : files) {
            if (file.hash().equals(stored.get(file.source()))) {
                unchanged++;
                continue;
            }
            List<Document> fileChunks = chunk(file);
            deleteSource(file.source());           // old chunks of this file, if any
            vectorStore.add(fileChunks);           // embeds each chunk, then inserts it
            log.info("Embedded {} ({} chunks)", file.source(), fileChunks.size());
            embedded++;
            chunks += fileChunks.size();
        }

        Set<String> current = files.stream().map(CorpusReader.SourceFile::source).collect(Collectors.toSet());
        List<String> gone = stored.keySet().stream().filter(s -> !current.contains(s)).toList();
        gone.forEach(this::deleteSource);

        Report report = new Report(files.size(), embedded, unchanged, gone.size(), chunks);
        log.info("Ingestion done: {}", report);
        return report;
    }

    /** Split each section into chunks, and give every chunk its context and a stable ID. */
    List<Document> chunk(CorpusReader.SourceFile file) {
        List<Document> chunks = new ArrayList<>();
        for (Document section : file.sections()) {
            for (Document piece : splitter.apply(List.of(section))) {
                int index = chunks.size();
                Map<String, Object> metadata = new HashMap<>(piece.getMetadata());
                metadata.put("content_hash", file.hash());
                metadata.put("chunk_index", index);

                // "Running AI locally with Ollama › Install Ollama" above the text helps
                // retrieval: a chunk that says "run this command" now also says what for.
                String context = file.title() + " › " + metadata.get("section");
                chunks.add(Document.builder()
                        .id(stableId(file.source(), index))
                        .text(context + "\n\n" + piece.getText())
                        .metadata(metadata)
                        .build());
            }
        }
        return chunks;
    }

    /** The same file and position always get the same ID. */
    private static String stableId(String source, int index) {
        return UUID.nameUUIDFromBytes((source + "#" + index).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void deleteSource(String source) {
        vectorStore.delete(new FilterExpressionBuilder().eq("source", source).build());
    }

    /** source -> content hash, for everything already in the store. */
    private Map<String, String> storedHashes() {
        return jdbc.sql("""
                        SELECT DISTINCT metadata->>'source' AS source, metadata->>'content_hash' AS hash
                        FROM vector_store
                        """)
                .query((rs, n) -> Map.entry(rs.getString("source"), rs.getString("hash")))
                .list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a));
    }
}
