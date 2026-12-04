package com.travelai.db;

import com.travelai.config.AppPaths;
import com.travelai.repo.SpotRepository;
import com.travelai.repo.UserRepository;
import com.travelai.service.RagService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class DatabaseInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    private final JdbcTemplate jdbc;
    private final AppPaths paths;
    private final SpotRepository spotRepository;
    private final UserRepository userRepository;
    private final RagService ragService;

    public DatabaseInitializer(JdbcTemplate jdbc, AppPaths paths, SpotRepository spotRepository,
                               UserRepository userRepository, RagService ragService) {
        this.jdbc = jdbc;
        this.paths = paths;
        this.spotRepository = spotRepository;
        this.userRepository = userRepository;
        this.ragService = ragService;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        createSchema();
        seedSpots();
        seedDemoUser();
        seedVectorStore();
    }

    private void createSchema() throws Exception {
        String sql = new String(new ClassPathResource("schema.sql").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        for (String statement : sql.split(";")) {
            if (!statement.trim().isBlank()) {
                jdbc.execute(statement.trim());
            }
        }
        log.info("SQLite schema ready: {}", paths.dbPath());
    }

    private void seedSpots() {
        if (spotRepository.count() > 0) {
            return;
        }
        List<Map<String, Object>> seed = readSpots();
        if (!seed.isEmpty()) {
            int inserted = spotRepository.upsert(seed);
            log.info("Seeded {} spots", inserted);
        }
    }

    private void seedDemoUser() {
        if (userRepository.findByLogin("demo") != null) {
            return;
        }
        Map<String, Object> preferences = new LinkedHashMap<>();
        preferences.put("travel_style", "relaxed");
        preferences.put("budget_level", "comfort");
        preferences.put("pace", 3);
        preferences.put("notes", "喜欢历史建筑与当地美食");
        userRepository.create("demo", "demo@example.com", "demo123", preferences);
        log.info("Created demo account: demo / demo123");
    }

    private void seedVectorStore() {
        try {
            if (ragService.spotCount() == 0) {
                List<Map<String, Object>> spots = spotRepository.all(500);
                int added = ragService.addSpots(spots);
                log.info("Wrote {} spots to vector store", added);
            }
            if (ragService.guideCount() == 0) {
                List<Map<String, Object>> guides = readGuides();
                int added = ragService.addGuides(guides);
                log.info("Wrote {} guides to vector store", added);
            }
        } catch (Exception exception) {
            log.warn("Vector store bootstrap failed: {}", exception.getMessage());
        }
    }

    private List<Map<String, Object>> readSpots() {
        try {
            Path local = paths.seedFile("spots_seed.json");
            String text;
            if (local != null) {
                text = Files.readString(local, StandardCharsets.UTF_8);
            } else {
                text = new String(new ClassPathResource("data/spots_seed.json").getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8);
            }
            Map<String, Object> payload = Json.map(text);
            Object spots = payload.get("spots");
            return maps(spots);
        } catch (Exception exception) {
            log.warn("Unable to read spot seed: {}", exception.getMessage());
            return List.of();
        }
    }

    private List<Map<String, Object>> readGuides() {
        try {
            Path local = paths.seedFile("guides_seed.json");
            String text;
            if (local != null) {
                text = Files.readString(local, StandardCharsets.UTF_8);
            } else {
                text = new String(new ClassPathResource("data/guides_seed.json").getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8);
            }
            return maps(Json.mapper().readValue(text, List.class));
        } catch (Exception exception) {
            log.warn("Unable to read guide seed: {}", exception.getMessage());
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add((Map<String, Object>) map);
                }
            }
        }
        return result;
    }
}
