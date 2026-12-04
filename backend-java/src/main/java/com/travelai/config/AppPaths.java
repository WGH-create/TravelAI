package com.travelai.config;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Component
public class AppPaths {

    private final Path dataDir;
    private final Path dbPath;
    private final Path vectorDir;

    public AppPaths(Environment environment) {
        String configuredDir = environment.getProperty("travelai.data-dir", "../backend");
        Path candidate = resolve(configuredDir);
        if (!Files.isDirectory(candidate) && configuredDir.startsWith("../")) {
            candidate = resolve("data");
        }
        this.dataDir = candidate;
        try {
            Files.createDirectories(dataDir);
        } catch (IOException ignored) {
        }

        String configuredDb = environment.getProperty("travelai.db-path", "");
        this.dbPath = configuredDb == null || configuredDb.isBlank()
                ? dataDir.resolve("travelai.db")
                : resolve(configuredDb);

        String configuredVector = environment.getProperty("travelai.vector-dir", "");
        this.vectorDir = configuredVector == null || configuredVector.isBlank()
                ? dataDir.resolve("data").resolve("vectorstore")
                : resolveAgainst(dataDir, configuredVector);
        try {
            Files.createDirectories(vectorDir);
        } catch (IOException ignored) {
        }
    }

    public Path dataDir() {
        return dataDir;
    }

    public Path dbPath() {
        return dbPath;
    }

    public Path vectorDir() {
        return vectorDir;
    }

    public Path seedFile(String name) {
        Path local = dataDir.resolve(name);
        return Files.isRegularFile(local) ? local : null;
    }

    private static Path resolve(String value) {
        Path path = Paths.get(value);
        if (!path.isAbsolute()) {
            path = Paths.get(System.getProperty("user.dir")).resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    private static Path resolveAgainst(Path base, String value) {
        Path path = Paths.get(value);
        if (path.isAbsolute()) {
            return path.normalize();
        }
        return base.resolve(path).toAbsolutePath().normalize();
    }
}
