package com.reservacanchas.controller;

import com.reservacanchas.service.sse.SseNotificationService;
import com.reservacanchas.service.sse.SseTokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@RestController
@RequestMapping("/api/realtime")
@Tag(name = "Tiempo Real (SSE)", description = "Transmisión de eventos en vivo mediante Server-Sent Events con tickets efímeros")
public class SseController {

    private final SseTokenService sseTokenService;
    private final SseNotificationService sseNotificationService;

    public SseController(SseTokenService sseTokenService, SseNotificationService sseNotificationService) {
        this.sseTokenService = sseTokenService;
        this.sseNotificationService = sseNotificationService;
    }

    @PostMapping("/ticket")
    @Operation(summary = "Generar un ticket efímero de propósito único para conexión SSE sin exponer JWT en URL")
    public ResponseEntity<Map<String, Object>> generarTicket(
            @RequestParam(defaultValue = "sse_stream") String purpose,
            @RequestParam(defaultValue = "60") int ttlSeconds,
            Authentication authentication) {

        String username = authentication != null ? authentication.getName() : "anon";
        String ticket = sseTokenService.generarTicket(username, purpose, ttlSeconds);

        return ResponseEntity.ok(Map.of(
                "ticket", ticket,
                "purpose", purpose,
                "ttlSeconds", ttlSeconds
        ));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Canal de Server-Sent Events en tiempo real protegido con ticket temporal de un solo uso")
    public ResponseEntity<SseEmitter> streamEventos(
            @RequestParam(name = "ticket") String ticket) {

        boolean valido = sseTokenService.validarYConsumirTicket(ticket, "sse_stream");
        if (!valido) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        SseEmitter emitter = sseNotificationService.suscribir("client-" + System.currentTimeMillis());
        return ResponseEntity.ok(emitter);
    }

    @GetMapping("/estado")
    @Operation(summary = "Consultar cantidad de clientes conectados al canal SSE")
    public ResponseEntity<Map<String, Object>> estado() {
        return ResponseEntity.ok(Map.of(
                "conexionesActivas", sseNotificationService.getConexionesActivas()
        ));
    }
}
