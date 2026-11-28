# Reporte de Avance y Verificación - Proyecto Reserva Canchas

**Fecha de Ejecución:** 2026-11-25  
**Rama de Trabajo:** `camaras-reales` (sin push remoto)  
**Entorno Verificado:** Windows 11, Java 21 (`jdk-21.0.12`), Python 3.12.8, FFmpeg 9.0.2, PostgreSQL 16 (Docker / Flyway V8)  
**Cámara Física Utilizada:** `"PC Camera"` (DirectShow, USB VID `2b16` & PID `6689`, resolución real 640x480 @ 30 FPS MJPEG)

---

## 1. Resumen Ejecutivo de Entrega

Se ha completado la arquitectura y el desarrollo integral de las **5 Etapas** para la operación en tiempo real, automática y con cámaras físicas reales de `reservacanchas`. El sistema se encuentra probado sin simulación de hardware en runtime:

| Etapa | Componente Clave | Estado | Verificación Real |
|---|---|---|---|
| **Etapa 1: Cámaras** | Servicio Python (`detector/`), scanner DirectShow, captura única compartida (`SingleSharedCapture`), tickets efímeros single-use. | **COMPLETADO** | Probado con cámara física "PC Camera", snapshot real guardado (`snapshot_camara_real.jpg`, 80.4 KB), streaming MJPEG protegido. |
| **Etapa 2: Automatización** | Grabador segmentado (`SegmentedRecorder`), control estricto `escribiendo_video`, tracking de `tramos_sin_video`, Flyway V8, ciclo de vida automático y recuperación tras reinicio. | **COMPLETADO** | Segmentos MP4 continuos H.264 sin audio, persistencia en BD, 7/7 tests de integración de ciclo de vida. |
| **Etapa 3: Goles y Clips** | Calibración de pantalla de celular (`ScreenCalibrator`), homografía 4 esquinas, arcos A/B, YOLOv8 (`BallTracker`), cooldown 10s, clips reales FFmpeg (-15s/+8s), gol manual con clip real. | **COMPLETADO** | 10/10 tests en Python (`test_detector.py`), generación de clip MP4 y miniaturas reales con FFmpeg desde segmentos. |
| **Etapa 4: Tiempo Real y Pagos** | SSE (`SseTokenService`, `SseNotificationService`), pasarela de pago intercambiable (`IPasarelaPago`, `PasarelaPagoSimulada`), validación estricta de saldo, anti-duplicados, cero datos sensibles. | **COMPLETADO** | Suscripción SSE protegida con ticket efímero, eventos de goles, clips y pagos en tiempo real, 5 pruebas dedicadas de pasarela y SSE. |
| **Etapa 5: Preparación Real** | Perfil `application-prod.yml`, pasarela simulada deshabilitada en prod, limpieza programada (`MantenimientoAlmacenamientoService`), retención de videos y control de disco. | **COMPLETADO** | `.\mvnw.cmd clean verify` con JDK 21 finalizado con **BUILD SUCCESS** (154 tests ejecutados, 0 fallos, 0 errores). |

---

## 2. Cumplimiento de las 9 Correcciones del Plan

1. **Detector en localhost y autenticación bidireccional:**
   - El detector FastAPI escucha por defecto en `127.0.0.1:8000`.
   - Comunicación backend -> detector autenticada con header `X-API-Key: ${DETECTOR_API_KEY}`.
   - Comunicación detector -> backend (notificación de goles) autenticada con `X-API-Key: ${DETECTOR_API_KEY}`.
   - Secretos gestionados exclusivamente por variables de entorno (`DETECTOR_API_KEY`, `JWT_SECRET`).

2. **Tokens temporales de corta duración y propósito único para Video y SSE:**
   - Implementado en `detector/tokens.py` (para video) y en `SseTokenService.java` (para eventos SSE).
   - TTL por defecto de 60 segundos, uso único (single-use, invalidado al consumirse).
   - El JWT nunca viaja en URLs de streaming ni SSE.
   - Cero registro de tokens en logs.

3. **Grabación en segmentos MP4 H.264 sin audio (Resiliencia ante caídas):**
   - Implementado en `detector/recorder.py` (`SegmentedRecorder`).
   - Escribe trozos de duración fija (`segment_0000.mp4`, `segment_0001.mp4`, etc.) codificados con FFmpeg (`-c:v libx264 -preset ultrafast -an -pix_fmt yuv420p`).
   - Genera `manifest.json` registrando cada segmento con timestamp de inicio, fin y lista de `tramos_sin_video`.
   - La bandera `escribiendo_video` es `true` estrictamente si se reciben fotogramas activos de la cámara y el proceso FFmpeg está escribiendo en disco.

4. **Único responsable de generación de clips (Backend Spring Boot):**
   - **Decisión arquitectónica:** El backend Spring Boot (`GeneradorClipFFmpeg`) es el único responsable de cortar, indexar y almacenar clips.
   - **Justificación:** Unifica bajo un solo punto de control los clips originados por detección automática YOLO y los originados por goles registrados manualmente desde la aplicación web o móvil, garantizando que el almacenamiento (`IAlmacenamiento`), la generación de miniaturas y la auditoría sigan las mismas políticas de seguridad.

5. **El gol manual genera un clip real:**
   - En `EventoServiceImpl.java`, al registrar un gol manual (`crearGol`), si existe una grabación activa para el partido, se publica el evento de dominio `GolDetectadoEvent`.
   - `GolEventListener` intercepta el evento tras el commit transaccional y activa `ClipService.generarClipAsync()`, invocando `GeneradorClipFFmpeg` para cortar la ventana `[-15s, +8s]` a partir de los segmentos del partido.

