package com.reservacanchas.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reservacanchas.service.DetectorClientService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;

@Service
public class DetectorClientServiceImpl implements DetectorClientService {

    private static final Logger log = LoggerFactory.getLogger(DetectorClientServiceImpl.class);

    private final String detectorUrl;
    private final String apiKey;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public DetectorClientServiceImpl(
            @Value("${detector.url:http://127.0.0.1:8000}") String detectorUrl,
            @Value("${detector.api-key:dev-detector-secret-key-32-chars-ok}") String apiKey,
            ObjectMapper objectMapper) {
        this.detectorUrl = detectorUrl.endsWith("/") ? detectorUrl.substring(0, detectorUrl.length() - 1) : detectorUrl;
        this.apiKey = apiKey;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Override
    public Map<String, Object> listarCamarasDetectadas() {
        return ejecutarGet("/cameras");
    }

    @Override
    public Map<String, Object> conectarCamara(Object source) {
        Map<String, Object> body = Map.of("source", source);
        return ejecutarPost("/cameras/select", body);
    }

    @Override
    public Map<String, Object> obtenerEstadoCamara() {
        return ejecutarGet("/cameras/status");
    }

    @Override
    public Map<String, Object> crearTicketStream(String purpose, int ttlSeconds) {
        Map<String, Object> body = Map.of(
                "purpose", purpose != null ? purpose : "live_stream",
                "ttl_seconds", ttlSeconds > 0 ? ttlSeconds : 60
        );
        return ejecutarPost("/auth/ticket", body);
    }

    @Override
    public Map<String, Object> iniciarGrabacion(Long partidoId) {
        return ejecutarPost("/recordings/" + partidoId + "/start", Collections.emptyMap());
    }

    @Override
    public Map<String, Object> detenerGrabacion(Long partidoId) {
        return ejecutarPost("/recordings/" + partidoId + "/stop", Collections.emptyMap());
    }

    @Override
    public Map<String, Object> obtenerEstadoGrabacion(Long partidoId) {
        return ejecutarGet("/recordings/" + partidoId + "/status");
    }

    @Override
    public Map<String, Object> obtenerManifiestoGrabacion(Long partidoId) {
        return ejecutarGet("/recordings/" + partidoId + "/manifest");
    }

    @Override
    public Map<String, Object> guardarCalibracion(Long canchaId, Map<String, Object> calibData) {
        return ejecutarPost("/calibration/" + canchaId, calibData);
    }

    @Override
    public Map<String, Object> obtenerCalibracion(Long canchaId) {
        return ejecutarGet("/calibration/" + canchaId);
    }

    @Override
    public Map<String, Object> iniciarTracker(Long partidoId, Long camaraId) {
        Map<String, Object> body = Map.of(
                "partido_id", partidoId,
                "camara_id", camaraId != null ? camaraId : 1
        );
        return ejecutarPost("/tracker/start", body);
    }

    @Override
    public Map<String, Object> detenerTracker() {
        return ejecutarPost("/tracker/stop", Map.of());
    }

    @Override
    public Map<String, Object> obtenerEstadoTracker() {
        return ejecutarGet("/tracker/status");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> ejecutarGet(String path) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(detectorUrl + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("X-API-Key", apiKey)
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return objectMapper.readValue(response.body(), Map.class);
            }
            log.warn("Llamada GET a detector {} retorno status {}: {}", path, response.statusCode(), response.body());
            return Map.of("error", "Status " + response.statusCode(), "detail", response.body() != null ? response.body() : "");
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            log.warn("Fallo de conexion con detector en GET {}: {}", path, msg);
            return Map.of("error", "Conexion fallida con servicio detector", "detail", msg);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> ejecutarPost(String path, Object body) {
        try {
            String jsonBody = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(detectorUrl + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("X-API-Key", apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return objectMapper.readValue(response.body(), Map.class);
            }
            log.warn("Llamada POST a detector {} retorno status {}: {}", path, response.statusCode(), response.body());
            return Map.of("error", "Status " + response.statusCode(), "detail", response.body() != null ? response.body() : "");
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            log.warn("Fallo de conexion con detector en POST {}: {}", path, msg);
            return Map.of("error", "Conexion fallida con servicio detector", "detail", msg);
        }
    }
}
