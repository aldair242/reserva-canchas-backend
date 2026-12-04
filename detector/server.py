import logging
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from fastapi import FastAPI, Depends, HTTPException, Security, Query, Response, Body
from fastapi.middleware.cors import CORSMiddleware
from fastapi.security.api_key import APIKeyHeader
from fastapi.responses import StreamingResponse, JSONResponse
from pydantic import BaseModel
from typing import Optional, Any, List

from config import config
from camera_scanner import CameraScanner
from stream_hub import stream_hub
from tokens import token_manager
from recorder import recorder
from calibrator import calibrator
from ball_tracker import ball_tracker

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s: %(message)s")
logger = logging.getLogger("detector_server")

app = FastAPI(
    title="ReservaCanchas - Detector & Stream Service",
    description="Servicio local de captura única compartida, streaming MJPEG y detección con YOLO",
    version="1.0.0"
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

API_KEY_HEADER = APIKeyHeader(name="X-API-Key", auto_error=False)

def verify_api_key(api_key: Optional[str] = Security(API_KEY_HEADER)):
    if not api_key or api_key != config.api_key:
        raise HTTPException(status_code=401, detail="No autorizado: X-API-Key inválida o ausente")
    return api_key

class SelectCameraRequest(BaseModel):
    source: Any  # Entero para cámara local (ej. 0) o cadena para RTSP
    backend: Optional[str] = None

class CreateTicketRequest(BaseModel):
    purpose: str = "live_stream"
    ttl_seconds: Optional[int] = 60

class CalibrationRequest(BaseModel):
    screen_corners: Optional[List[List[float]]] = None
    goal_a: Optional[List[List[float]]] = None
    goal_b: Optional[List[List[float]]] = None
    ball_confidence: Optional[float] = None

class TrackerStartRequest(BaseModel):
    partido_id: int
    camara_id: Optional[int] = 1

@app.get("/health")
def health():
    return {
        "status": "UP",
        "service": "reserva-canchas-detector",
        "camera_connected": stream_hub.get_status().get("connected", False)
    }

@app.get("/cameras", dependencies=[Depends(verify_api_key)])
def list_cameras():
    """
    Lista las cámaras físicas reales disponibles en Windows (incluyendo webcams virtuales como Iriun/DroidCam).
    Sin simulación ni videos falsos.
    Respeta la captura única compartida si StreamHub ya está conectado.
    """
    hub_status = stream_hub.get_status()
    active_index = None
    active_info = None
    if hub_status.get("connected") and isinstance(hub_status.get("source"), int):
        active_index = hub_status["source"]
        active_info = {
            "id": f"local_{active_index}",
            "type": "LOCAL",
            "index": active_index,
            "name": f"Cámara Local {active_index} (ACTIVA)",
            "backend": "DSHOW",
            "width": hub_status.get("width", 640),
            "height": hub_status.get("height", 480),
            "fps": hub_status.get("fps", 30.0),
            "connected": True
        }

    cameras = CameraScanner.scan_local_cameras(max_indices=3, active_index=active_index, active_info=active_info)
    return {
        "count": len(cameras),
        "cameras": cameras
    }

@app.post("/cameras/select", dependencies=[Depends(verify_api_key)])
def select_camera(req: SelectCameraRequest):
    """
    Selecciona la cámara activa e inicia la captura compartida.
    """
    success = stream_hub.select_camera(req.source)
    if not success:
        raise HTTPException(status_code=400, detail="No se pudo seleccionar la cámara indicada")
    return {
        "message": f"Cámara {req.source} seleccionada y en proceso de captura",
        "status": stream_hub.get_status()
    }

@app.get("/cameras/status", dependencies=[Depends(verify_api_key)])
def camera_status():
    """
    Retorna el estado de captura en vivo (conexión, FPS, cortes de señal).
    """
    return stream_hub.get_status()

@app.post("/cameras/test-rtsp", dependencies=[Depends(verify_api_key)])
def test_rtsp(url: str = Query(..., description="URL RTSP de la cámara WiFi")):
    """
    Verifica handshake real con una cámara WiFi. Solo aceptada si responde video real.
    """
    res = CameraScanner.test_rtsp_camera(url)
    if not res.get("connected"):
        raise HTTPException(status_code=400, detail=res.get("error", "Error de conexión RTSP"))
    return res

@app.post("/auth/ticket", dependencies=[Depends(verify_api_key)])
def generate_ticket(req: Optional[CreateTicketRequest] = Body(default=None)):
    """
    Genera un ticket efímero de único uso y corta duración (TTL 60s).
    Permite acceder al streaming sin enviar JWT ni claves secretas en la URL.
    """
    purpose = req.purpose if req else "live_stream"
    ttl = (req.ttl_seconds if req else None) or config.ticket_ttl_sec
    ticket = token_manager.create_ticket(purpose=purpose, ttl_seconds=ttl)
    return {
        "ticket": ticket,
        "purpose": purpose,
        "ttl_seconds": ttl
    }

# --- Grabación Segmentada Resiliente ---

@app.post("/recordings/{partido_id}/start", dependencies=[Depends(verify_api_key)])
def start_recording(partido_id: int):
    """
    Inicia la grabación segmentada en disco para el partido indicado.
    Garantiza almacenamiento continuo en trozos reproducibles MP4 H.264.
    """
    status = recorder.start_recording(partido_id)
    return {
        "message": f"Grabación iniciada para partido {partido_id}",
        "status": status
    }

@app.post("/recordings/{partido_id}/stop", dependencies=[Depends(verify_api_key)])
def stop_recording(partido_id: int):
    """
    Detiene la grabación segmentada y genera el manifiesto con los tramos sin video.
    """
    summary = recorder.stop_recording(partido_id)
    return {
        "message": f"Grabación detenida para partido {partido_id}",
        "summary": summary
    }

@app.get("/recordings/{partido_id}/status", dependencies=[Depends(verify_api_key)])
def recording_status(partido_id: int):
    """
    Retorna el estado de escritura en disco: indica 'is_writing_video' estrictamente si se escriben fotogramas.
    """
    return recorder.get_status(partido_id)

@app.get("/recordings/{partido_id}/manifest", dependencies=[Depends(verify_api_key)])
def get_manifest(partido_id: int):
    """
    Retorna el contenido del archivo manifest.json generado para el partido.
    """
    manifest_path = os.path.join(config.recordings_dir, str(partido_id), "manifest.json")
    if not os.path.exists(manifest_path):
        raise HTTPException(status_code=404, detail=f"Manifiesto no encontrado para partido {partido_id}")
    with open(manifest_path, "r", encoding="utf-8") as f:
        import json
        return json.load(f)

@app.get("/stream/live")
def live_stream(ticket: str = Query(..., description="Ticket temporal de un solo uso")):
    """
    Streaming MJPEG en tiempo real. Protegido con ticket efímero.
    """
    if not token_manager.validate_and_consume(ticket, expected_purpose="live_stream"):
        raise HTTPException(status_code=403, detail="Ticket de acceso inválido, expirado o ya consumido")

    return StreamingResponse(
        stream_hub.generate_mjpeg_stream(),
        media_type="multipart/x-mixed-replace; boundary=frame"
    )

@app.get("/preview/snapshot")
def live_snapshot(ticket: str = Query(..., description="Ticket temporal de un solo uso")):
    """
    Fotograma único JPEG en tiempo real. Protegido con ticket efímero.
    """
    if not token_manager.validate_and_consume(ticket, expected_purpose="live_stream"):
        raise HTTPException(status_code=403, detail="Ticket de acceso inválido, expirado o ya consumido")

    jpeg_bytes = stream_hub.get_latest_jpeg()
    if not jpeg_bytes:
        raise HTTPException(status_code=503, detail="No hay señal de video disponible de la cámara")

    return Response(content=jpeg_bytes, media_type="image/jpeg")

# --- Calibración y Perspectiva ---

@app.post("/calibration/{cancha_id}", dependencies=[Depends(verify_api_key)])
def set_calibration(cancha_id: int, req: CalibrationRequest):
    """
    Actualiza y persiste la calibración de perspectiva y polígonos de arcos para la cancha.
    """
    res = calibrator.set_calibration(
        screen_corners=req.screen_corners,
        goal_a=req.goal_a,
        goal_b=req.goal_b,
        ball_confidence=req.ball_confidence
    )
    return {
        "message": f"Calibración actualizada para cancha {cancha_id}",
        "calibration": res
    }

@app.get("/calibration/{cancha_id}", dependencies=[Depends(verify_api_key)])
def get_calibration(cancha_id: int):
    """
    Retorna la calibración actual de la cancha.
    """
    return calibrator.get_calibration()

@app.get("/calibration/{cancha_id}/preview")
def calibration_preview(cancha_id: int, ticket: str = Query(..., description="Ticket temporal de un solo uso")):
    """
    Retorna un fotograma JPEG con la vista rectificada y los polígonos de arcos dibujados para calibrar desde la UI.
    """
    if not token_manager.validate_and_consume(ticket, expected_purpose="live_stream"):
        raise HTTPException(status_code=403, detail="Ticket de acceso inválido, expirado o ya consumido")

    raw_frame = stream_hub.get_latest_frame()
    if raw_frame is None:
        raise HTTPException(status_code=503, detail="No hay señal de video disponible de la cámara")

    import cv2
    overlay = calibrator.draw_debug_overlay(raw_frame)
    ret, jpeg = cv2.imencode('.jpg', overlay, [int(cv2.IMWRITE_JPEG_QUALITY), 80])
    if not ret:
        raise HTTPException(status_code=500, detail="Error codificando imagen de previsualización")

    return Response(content=jpeg.tobytes(), media_type="image/jpeg")

# --- Inferencia YOLO y Detección de Goles ---

@app.post("/tracker/start", dependencies=[Depends(verify_api_key)])
def start_tracker(req: TrackerStartRequest):
    """
    Inicia el bucle de inferencia YOLOv8 en segundo plano sobre la captura compartida.
    """
    status = ball_tracker.start_tracking(partido_id=req.partido_id, camara_id=req.camara_id or 1)
    return {
        "message": f"Tracker YOLO iniciado para partido {req.partido_id}",
        "status": status
    }

@app.post("/tracker/stop", dependencies=[Depends(verify_api_key)])
def stop_tracker():
    """
    Detiene la inferencia YOLOv8.
    """
    status = ball_tracker.stop_tracking()
    return {
        "message": "Tracker YOLO detenido",
        "status": status
    }

@app.get("/tracker/status", dependencies=[Depends(verify_api_key)])
def tracker_status():
    """
    Retorna estadísticas de inferencia, balón y goles detectados.
    """
    return ball_tracker.get_status()

if __name__ == "__main__":
    import uvicorn
    # Estrictamente localhost (127.0.0.1)
    uvicorn.run(app, host=config.host, port=config.port, log_level="info")
