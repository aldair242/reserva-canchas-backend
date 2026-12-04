package com.reservacanchas.controller;

import com.reservacanchas.dto.partido.EventoResponse;
import com.reservacanchas.dto.sensor.DeteccionYoloRequest;
import com.reservacanchas.dto.sensor.EventoSensorRequest;
import com.reservacanchas.dto.sensor.LatidoRequest;
import com.reservacanchas.dto.sensor.LatidoResponse;
import com.reservacanchas.mapper.EventoMapper;
import com.reservacanchas.model.Gol;
import com.reservacanchas.service.SensorService;
import com.reservacanchas.service.impl.DetectorPorYolo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sensores")
@Tag(name = "Sensores", description = "Endpoints de ingesta de telemetria y eventos desde dispositivos IoT (sensores y camaras)")
public class SensorController {

    private final SensorService sensorService;
    private final DetectorPorYolo detectorPorYolo;
    private final EventoMapper eventoMapper;
    private final com.reservacanchas.service.DetectorClientService detectorClientService;

    @org.springframework.beans.factory.annotation.Autowired
    public SensorController(SensorService sensorService,
                            DetectorPorYolo detectorPorYolo,
                            EventoMapper eventoMapper,
                            com.reservacanchas.service.DetectorClientService detectorClientService) {
        this.sensorService = sensorService;
        this.detectorPorYolo = detectorPorYolo;
        this.eventoMapper = eventoMapper;
        this.detectorClientService = detectorClientService;
    }

    public SensorController(SensorService sensorService,
                            DetectorPorYolo detectorPorYolo,
                            EventoMapper eventoMapper) {
        this(sensorService, detectorPorYolo, eventoMapper, null);
    }