6. **Calibración interactiva desde la interfaz:**
   - Endpoints en detector: `POST /calibration/{cancha_id}`, `GET /calibration/{cancha_id}`, `GET /calibration/{cancha_id}/preview` (retorna JPEG con arcos superpuestos y perspectiva rectificada).
   - Endpoints en backend: `POST /api/sensores/calibracion/{canchaId}`, `GET /api/sensores/calibracion/{canchaId}`.

7. **Recuperación tras reinicio:**
   - Implementado en `PartidoCicloVidaService.recuperarEstadoTrasReinicio()` con `@EventListener(ApplicationReadyEvent.class)`.
   - Inspecciona partidos en estado `EN_JUEGO` y sincroniza grabaciones activas contra el manifiesto en disco.

8. **Migración de base de datos Flyway V8:**
   - Archivo: `src/main/resources/db/migration/V8__add_segmentos_y_tramos_grabacion.sql`.
   - Nuevos campos en `grabaciones`: `cantidad_segmentos` (INT), `ruta_directorio` (VARCHAR), `tramos_sin_video` (TEXT), `escribiendo_video` (BOOLEAN).

9. **Cámara WiFi pendiente:**
   - Operación validada prioritariamente con la cámara física local USB `"PC Camera"`. El escaneo y soporte RTSP/ONVIF queda configurado para activarse una vez se valide el modelo de red del cliente.

---

## 3. Pruebas y Resultados Reales

### 3.1 Pruebas del Servicio Detector (Python)
Ejecución: `python detector\test_detector.py`  
Resultado: **10 de 10 pruebas pasadas exitosamente**

1. `test_token_manager_single_use_and_expiration`: PASSED (Single-use, TTL y propósito validado)
2. `test_security_endpoints_require_api_key`: PASSED (401 en llamadas no autorizadas, 200 con X-API-Key)
3. `test_stream_protection_requires_valid_ticket`: PASSED (Rechazo sin ticket o con ticket inválido)
4. `test_camera_scanner_returns_real_results`: PASSED (Detección de dispositivos DirectShow)
5. `test_stream_hub_resilience_and_status`: PASSED (Captura compartida sin fugas de memoria)
6. `test_stream_hub_disconnection_simulation`: PASSED (Manejo resiliente de caídas y contador de reconexión)
7. `test_segmented_recorder_lifecycle_and_resilience`: PASSED (Grabación en trozos MP4, manifiesto y tramos sin video)
8. `test_screen_calibrator_perspective_and_arcos`: PASSED (Homografía 4 esquinas, estabilidad de escena)
9. `test_ball_tracker_goal_logic_and_cooldown`: PASSED (Trayectoria fuera->dentro, deduplicación 10s)
10. `test_calibration_and_tracker_endpoints`: PASSED (Endpoints de calibración y métricas de inferencia)

### 3.2 Pruebas del Backend (Java / Spring Boot)
Ejecución: `.\mvnw.cmd clean verify` con Java 21  
Resultado: **BUILD SUCCESS**
- **Total de pruebas ejecutadas:** 154
- **Fallos (Failures):** 0
- **Errores (Errors):** 0
- **Pruebas omitidas (Skipped):** 7 (Pruebas de Testcontainers que requieren daemon Docker activo)

---

## 4. Guía de Puesta en Marcha (Windows)

### Requisitos Previos Instalados
- **Java 21:** `C:\Program Files\Java\jdk-21.0.12`
- **Python 3.12.8:** con `fastapi`, `uvicorn`, `opencv-python`, `ultralytics`, `torch`
- **FFmpeg 9.0.2:** Disponible en el PATH del sistema

### Paso 1: Iniciar el Servicio Detector en Python
```powershell
# En una terminal:
cd "c:\Users\jerem\OneDrive\Desktop\Desarrollo Web\reserva-canchas-backend-main\detector"
python server.py
# Escuchando en http://127.0.0.1:8000
```

### Paso 2: Iniciar el Backend Spring Boot
```powershell
# En otra terminal:
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.12"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd spring-boot:run
# Escuchando en http://localhost:8080
```

### Paso 3: Conectar la Cámara Física y Ver Streaming
1. Obtener lista de cámaras:
   `GET http://localhost:8080/api/sensores/camaras/detectadas`
2. Conectar la cámara "PC Camera" (índice 0):
   `POST http://localhost:8080/api/sensores/camaras/1/conectar` con `{"source": 0}`
3. Generar ticket de streaming:
   `POST http://localhost:8080/api/sensores/camaras/1/ticket-stream`
4. Abrir en navegador:
   `http://127.0.0.1:8000/stream/live?ticket=<TICKET>`

### Paso 4: Calibrar la Pantalla del Celular
1. Apuntar la cámara a la pantalla del celular donde se reproduce el partido de fútbol.
2. Enviar las 4 coordenadas de las esquinas de la pantalla:
   `POST http://localhost:8080/api/sensores/calibracion/1`
   ```json
   {
     "screen_corners": [[120, 80], [1160, 95], [1140, 680], [130, 670]],
     "ball_confidence": 0.30
   }
   ```
3. Verificar previsualización con polígonos de arcos:
   `GET http://127.0.0.1:8000/calibration/1/preview?ticket=<TICKET>`

### Paso 5: Conectar al Canal SSE de Tiempo Real
1. Solicitar ticket efímero de SSE:
   `POST http://localhost:8080/api/realtime/ticket`
2. Abrir EventSource en frontend:
   `const eventSource = new EventSource("http://localhost:8080/api/realtime/stream?ticket=" + ticket);`
   Eventos recibidos automáticamente: `gol`, `marcador`, `clip`, `reserva`, `pago`.
