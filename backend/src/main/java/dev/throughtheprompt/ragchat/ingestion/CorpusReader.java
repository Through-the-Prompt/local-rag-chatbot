package dev.throughtheprompt.ragchat.ingestion;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import java.util.ArrayList;
import java.util.HashMap;

import org.springframework.ai.document.Document;
import org.yaml.snakeyaml.Yaml;

/**
 * Reads the corpus folder: one {@link SourceFile} per Markdown or MDX file,
 * split into one document per section (## or ### heading), with the metadata
 * we need for citations later.
 */
final class CorpusReader {

    /** One file from the corpus, with its sections. */
    record SourceFile(String source, String title, String url, String hash, List<Document> sections) {}

    private final Path corpusDir;
    private final String siteUrl;

    CorpusReader(Path corpusDir, String siteUrl) {
        this.corpusDir = corpusDir;
        this.siteUrl = siteUrl.endsWith("/") ? siteUrl : siteUrl + "/";
    }

    List<SourceFile> read() {
        try (Stream<Path> files = Files.walk(corpusDir)) {
            return files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".md") || p.toString().endsWith(".mdx"))
                    .filter(p -> !p.getFileName().toString().equalsIgnoreCase("README.md"))
                    .sorted()
                    .map(this::readFile)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Can't read the corpus at " + corpusDir.toAbsolutePath(), e);
        }
    }

    SourceFile readFile(Path file) {
        String raw;
        try {
            raw = Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        // The site's files start with YAML frontmatter between two --- lines.
        String[] parts = raw.strip().split("(?m)^---\\s*$", 3);
        if (parts.length < 3) {
            throw new IllegalArgumentException(file + " has no frontmatter with a title");
        }
        Map<String, Object> frontmatter = new Yaml().load(parts[1]);
        String title = String.valueOf(frontmatter.get("title"));

        // corpus/lab/experiments/x.mdx -> lab/experiments/x
        String source = corpusDir.relativize(file).toString().replace('\\', '/');
        String url = siteUrl + source.replaceAll("\\.mdx?$", "") + "/";

        String markdown = MdxCleaner.clean(parts[2]);
        Map<String, Object> metadata = Map.of("source", source, "document_title", title, "url", url);
        List<Document> sections = splitBySection(markdown, metadata);

        return new SourceFile(source, title, url, sha256(raw), sections);
    }

    /**
     * One document per ## or ### heading. A heading inside a code fence (a
     * comment in a shell script, say) is not a heading, so fences are tracked.
     * Text before the first heading becomes an "Introduction" section.
     */
    static List<Document> splitBySection(String markdown, Map<String, Object> metadata) {
        List<Document> sections = new ArrayList<>();
        String heading = "Introduction";
        StringBuilder body = new StringBuilder();
        boolean inFence = false;

        for (String line : markdown.split("\n", -1)) {
            if (line.startsWith("```")) inFence = !inFence;
            if (!inFence && line.matches("#{2,3} .+")) {
                addSection(sections, heading, body, metadata);
                heading = line.replaceFirst("#{2,3} ", "").strip();
                body.setLength(0);
            } else {
                body.append(line).append('\n');
            }
        }
        addSection(sections, heading, body, metadata);
        return sections;
    }

    private static void addSection(List<Document> sections, String heading, StringBuilder body,
                                   Map<String, Object> metadata) {
        String text = body.toString().strip();
        if (text.isEmpty()) return;
        Map<String, Object> sectionMetadata = new HashMap<>(metadata);
        sectionMetadata.put("section", heading);
        sections.add(Document.builder().text(text).metadata(sectionMetadata).build());
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
