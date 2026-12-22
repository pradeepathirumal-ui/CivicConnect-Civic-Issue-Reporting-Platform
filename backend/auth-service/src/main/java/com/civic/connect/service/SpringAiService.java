package com.civic.connect.service;

import com.civic.connect.model.AIAnalysis;
import com.civic.connect.model.Complaint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SpringAiService {

    private static final Logger log = LoggerFactory.getLogger(SpringAiService.class);
    private static final String GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";

    @Value("${gemini.api-key:${GEMINI_API_KEY:}}")
    private String geminiApiKey;

    @Value("${gemini.model:gemini-flash-lite-latest}")
    private String geminiModel;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /**
     * Performs AI analysis on complaint title, description, category, and location using Google Gemini.
     * Falls back safely to deterministic classification if API key is unset or the external call fails.
     */
    public AIAnalysis analyzeComplaint(Complaint complaint) {
        AIAnalysis fallback = buildFallbackAnalysis(
                complaint.getTitle(),
                complaint.getDescription(),
                complaint.getCategory(),
                complaint.getLocationAddress()
        );
        fallback.setComplaint(complaint);

        if (geminiApiKey == null || geminiApiKey.isBlank()) {
            return fallback;
        }

        try {
            AIAnalysis live = callGemini(
                    complaint.getTitle(),
                    complaint.getDescription(),
                    complaint.getCategory(),
                    complaint.getLocationAddress()
            );
            live.setComplaint(complaint);
            return live;
        } catch (Exception ex) {
            log.warn("Gemini AI analysis failed, using rule-based fallback: {}", ex.getMessage());
            return fallback;
        }
    }

    /**
     * Standalone text analysis helper for pre-submission classification and multilingual voice complaints.
     */
    public Map<String, Object> analyzeText(String title, String description, String category, String locationAddress) {
        AIAnalysis analysis;
        boolean usedGemini = false;
        if (geminiApiKey != null && !geminiApiKey.isBlank()) {
            try {
                analysis = callGemini(title, description, category, locationAddress);
                usedGemini = true;
            } catch (Exception ex) {
                log.warn("Gemini text pre-analysis failed, using rule-based fallback: {}", ex.getMessage());
                analysis = buildFallbackAnalysis(title, description, category, locationAddress);
            }
        } else {
            analysis = buildFallbackAnalysis(title, description, category, locationAddress);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("detectedIssue", analysis.getDetectedIssue());
        result.put("detectedDepartment", analysis.getDetectedDepartment());
        result.put("recommendedCategory", analysis.getRecommendedCategory());
        result.put("summary", analysis.getSummary());
        result.put("keywords", analysis.getKeywords());
        result.put("assignedPriority", analysis.getAssignedPriority());
        result.put("urgencyLevel", analysis.getUrgencyLevel());
        result.put("confidenceScore", analysis.getConfidenceScore());
        result.put("engine", usedGemini ? "Google-Gemini-" + safeModelName() : "Rule-Fallback");
        return result;
    }

    private AIAnalysis callGemini(String title, String description, String category, String locationAddress) throws Exception {
        String activeModel = safeModelName();
        String url = GEMINI_BASE_URL + activeModel + ":generateContent?key="
                + URLEncoder.encode(geminiApiKey.trim(), StandardCharsets.UTF_8);

        String prompt = buildPrompt(title, description, category, locationAddress);

        Map<String, Object> payload = Map.of(
                "contents", List.of(
                        Map.of("parts", List.of(Map.of("text", prompt)))
                ),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "temperature", 0.2
                )
        );

        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(25))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }

        JsonNode root = objectMapper.readTree(response.body());
        String modelText = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
        if (modelText.isBlank()) {
            throw new IllegalStateException("Empty Gemini candidate response");
        }

        String cleanedJson = stripMarkdownCodeFences(modelText);
        JsonNode aiJson = objectMapper.readTree(cleanedJson);

        String fallbackCat = (category != null && !category.isBlank()) ? category : "Road Maintenance";
        String detectedIssue = truncate(textOrDefault(aiJson, "detectedIssue", title != null ? title : "Civic Issue"), 200);
        String detectedDepartment = truncate(textOrDefault(aiJson, "detectedDepartment", fallbackCat), 100);
        String recommendedCategory = truncate(textOrDefault(aiJson, "recommendedCategory", detectedDepartment), 100);
        String summary = textOrDefault(aiJson, "summary", "Issue analyzed and routed to " + detectedDepartment + ".");
        String keywords = truncate(textOrDefault(aiJson, "keywords", recommendedCategory + ", civic-issue"), 300);
        String priority = normalizePriority(textOrDefault(aiJson, "assignedPriority", "MEDIUM"));
        String urgency = normalizeUrgency(textOrDefault(aiJson, "urgencyLevel", "NORMAL"));

        double confidence = aiJson.path("confidenceScore").asDouble(0.90);
        if (confidence > 1.0 && confidence <= 100.0) {
            confidence = confidence / 100.0;
        }
        if (confidence < 0.0 || confidence > 1.0) {
            confidence = 0.90;
        }

        String engineLabel = "Google-Gemini-" + activeModel;
        String rawMeta = objectMapper.writeValueAsString(Map.of(
                "status", "success",
                "engine", engineLabel,
                "confidence", confidence,
                "modelResponse", aiJson
        ));

        return AIAnalysis.builder()
                .detectedIssue(detectedIssue)
                .detectedDepartment(detectedDepartment)
                .summary(summary)
                .keywords(keywords)
                .assignedPriority(truncate(priority, 50))
                .urgencyLevel(truncate(urgency, 50))
                .recommendedCategory(recommendedCategory)
                .confidenceScore(confidence)
                .rawResponse(rawMeta)
                .build();
    }

    private String buildPrompt(String title, String description, String category, String locationAddress) {
        return """
                You are the CivicConnect Municipal AI Triage Assistant for Tamil Nadu, India.
                Analyze the following citizen complaint (which may be in English, Tamil, or Tanglish).
                Return ONLY a valid JSON object with these exact keys:
                - "detectedIssue": short concise English summary of the problem (max 150 chars)
                - "detectedDepartment": best matching department from ["Road Maintenance", "Water Board", "Electricity Dept", "Streetlight Dept", "Sanitation Dept", "Flooding Dept", "Drainage Dept"]
                - "recommendedCategory": same matching department/category name from the list above
                - "summary": 1-2 clear English sentences explaining the severity, civic impact, and recommended action
                - "keywords": comma-separated lowercase keywords (max 200 chars)
                - "assignedPriority": one of ["CRITICAL", "HIGH", "MEDIUM", "LOW"]
                - "urgencyLevel": one of ["EMERGENCY", "HIGH", "NORMAL", "LOW"]
                - "confidenceScore": number between 0.50 and 0.99

                Complaint Title: %s
                Complaint Description: %s
                Selected Category: %s
                Location: %s
                """.formatted(
                safeInput(title),
                safeInput(description),
                safeInput(category),
                safeInput(locationAddress)
        );
    }

    private AIAnalysis buildFallbackAnalysis(String title, String description, String category, String locationAddress) {
        String cat = (category != null && !category.isBlank()) ? category : inferCategory((title + " " + description).toLowerCase());
        String combined = ((title != null ? title : "") + " " + (description != null ? description : "") + " " + cat).toLowerCase();

        String priority = "MEDIUM";
        String urgency = "NORMAL";
        double confidence = 0.85;

        if (combined.contains("electrocution") || combined.contains("spark") || combined.contains("fire") || combined.contains("flood")) {
            priority = "CRITICAL";
            urgency = "EMERGENCY";
            confidence = 0.92;
        } else if (combined.contains("pothole") || combined.contains("road") || combined.contains("electricity") || combined.contains("streetlight") || combined.contains("burst")) {
            priority = "HIGH";
            urgency = "HIGH";
            confidence = 0.88;
        }

        String safeTitle = (title != null && !title.isBlank()) ? title : "Civic Issue";
        String safeLoc = (locationAddress != null && !locationAddress.isBlank()) ? locationAddress : "locality";
        String summary = "Fallback AI Summary: " + safeTitle + " reported at " + safeLoc + ". Categorized under " + cat + ".";
        String keywords = truncate(cat + ", civic-issue, " + safeLoc, 300);

        return AIAnalysis.builder()
                .detectedIssue(truncate(safeTitle, 200))
                .detectedDepartment(truncate(cat, 100))
                .summary(summary)
                .keywords(keywords)
                .assignedPriority(priority)
                .urgencyLevel(urgency)
                .recommendedCategory(truncate(cat, 100))
                .confidenceScore(confidence)
                .rawResponse("{\"status\":\"fallback\", \"engine\":\"Rule-Fallback\", \"confidence\":" + confidence + "}")
                .build();
    }

    private String inferCategory(String text) {
        if (text.contains("water") || text.contains("pipe") || text.contains("leak") || text.contains("thanni")) return "Water Board";
        if (text.contains("light") || text.contains("lamp") || text.contains("dark")) return "Streetlight Dept";
        if (text.contains("electric") || text.contains("wire") || text.contains("power") || text.contains("current")) return "Electricity Dept";
        if (text.contains("garbage") || text.contains("waste") || text.contains("trash") || text.contains("clean")) return "Sanitation Dept";
        if (text.contains("flood") || text.contains("waterlog")) return "Flooding Dept";
        if (text.contains("drain") || text.contains("sewage") || text.contains("gutter")) return "Drainage Dept";
        return "Road Maintenance";
    }

    private String safeModelName() {
        return (geminiModel == null || geminiModel.isBlank()) ? "gemini-flash-lite-latest" : geminiModel.trim();
    }

    private String safeInput(String val) {
        return val == null || val.isBlank() ? "N/A" : val.trim();
    }

    private String textOrDefault(JsonNode node, String field, String fallback) {
        String val = node.path(field).asText("");
        return val.isBlank() ? fallback : val.trim();
    }

    private String stripMarkdownCodeFences(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline != -1) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
        }
        return trimmed.trim();
    }

    private String normalizePriority(String value) {
        String up = value.toUpperCase();
        if (up.contains("CRIT")) return "CRITICAL";
        if (up.contains("HIGH")) return "HIGH";
        if (up.contains("LOW")) return "LOW";
        return "MEDIUM";
    }

    private String normalizeUrgency(String value) {
        String up = value.toUpperCase();
        if (up.contains("EMERG") || up.contains("IMMED")) return "EMERGENCY";
        if (up.contains("HIGH")) return "HIGH";
        if (up.contains("LOW")) return "LOW";
        return "NORMAL";
    }

    private String truncate(String val, int maxLen) {
        if (val == null) return "";
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }
}
