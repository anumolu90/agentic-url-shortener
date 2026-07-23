package com.schwab.agentic.orchestrator.agents;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Real static analysis over the actual shortener source tree -- used by the
 * brownfield scenario's Design stage to answer "which modules/files does
 * this bug/enhancement touch" from the live codebase instead of a
 * fabricated answer. This is a plain keyword/grep-level scan (no AST), which
 * is enough to demonstrate genuine codebase reasoning without pulling in a
 * parser dependency.
 */
public final class CodebaseScanner {

    private CodebaseScanner() {
    }

    public record Hit(String relativePath, List<String> matchedLines) {
    }

    public static List<Hit> scan(Path root, List<String> keywords) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines;
                try {
                    lines = Files.readAllLines(path);
                } catch (IOException e) {
                    continue;
                }
                List<String> matches = new ArrayList<>();
                for (String line : lines) {
                    for (String keyword : keywords) {
                        if (line.contains(keyword)) {
                            matches.add(line.trim());
                            break;
                        }
                    }
                }
                if (!matches.isEmpty()) {
                    hits.add(new Hit(root.relativize(path).toString(), matches));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return hits;
    }
}
