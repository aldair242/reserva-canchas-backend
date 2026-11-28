package com.reservacanchas.sse;

import com.reservacanchas.service.sse.SseNotificationService;
import com.reservacanchas.service.sse.SseTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SseRealtimeTest {

    @Test
    void sseTokenService_flujoSingleUseYExpiracion() throws InterruptedException {
        SseTokenService tokenService = new SseTokenService();

        // 1. Generar ticket efímero con TTL de 1 segundo
        String ticket = tokenService.generarTicket("user1", "sse_stream", 1);
        assertNotNull(ticket);
        assertFalse(ticket.isBlank());

        // 2. Validar con propósito incorrecto -> falla
        assertFalse(tokenService.validarYConsumirTicket(ticket, "otro_proposito"));

        // 3. Validar con propósito correcto -> éxito
        assertTrue(tokenService.validarYConsumirTicket(ticket, "sse_stream"));

        // 4. Segundo intento (single use) -> falla
        assertFalse(tokenService.validarYConsumirTicket(ticket, "sse_stream"));

        // 5. Expiración
        String ticket2 = tokenService.generarTicket("user1", "sse_stream", 1);
        Thread.sleep(1200);
        assertFalse(tokenService.validarYConsumirTicket(ticket2, "sse_stream"));
    }

    @Test
    void sseNotificationService_suscribirYEmitirEventos() {
        SseNotificationService notificationService = new SseNotificationService();

        assertEquals(0, notificationService.getConexionesActivas());

        SseEmitter emitter = notificationService.suscribir("cliente-test-1");
        assertNotNull(emitter);
        assertEquals(1, notificationService.getConexionesActivas());

        // Difundir eventos en los distintos tópicos requeridos por la Etapa 4
        assertDoesNotThrow(() -> {
            notificationService.notificarReserva(101L, "CONFIRMADA", Map.of("precio", 100));
            notificationService.notificarPago(201L, "PAGADO", Map.of("monto", 100));
            notificationService.notificarGol(301L, "A", Map.of("golId", 501L));
            notificationService.notificarMarcador(301L, 2, 1);
            notificationService.notificarClip(301L, 401L, "http://localhost/clips/clip_1.mp4");
            notificationService.notificarCamara(1L, "ONLINE", Map.of("fps", 30));
        });
    }
}