    @PostMapping("/eventos")
    @Operation(summary = "Registrar evento de gol desde un sensor de arco", description = "Valida las credenciales de sensor (codigoSensor y claveApi), detecta el partido EN_JUEGO en esa cancha, registra el Gol en estado PENDIENTE_ATRIBUCION y dispara de forma asincrona la generacion del clip de video.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Evento de gol registrado y generacion de clip encolada"),
            @ApiResponse(responseCode = "400", description = "No hay partido en juego en la cancha del sensor"),
            @ApiResponse(responseCode = "401", description = "Credenciales invalidas del sensor o sensor inactivo")
    })
    public ResponseEntity<EventoResponse> registrarEvento(@Valid @RequestBody EventoSensorRequest request) {
        EventoResponse response = sensorService.procesarEvento(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/latido")
    @Operation(summary = "Registrar latido de vida de un dispositivo", description = "Actualiza la marca temporal de ultimo latido del dispositivo para monitorear su estado en linea. Requiere codigoSensor y claveApi.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Latido registrado exitosamente"),
            @ApiResponse(responseCode = "401", description = "Credenciales invalidas del sensor o dispositivo inactivo")
    })
    public ResponseEntity<LatidoResponse> registrarLatido(@RequestBody LatidoRequest request) {
        LatidoResponse response = sensorService.registrarLatido(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/yolo/camaras/{camaraId}/deteccion")
    @Operation(summary = "Ingestar o simular detección de gol mediante YOLO desde una cámara de cancha",
            description = "Recibe el resultado de inferencia del modelo YOLO (o una simulación), valida que el partido esté EN_JUEGO, registra el Gol como PENDIENTE_ATRIBUCION (origen YOLO) y dispara la creación asíncrona del Clip.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Detección procesada y generación de clip encolada"),
            @ApiResponse(responseCode = "400", description = "Cámara inactiva, sin partido en juego o confianza insuficiente"),
            @ApiResponse(responseCode = "401", description = "No autenticado o clave API inválida"),
            @ApiResponse(responseCode = "403", description = "No autorizado para gestionar la cámara"),
            @ApiResponse(responseCode = "404", description = "Cámara no encontrada")
    })
    public ResponseEntity<EventoResponse> procesarDeteccionCamara(
            @PathVariable Long camaraId,
            @Valid @RequestBody DeteccionYoloRequest request,
            @org.springframework.web.bind.annotation.RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            org.springframework.security.core.Authentication authentication) {
        DeteccionYoloRequest reqEfectivo = resolverRequestConHeader(request, apiKeyHeader);
        Gol gol = detectorPorYolo.procesarDeteccionPorCamara(camaraId, reqEfectivo, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(eventoMapper.toResponse(gol));
    }

    @PostMapping("/yolo/partidos/{partidoId}/deteccion")
    @Operation(summary = "Simular detección de gol por YOLO directamente en un partido en juego",
            description = "Permite probar y simular la detección inteligente en un partido en curso generando el evento de gol y el correspondiente clip de video.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Detección procesada y clip encolado"),
            @ApiResponse(responseCode = "400", description = "Partido no está EN_JUEGO o confianza inferior al umbral"),
            @ApiResponse(responseCode = "401", description = "No autenticado o credenciales inválidas"),
            @ApiResponse(responseCode = "403", description = "No autorizado para gestionar la sede de este partido"),
            @ApiResponse(responseCode = "404", description = "Partido no encontrado")
    })
    public ResponseEntity<EventoResponse> procesarDeteccionPartido(
            @PathVariable Long partidoId,
            @Valid @RequestBody DeteccionYoloRequest request,
            @org.springframework.web.bind.annotation.RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            org.springframework.security.core.Authentication authentication) {
        DeteccionYoloRequest reqEfectivo = resolverRequestConHeader(request, apiKeyHeader);
        Gol gol = detectorPorYolo.procesarDeteccionPorPartido(partidoId, reqEfectivo, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(eventoMapper.toResponse(gol));
    }

    @org.springframework.web.bind.annotation.GetMapping("/camaras/detectadas")
    @Operation(summary = "Listar cámaras físicas detectadas por el servicio detector en Windows")
    public ResponseEntity<java.util.Map<String, Object>> listarCamarasDetectadas(org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.listarCamarasDetectadas());
    }

    @org.springframework.web.bind.annotation.PostMapping("/camaras/{camaraId}/conectar-dispositivo")
    @Operation(summary = "Vincular y activar un dispositivo de captura físico (índice o URL) en el detector")
    public ResponseEntity<java.util.Map<String, Object>> conectarDispositivo(
            @PathVariable Long camaraId,
            @RequestBody(required = false) java.util.Map<String, Object> body,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        Object source = body != null && body.containsKey("source") ? body.get("source") : 0;
        return ResponseEntity.ok(detectorClientService.conectarCamara(source));
    }

    @org.springframework.web.bind.annotation.PostMapping("/camaras/{camaraId}/ticket-stream")
    @Operation(summary = "Generar un ticket efímero de propósito único para streaming sin exponer JWT")
    public ResponseEntity<java.util.Map<String, Object>> generarTicketStream(
            @PathVariable Long camaraId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "live_stream") String purpose,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "60") int ttlSeconds,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.crearTicketStream(purpose, ttlSeconds));
    }

    @org.springframework.web.bind.annotation.GetMapping("/camaras/estado-dispositivo")
    @Operation(summary = "Consultar estado del flujo de video en vivo (FPS, conexión, caídas)")
    public ResponseEntity<java.util.Map<String, Object>> estadoDispositivo(org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.obtenerEstadoCamara());
    }

    @org.springframework.web.bind.annotation.PostMapping("/grabaciones/partidos/{partidoId}/iniciar")
    @Operation(summary = "Control manual: Iniciar grabación segmentada para un partido")
    public ResponseEntity<java.util.Map<String, Object>> iniciarGrabacionManual(
            @PathVariable Long partidoId,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.iniciarGrabacion(partidoId));
    }

    @org.springframework.web.bind.annotation.PostMapping("/grabaciones/partidos/{partidoId}/detener")
    @Operation(summary = "Control manual: Detener grabación segmentada para un partido")
    public ResponseEntity<java.util.Map<String, Object>> detenerGrabacionManual(
            @PathVariable Long partidoId,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.detenerGrabacion(partidoId));
    }

    @org.springframework.web.bind.annotation.GetMapping("/grabaciones/partidos/{partidoId}/estado")
    @Operation(summary = "Consultar estado de escritura y segmentos de grabación para un partido")
    public ResponseEntity<java.util.Map<String, Object>> estadoGrabacion(
            @PathVariable Long partidoId,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.obtenerEstadoGrabacion(partidoId));
    }

    @org.springframework.web.bind.annotation.GetMapping("/grabaciones/partidos/{partidoId}/manifiesto")
    @Operation(summary = "Consultar manifiesto JSON de segmentos grabados y tramos sin video")
    public ResponseEntity<java.util.Map<String, Object>> manifiestoGrabacion(
            @PathVariable Long partidoId,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.obtenerManifiestoGrabacion(partidoId));
    }

    @org.springframework.web.bind.annotation.PostMapping("/calibracion/{canchaId}")
    @Operation(summary = "Calibrar perspectiva de la pantalla del celular y arcos para una cancha")
    public ResponseEntity<java.util.Map<String, Object>> calibrarPantalla(
            @PathVariable Long canchaId,
            @RequestBody java.util.Map<String, Object> calibData,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.guardarCalibracion(canchaId, calibData));
    }

    @org.springframework.web.bind.annotation.GetMapping("/calibracion/{canchaId}")
    @Operation(summary = "Obtener configuración de calibración de perspectiva y arcos de la cancha")
    public ResponseEntity<java.util.Map<String, Object>> obtenerCalibracion(
            @PathVariable Long canchaId,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.obtenerCalibracion(canchaId));
    }

    @org.springframework.web.bind.annotation.PostMapping("/tracker/{partidoId}/iniciar")
    @Operation(summary = "Iniciar bucle de detección YOLO y seguimiento de balón para un partido")
    public ResponseEntity<java.util.Map<String, Object>> iniciarTracker(
            @PathVariable Long partidoId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "1") Long camaraId,
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.iniciarTracker(partidoId, camaraId));
    }

    @org.springframework.web.bind.annotation.PostMapping("/tracker/detener")
    @Operation(summary = "Detener bucle de detección YOLO")
    public ResponseEntity<java.util.Map<String, Object>> detenerTracker(
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.detenerTracker());
    }

    @org.springframework.web.bind.annotation.GetMapping("/tracker/estado")
    @Operation(summary = "Consultar métricas de inferencia YOLO, balón y goles detectados")
    public ResponseEntity<java.util.Map<String, Object>> estadoTracker(
            org.springframework.security.core.Authentication authentication) {
        if (!esAdminOAdminSede(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (detectorClientService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(java.util.Map.of("error", "Servicio detector no configurado"));
        }
        return ResponseEntity.ok(detectorClientService.obtenerEstadoTracker());
    }

    private boolean esAdminOAdminSede(org.springframework.security.core.Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        return authentication.getAuthorities().stream().anyMatch(a ->
                "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_ADMIN_SEDE".equals(a.getAuthority()));
    }

    private DeteccionYoloRequest resolverRequestConHeader(DeteccionYoloRequest request, String apiKeyHeader) {
        if (request == null) {
            return (apiKeyHeader != null && !apiKeyHeader.isBlank())
                    ? new DeteccionYoloRequest(null, null, null, apiKeyHeader)
                    : null;
        }
        if ((request.claveApi() == null || request.claveApi().isBlank())
                && apiKeyHeader != null && !apiKeyHeader.isBlank()) {
            return new DeteccionYoloRequest(request.equipo(), request.instante(), request.confianza(), apiKeyHeader);
        }
        return request;
    }
}

