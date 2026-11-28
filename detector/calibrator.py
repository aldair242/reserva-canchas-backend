import os
import cv2
import json
import logging
import numpy as np
from typing import Optional, Dict, Any, List, Tuple

logger = logging.getLogger("calibrator")

class ScreenCalibrator:
    """
    Calibración de perspectiva para el Caso Demo (celular frente a webcam).
    - Rectifica el área de la pantalla del celular vía transformación homográfica.
    - Define las zonas de Arco A (izq) y Arco B (der) en el espacio corregido.
    - Detecta sacudidas o movimiento brusco de la cámara o celular para pausar detección.
    """

    def __init__(self, config_path: Optional[str] = None):
        self._config_path = config_path or os.path.join(os.path.dirname(os.path.abspath(__file__)), "calibration.json")
        self._target_width = 960
        self._target_height = 540

        # Puntos de las 4 esquinas de la pantalla en la imagen de la cámara:
        # [Top-Left, Top-Right, Bottom-Right, Bottom-Left]
        self._screen_corners: Optional[List[List[float]]] = None
        self._matrix: Optional[np.ndarray] = None

        # Polígonos de arcos en el espacio rectificado (960x540)
        # Por defecto: arco izquierdo y arco derecho
        self._goal_a_polygon: List[List[float]] = [
            [0, 180], [120, 180], [120, 360], [0, 360]
        ]
        self._goal_b_polygon: List[List[float]] = [
            [840, 180], [960, 180], [960, 360], [840, 360]
        ]

        # Umbral de confianza YOLO para el balón
        self._ball_confidence: float = 0.50

        # Detección de estabilidad de escena
        self._last_gray_frame: Optional[np.ndarray] = None
        self._motion_threshold: float = 25.0
        self._is_stable: bool = True
        self._instability_counter: int = 0

        self.load()

    def set_calibration(self,
                        screen_corners: Optional[List[List[float]]] = None,
                        goal_a: Optional[List[List[float]]] = None,
                        goal_b: Optional[List[List[float]]] = None,
                        ball_confidence: Optional[float] = None) -> Dict[str, Any]:
        if screen_corners is not None and len(screen_corners) == 4:
            self._screen_corners = screen_corners
            self._compute_matrix()

        if goal_a is not None and len(goal_a) >= 3:
            self._goal_a_polygon = goal_a

        if goal_b is not None and len(goal_b) >= 3:
            self._goal_b_polygon = goal_b

        if ball_confidence is not None and 0.05 <= ball_confidence <= 0.95:
            self._ball_confidence = float(ball_confidence)

        self.save()
        return self.get_calibration()

    def _compute_matrix(self):
        if self._screen_corners is not None and len(self._screen_corners) == 4:
            src = np.array(self._screen_corners, dtype=np.float32)
            dst = np.array([
                [0, 0],
                [self._target_width - 1, 0],
                [self._target_width - 1, self._target_height - 1],
                [0, self._target_height - 1]
            ], dtype=np.float32)
            self._matrix = cv2.getPerspectiveTransform(src, dst)
        else:
            self._matrix = None

    def warp_frame(self, frame: np.ndarray) -> np.ndarray:
        """Aplica la transformación de perspectiva para obtener la vista rectificada del celular."""
        if self._matrix is None or frame is None:
            return cv2.resize(frame, (self._target_width, self._target_height)) if frame is not None else None
        return cv2.warpPerspective(frame, self._matrix, (self._target_width, self._target_height))

    def check_stability(self, frame: np.ndarray) -> bool:
        """
        Calcula la diferencia estructural entre fotogramas consecutivos.
        Si la cámara o el celular se mueven bruscamente, marca inestabilidad y pausa detección.
        """
        if frame is None:
            return False

        small = cv2.resize(frame, (160, 90))
        gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY)
        gray = cv2.GaussianBlur(gray, (7, 7), 0)

        if self._last_gray_frame is None:
            self._last_gray_frame = gray
            self._is_stable = True
            return True

        diff = cv2.absdiff(self._last_gray_frame, gray)
        mean_diff = float(np.mean(diff))
        self._last_gray_frame = gray

        if mean_diff > self._motion_threshold:
            # Movimiento o cambio drástico de escena
            self._instability_counter = 5  # Pausar durante ~5 fotogramas
            self._is_stable = False
        elif self._instability_counter > 0:
            self._instability_counter -= 1
            self._is_stable = False
        else:
            self._is_stable = True

        return self._is_stable

    def is_point_in_goal_a(self, x: float, y: float) -> bool:
        poly = np.array(self._goal_a_polygon, dtype=np.int32)
        return cv2.pointPolygonTest(poly, (float(x), float(y)), False) >= 0

    def is_point_in_goal_b(self, x: float, y: float) -> bool:
        poly = np.array(self._goal_b_polygon, dtype=np.int32)
        return cv2.pointPolygonTest(poly, (float(x), float(y)), False) >= 0

    def draw_debug_overlay(self, frame: np.ndarray) -> np.ndarray:
        """Dibuja las marcas de calibración y arcos para la previsualización en UI."""
        if frame is None:
            return None
        vis = frame.copy()

        # Dibujar polígono de pantalla si está calibrado
        if self._screen_corners is not None and len(self._screen_corners) == 4:
            pts = np.array(self._screen_corners, dtype=np.int32).reshape((-1, 1, 2))
            cv2.polylines(vis, [pts], isClosed=True, color=(0, 255, 255), thickness=2)
            for i, p in enumerate(self._screen_corners):
                cv2.circle(vis, (int(p[0]), int(p[1])), 6, (0, 0, 255), -1)
                cv2.putText(vis, f"P{i+1}", (int(p[0]) + 8, int(p[1]) - 8),
                            cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 255, 255), 1)

        # Generar vista rectificada con arcos superpuestos
        warped = self.warp_frame(frame)
        if warped is not None:
            poly_a = np.array(self._goal_a_polygon, dtype=np.int32).reshape((-1, 1, 2))
            poly_b = np.array(self._goal_b_polygon, dtype=np.int32).reshape((-1, 1, 2))
            cv2.polylines(warped, [poly_a], isClosed=True, color=(255, 0, 0), thickness=2)
            cv2.polylines(warped, [poly_b], isClosed=True, color=(0, 0, 255), thickness=2)
            cv2.putText(warped, "ARCO A", (int(self._goal_a_polygon[0][0]) + 10, int(self._goal_a_polygon[0][1]) + 30),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.6, (255, 0, 0), 2)
            cv2.putText(warped, "ARCO B", (int(self._goal_b_polygon[0][0]) - 80, int(self._goal_b_polygon[0][1]) + 30),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 0, 255), 2)
            return warped

        return vis

    def get_calibration(self) -> Dict[str, Any]:
        return {
            "has_screen_corners": self._screen_corners is not None,
            "screen_corners": self._screen_corners,
            "target_resolution": {"width": self._target_width, "height": self._target_height},
            "goal_a": self._goal_a_polygon,
            "goal_b": self._goal_b_polygon,
            "ball_confidence": self._ball_confidence,
            "is_stable": self._is_stable
        }

    def save(self):
        try:
            data = self.get_calibration()
            with open(self._config_path, "w", encoding="utf-8") as f:
                json.dump(data, f, indent=2)
        except Exception as e:
            logger.error(f"Error guardando calibración: {e}")

    def load(self):
        if os.path.exists(self._config_path):
            try:
                with open(self._config_path, "r", encoding="utf-8") as f:
                    data = json.load(f)
                    self._screen_corners = data.get("screen_corners")
                    if self._screen_corners:
                        self._compute_matrix()
                    if data.get("goal_a"):
                        self._goal_a_polygon = data["goal_a"]
                    if data.get("goal_b"):
                        self._goal_b_polygon = data["goal_b"]
                    if data.get("ball_confidence"):
                        self._ball_confidence = float(data["ball_confidence"])
            except Exception as e:
                logger.error(f"Error cargando calibración: {e}")

calibrator = ScreenCalibrator()
