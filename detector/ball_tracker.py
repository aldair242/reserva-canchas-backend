import os
import time
import logging
import threading
import requests
from typing import Optional, Dict, Any, List, Tuple
import numpy as np

from config import config
from calibrator import calibrator
from stream_hub import stream_hub

logger = logging.getLogger("ball_tracker")

class BallTracker:
    """
    Seguimiento de balón e inferencia de goles con YOLO y OpenCV.
    - Corrige perspectiva de la pantalla del celular.
    - Detecta la pelota (clase 32: sports ball) con confianza configurable.
    - Valida entrada desde fuera hacia el polígono del arco.
    - Pausa detección si la escena es inestable o la cámara se mueve.
    - Deduplica goles respetando ventana mínima de 10s.
    - Notifica al backend Spring Boot.
    """

    def __init__(self, model_name: str = "yolov8n.pt"):
        self._lock = threading.RLock()
        self._model_name = model_name
        self._model = None
        self._running: bool = False
        self._thread: Optional[threading.Thread] = None

        self._active_partido_id: Optional[int] = None
        self._camara_id: Optional[int] = None

        # Historial de trayectoria del balón [(x, y, timestamp), ...]
        self._trajectory: List[Tuple[float, float, float]] = []
        self._max_history = 15

        # Control de goles y enfriamiento (anti-duplicación de 10 segundos)
        self._cooldown_seconds: float = 10.0
        self._last_goal_time_a: float = 0.0
        self._last_goal_time_b: float = 0.0

        # Métricas de detección
        self._frames_processed: int = 0
        self._balls_detected: int = 0
        self._goals_detected_a: int = 0
        self._goals_detected_b: int = 0
        self._last_inference_ms: float = 0.0
        self._last_ball_bbox: Optional[Tuple[float, float, float, float, float, float]] = None

    def _lazy_load_model(self):
        if self._model is None:
            from ultralytics import YOLO
            logger.info(f"Cargando modelo YOLO {self._model_name}...")
            self._model = YOLO(self._model_name)
            logger.info("Modelo YOLO cargado exitosamente.")

    def start_tracking(self, partido_id: int, camara_id: int = 1) -> Dict[str, Any]:
        with self._lock:
            if self._running:
                logger.info("Seguimiento YOLO ya activo")
                return self.get_status()

            self._lazy_load_model()
            self._active_partido_id = partido_id
            self._camara_id = camara_id
            self._running = True
            self._trajectory.clear()

            self._thread = threading.Thread(target=self._tracking_loop, daemon=True)
            self._thread.start()
            logger.info(f"Iniciado seguimiento YOLO para partido {partido_id}, cámara {camara_id}")
            return self.get_status()

    def stop_tracking(self) -> Dict[str, Any]:
        with self._lock:
            self._running = False
            if self._thread and self._thread.is_alive():
                self._thread.join(timeout=2.0)
            logger.info("Seguimiento YOLO detenido.")
            return self.get_status()

    def get_status(self) -> Dict[str, Any]:
        with self._lock:
            return {
                "running": self._running,
                "partido_id": self._active_partido_id,
                "camara_id": self._camara_id,
                "frames_processed": self._frames_processed,
                "balls_detected": self._balls_detected,
                "goals_a": self._goals_detected_a,
                "goals_b": self._goals_detected_b,
                "last_inference_ms": round(self._last_inference_ms, 2),
                "is_stable": calibrator.get_calibration().get("is_stable", True)
            }

    def _tracking_loop(self):
        while self._running:
            raw_frame = stream_hub.get_latest_frame()
            if raw_frame is None:
                time.sleep(0.04)
                continue

            # 1. Comprobar estabilidad de la escena
            stable = calibrator.check_stability(raw_frame)
            if not stable:
                # Cámara o celular en movimiento: pausar detección de gol para evitar falsos positivos
                time.sleep(0.05)
                continue

            # 2. Rectificar perspectiva del área del celular
            warped = calibrator.warp_frame(raw_frame)
            if warped is None:
                time.sleep(0.04)
                continue

            # 3. Inferencia YOLO
            t0 = time.time()
            ball_pos, conf = self._detect_ball(warped)
            self._last_inference_ms = (time.time() - t0) * 1000.0
            self._frames_processed += 1

            now = time.time()
            if ball_pos is not None:
                bx, by = ball_pos
                self._balls_detected += 1
                self._process_ball_movement(bx, by, conf, now)
            else:
                # Limpiar trayectoria si se pierde el balón por varios frames
                if len(self._trajectory) > 0 and (now - self._trajectory[-1][2]) > 0.5:
                    self._trajectory.clear()

            time.sleep(0.03)

    def _detect_ball(self, warped_frame: np.ndarray) -> Tuple[Optional[Tuple[float, float]], float]:
        conf_thresh = calibrator._ball_confidence
        # Clase 32 en COCO es 'sports ball'
        results = self._model(warped_frame, classes=[32], conf=conf_thresh, verbose=False)

        best_ball = None
        best_conf = 0.0
        best_xyxy = None

        for r in results:
            boxes = r.boxes
            for box in boxes:
                conf = float(box.conf[0])
                if conf > best_conf:
                    xyxy = box.xyxy[0].cpu().numpy()
                    cx = float((xyxy[0] + xyxy[2]) / 2.0)
                    cy = float((xyxy[1] + xyxy[3]) / 2.0)
                    best_ball = (cx, cy)
                    best_conf = conf
                    best_xyxy = (float(xyxy[0]), float(xyxy[1]), float(xyxy[2]), float(xyxy[3]))

        if best_xyxy is not None:
            self._last_ball_bbox = (*best_xyxy, best_conf, time.time())

        return best_ball, best_conf

    def draw_live_overlay(self, frame: np.ndarray) -> np.ndarray:
        """Dibuja el indicador YOLO ACTIVO y el recuadro verde del balón sobre el stream en vivo."""
        if not self._running or frame is None:
            return frame

        import cv2
        h, w = frame.shape[:2]
        cv2.putText(frame, "YOLO ACTIVO", (12, 26), cv2.FONT_HERSHEY_SIMPLEX, 0.65, (0, 255, 0), 2)

        bbox = self._last_ball_bbox
        if bbox is not None and (time.time() - bbox[5]) <= 0.6:
            x1, y1, x2, y2, conf, _ = bbox
            if calibrator._matrix is not None:
                try:
                    inv_m = np.linalg.inv(calibrator._matrix)
                    pts = np.array([[[x1, y1]], [[x2, y2]]], dtype=np.float32)
                    orig_pts = cv2.perspectiveTransform(pts, inv_m)
                    ox1, oy1 = int(orig_pts[0][0][0]), int(orig_pts[0][0][1])
                    ox2, oy2 = int(orig_pts[1][0][0]), int(orig_pts[1][0][1])
                except Exception:
                    ox1, oy1 = int(x1 * w / 960.0), int(y1 * h / 540.0)
                    ox2, oy2 = int(x2 * w / 960.0), int(y2 * h / 540.0)
            else:
                ox1, oy1 = int(x1 * w / 960.0), int(y1 * h / 540.0)
                ox2, oy2 = int(x2 * w / 960.0), int(y2 * h / 540.0)

            cv2.rectangle(frame, (ox1, oy1), (ox2, oy2), (0, 255, 0), 2)
            cv2.putText(frame, f"BALON {conf:.2f}", (ox1, max(18, oy1 - 6)),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.55, (0, 255, 0), 2)

        return frame

    def _process_ball_movement(self, bx: float, by: float, conf: float, now: float):
        prev_pos = self._trajectory[-1] if len(self._trajectory) > 0 else None
        self._trajectory.append((bx, by, now))
        if len(self._trajectory) > self._max_history:
            self._trajectory.pop(0)

        if prev_pos is None:
            return

        px, py, _ = prev_pos

        # Evaluar Arco A (gol para Equipo B)
        in_a = calibrator.is_point_in_goal_a(bx, by)
        was_outside_a = not calibrator.is_point_in_goal_a(px, py)

        if in_a and was_outside_a:
            if (now - self._last_goal_time_a) >= self._cooldown_seconds:
                self._last_goal_time_a = now
                self._goals_detected_a += 1
                logger.info(f"¡GOL DETECTADO EN ARCO A! (Equipo B) Confianza: {conf:.2f}")
                self._dispatch_goal_to_backend("B", conf)

        # Evaluar Arco B (gol para Equipo A)
        in_b = calibrator.is_point_in_goal_b(bx, by)
        was_outside_b = not calibrator.is_point_in_goal_b(px, py)

        if in_b and was_outside_b:
            if (now - self._last_goal_time_b) >= self._cooldown_seconds:
                self._last_goal_time_b = now
                self._goals_detected_b += 1
                logger.info(f"¡GOL DETECTADO EN ARCO B! (Equipo A) Confianza: {conf:.2f}")
                self._dispatch_goal_to_backend("A", conf)

    def _dispatch_goal_to_backend(self, equipo: str, conf: float):
        url = f"{config.backend_url}/api/sensores/yolo/camaras/{self._camara_id or 1}/deteccion"
        payload = {
            "equipo": equipo,
            "instante": time.strftime("%Y-%m-%dT%H:%M:%S"),
            "confianza": round(conf, 3),
            "claveApi": config.api_key
        }
        headers = {
            "Content-Type": "application/json",
            "X-API-Key": config.api_key
        }
        try:
            resp = requests.post(url, json=payload, headers=headers, timeout=3.0)
            logger.info(f"Gol notificado a backend: {resp.status_code} {resp.text}")
        except Exception as e:
            logger.error(f"Fallo al notificar gol al backend: {e}")

ball_tracker = BallTracker()
stream_hub.set_overlay_fn(ball_tracker.draw_live_overlay)
