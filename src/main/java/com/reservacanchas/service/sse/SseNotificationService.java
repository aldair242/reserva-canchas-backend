package com.reservacanchas.service.sse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Servicio centralizado de notificaciones en tiempo real vía Server-Sent Events (SSE).
 * Soporta reconexión automática cliente (retry: 5000ms) y difusión a múltiples clientes.
 */
@Service
public class SseNotificationService {

    private static final Logger log = LoggerFactory.getLogger(SseNotificationService.class);
    private static final Long SSE_TIMEOUT = 30 * 60 * 1000L; // 30 minutos

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public SseEmitter suscribir(String clientId) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT);

        emitter.onCompletion(() -> {
            emitters.remove(emitter);
            log.debug("Conexión SSE completada para cliente {}", clientId);
        });

        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            log.debug("Conexión SSE expiró por timeout para cliente {}", clientId);
        });

        emitter.onError(e -> {
            emitters.remove(emitter);
            log.debug("Error en conexión SSE para cliente {}: {}", clientId, e.getMessage());
        });

        emitters.add(emitter);

        // Mensaje inicial de bienvenida para establecer el stream y tiempo de reconexión
        try {
            emitter.send(SseEmitter.event()
                    .name("conectado")
                    .reconnectTime(5000L)
                    .data(Map.of("mensaje", "Conexión SSE establecida", "clientId", clientId != null ? clientId : "anon")));
        } catch (IOException e) {
            emitters.remove(emitter);
        }

        return emitter;
    }

    public void emitirEvento(String tipoEvento, Object datos) {
        List<SseEmitter> fallidos = new CopyOnWriteArrayList<>();

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name(tipoEvento)
                        .data(datos));
            } catch (Exception e) {
                fallidos.add(emitter);
            }
        }

        emitters.removeAll(fallidos);
    }

    public void notificarReserva(Long reservaId, String estado, Object detalle) {
        emitirEvento("reserva", Map.of(
                "reservaId", reservaId != null ? reservaId : 0L,
                "estado", estado != null ? estado : "",
                "detalle", detalle != null ? detalle : Map.of()
        ));
    }

    public void notificarPago(Long pagoId, String estado, Object detalle) {
        emitirEvento("pago", Map.of(
                "pagoId", pagoId != null ? pagoId : 0L,
                "estado", estado != null ? estado : "",
                "detalle", detalle != null ? detalle : Map.of()
        ));
    }

    public void notificarGol(Long partidoId, String equipo, Object detalle) {
        emitirEvento("gol", Map.of(
                "partidoId", partidoId != null ? partidoId : 0L,
                "equipo", equipo != null ? equipo : "",
                "detalle", detalle != null ? detalle : Map.of()
        ));
    }

    public void notificarMarcador(Long partidoId, int golesA, int golesB) {
        emitirEvento("marcador", Map.of(
                "partidoId", partidoId != null ? partidoId : 0L,
                "golesA", golesA,
                "golesB", golesB
        ));
    }

    public void notificarClip(Long partidoId, Long clipId, String urlVideo) {
        emitirEvento("clip", Map.of(
                "partidoId", partidoId != null ? partidoId : 0L,
                "clipId", clipId != null ? clipId : 0L,
                "urlVideo", urlVideo != null ? urlVideo : ""
        ));
    }

    public void notificarCamara(Long camaraId, String estado, Object detalle) {
        emitirEvento("camara", Map.of(
                "camaraId", camaraId != null ? camaraId : 0L,
                "estado", estado != null ? estado : "",
                "detalle", detalle != null ? detalle : Map.of()
        ));
    }

    public int getConexionesActivas() {
        return emitters.size();
    }
}
