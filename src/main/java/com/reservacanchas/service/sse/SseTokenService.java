package com.reservacanchas.service.sse;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gestión de tickets efímeros y de un solo uso para SSE.
 * Evita enviar JWT en URLs y asegura que los tokens caduquen rápidamente.
 * Cero registro de tokens en logs (Regla 2).
 */
@Service
public class SseTokenService {

    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, TicketInfo> tickets = new ConcurrentHashMap<>();

    private record TicketInfo(String username, String purpose, Instant expiresAt) {}

    public String generarTicket(String username, String purpose, int ttlSeconds) {
        limpiarExpirados();
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        Instant expiresAt = Instant.now().plusSeconds(ttlSeconds > 0 ? ttlSeconds : 60);
        tickets.put(ticket, new TicketInfo(username, purpose != null ? purpose : "sse_stream", expiresAt));
        return ticket;
    }

    public boolean validarYConsumirTicket(String ticket, String expectedPurpose) {
        limpiarExpirados();
        if (ticket == null || ticket.isBlank()) {
            return false;
        }

        TicketInfo info = tickets.get(ticket);
        if (info == null) {
            return false;
        }

        if (Instant.now().isAfter(info.expiresAt())) {
            tickets.remove(ticket);
            return false;
        }

        if (expectedPurpose != null && !expectedPurpose.equals(info.purpose())) {
            return false;
        }

        tickets.remove(ticket); // Single use tras validación exitosa
        return true;
    }

    private void limpiarExpirados() {
        Instant now = Instant.now();
        tickets.entrySet().removeIf(entry -> now.isAfter(entry.getValue().expiresAt()));
    }
}
