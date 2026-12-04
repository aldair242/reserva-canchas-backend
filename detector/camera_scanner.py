import cv2
import logging
from typing import List, Dict, Any, Optional

logger = logging.getLogger("camera_scanner")

class CameraScanner:
    """
    Escáner real de dispositivos de video en Windows.
    Detecta cámaras DirectShow (webcam/laptop) y valida URLs de red (RTSP/ONVIF).
    Sin simulación de cámaras ni videos ficticios.
    """

    @staticmethod
    def scan_local_cameras(max_indices: int = 3, active_index: Optional[int] = None, active_info: Optional[Dict[str, Any]] = None) -> List[Dict[str, Any]]:
        found_cameras = []
        consecutive_misses = 0
        for index in range(max_indices):
            if active_index is not None and index == active_index and active_info is not None:
                found_cameras.append(active_info)
                consecutive_misses = 0
                continue

            info = CameraScanner._probe_index(index)
            if info:
                found_cameras.append(info)
                consecutive_misses = 0
            else:
                consecutive_misses += 1
                if consecutive_misses >= 2:
                    break
        return found_cameras

    @staticmethod
    def _probe_index(index: int) -> Optional[Dict[str, Any]]:
        # Probar DirectShow primero y hacer fallback a MSMF (útil para Iriun Webcam / DroidCam en Windows)
        for backend_name, backend_flag in [("DSHOW", cv2.CAP_DSHOW), ("MSMF", cv2.CAP_MSMF)]:
            cap = cv2.VideoCapture(index, backend_flag)
            if not cap.isOpened():
                cap.release()
                continue

            ret, frame = cap.read()
            if not ret or frame is None:
                cap.release()
                continue

            width = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
            height = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
            fps = float(cap.get(cv2.CAP_PROP_FPS))
            if fps <= 0 or fps > 120:
                fps = 30.0  # Fallback si el driver no reporta FPS fijo

            cap.release()

            return {
                "id": f"local_{index}",
                "type": "LOCAL",
                "index": index,
                "name": f"Cámara Local {index} ({backend_name})",
                "backend": backend_name,
                "width": width,
                "height": height,
                "fps": fps,
                "connected": True
            }
        return None

    @staticmethod
    def test_rtsp_camera(rtsp_url: str, timeout_sec: int = 3) -> Dict[str, Any]:
        """
        Prueba una cámara WiFi por RTSP. Solo se acepta tras handshake exitoso real.
        """
        if not rtsp_url or not (rtsp_url.startswith("rtsp://") or rtsp_url.startswith("http://")):
            return {"connected": False, "error": "URL no válida. Debe iniciar con rtsp:// o http://"}

        cap = cv2.VideoCapture(rtsp_url)
        if not cap.isOpened():
            cap.release()
            return {"connected": False, "error": "No se pudo conectar al flujo RTSP/HTTP"}

        ret, frame = cap.read()
        if not ret or frame is None:
            cap.release()
            return {"connected": False, "error": "Flujo abierto pero no se recibieron fotogramas"}

        width = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        height = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        fps = float(cap.get(cv2.CAP_PROP_FPS))
        cap.release()

        return {
            "id": "wifi_rtsp",
            "type": "NETWORK",
            "url": rtsp_url,
            "name": "Cámara WiFi RTSP",
            "width": width,
            "height": height,
            "fps": fps if fps > 0 else 25.0,
            "connected": True
        }
