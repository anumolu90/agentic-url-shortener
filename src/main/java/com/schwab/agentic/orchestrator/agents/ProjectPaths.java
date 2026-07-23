package com.schwab.agentic.orchestrator.agents;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/** Resolves paths into the real, running codebase for scenarios that read/write real source files. */
@Component
public class ProjectPaths {

    private final Path root;

    public ProjectPaths(@Value("${orchestrator.project-root:.}") String root) {
        this.root = Path.of(root).toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    public Path resolve(String relative) {
        return root.resolve(relative);
    }

    public Path shortenerSourceRoot() {
        return resolve("src/main/java/com/schwab/agentic/shortener");
    }
}
