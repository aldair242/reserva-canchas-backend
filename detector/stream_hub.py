import cv2
import time
import threading
import logging
from typing import Optional, Dict, Any, Generator

logger = logging.getLogger("stream_hub")

class StreamHub:
    """
    Gestor de Captura Única Compartida (Single Shared Capture).
    Garantiza que una sola lectura de hardware alimente simultáneamente:
    1) La vista en vivo (MJPEG)
    2) La grabación en disco (VideoWriter)
    3) La inferencia y seguimiento (YOLO)
    
    Incluye monitoreo de salud, detección de caídas y reconexión automática.
    """
    def __init__(self):
        self._source: Optional[Any] = None
        self._backend: Optional[int] = None
        self._cap: Optional[cv2.VideoCapture] = None
        self._thread: Optional[threading.Thread] = None
        self._running: bool = False
        self._lock = threading.Lock()

        # Estado del flujo
        self._latest_raw_frame = None
        self._latest_jpeg_bytes: Optional[bytes] = None
        self._is_connected: bool = False
        self._last_frame_time: float = 0
        self._frame_count: int = 0
        self._disconnect_count: int = 0
        self._width: int = 0
        self._height: int = 0
        self._fps: float = 0.0
        self._overlay_fn = None

    def set_overlay_fn(self, fn):
        self._overlay_fn = fn

    def select_camera(self, source: Any) -> bool:
        """
        Selecciona y abre una cámara por índice (ej. 0, '0', 'local_0') o URL (ej. 'rtsp://...', 'http://...').
        """
        with self._lock:
            self._stop_unlocked()
            if isinstance(source, str):
                s = source.strip()
                if s.isdigit():
                    source = int(s)
                elif s.startswith("local_") and s[6:].isdigit():
                    source = int(s[6:])
            self._source = source
            if isinstance(source, int):
                self._backend = cv2.CAP_DSHOW
            else:
                self._backend = None
            self._running = True
            self._thread = threading.Thread(target=self._capture_loop, daemon=True)
            self._thread.start()
            return True

    def stop(self):
        with self._lock:
            self._stop_unlocked()

    def _stop_unlocked(self):
        self._running = False
        if self._cap and self._cap.isOpened():
            self._cap.release()
        self._cap = None
        self._is_connected = False
        self._latest_raw_frame = None
        self._latest_jpeg_bytes = None

    def _open_capture(self) -> bool:
        if self._source is None:
            return False
        cap = None
        if isinstance(self._source, int):
            for flag in (cv2.CAP_DSHOW, cv2.CAP_MSMF, cv2.CAP_ANY):
                c = cv2.VideoCapture(self._source, flag)
                if c.isOpened():
                    cap = c
                    break
                c.release()
        else:
            for flag in (cv2.CAP_FFMPEG, cv2.CAP_ANY):
                c = cv2.VideoCapture(self._source, flag)
                if c.isOpened():
                    cap = c
                    break
                c.release()

        if cap is not None and cap.isOpened():
            self._width = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
            self._height = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
            fps = float(cap.get(cv2.CAP_PROP_FPS))
            self._fps = fps if fps > 0 else 30.0
            self._cap = cap
            self._is_connected = True
            logger.info(f"Cámara {self._source} conectada exitosamente ({self._width}x{self._height} @ {self._fps:.1f} FPS)")
            return True
        else:
            if cap is not None:
                cap.release()
            self._cap = None
            self._is_connected = False
            return False

    def _capture_loop(self):
        while self._running:
            if not self._is_connected or self._cap is None or not self._cap.isOpened():
                logger.warning(f"Intentando conectar con cámara {self._source}...")
                if not self._open_capture():
                    self._disconnect_count += 1
                    time.sleep(1.5)  # Reintento cada 1.5s
                    continue

            ret, frame = self._cap.read()
            if not ret or frame is None:
                logger.warning(f"Fallo de lectura en cámara {self._source}. Marcando desconectada.")
                self._is_connected = False
                self._disconnect_count += 1
                if self._cap:
                    self._cap.release()
                    self._cap = None
                time.sleep(1.0)
                continue

            # Éxito en captura: codificar JPEG una sola vez para streaming (con overlay visual si existe)
            now = time.time()
            display_frame = frame
            if self._overlay_fn is not None:
                try:
                    display_frame = self._overlay_fn(frame.copy())
                except Exception:
                    display_frame = frame
            ret_jpg, jpeg_buf = cv2.imencode(".jpg", display_frame, [cv2.IMWRITE_JPEG_QUALITY, 80])
            jpeg_bytes = jpeg_buf.tobytes() if ret_jpg else None

            with self._lock:
                self._latest_raw_frame = frame
                self._latest_jpeg_bytes = jpeg_bytes
                self._last_frame_time = now
                self._frame_count += 1

            # Control de tasa para evitar saturación de CPU si la cámara no limita
            sleep_time = max(0.005, (1.0 / max(10.0, self._fps)) * 0.5)
            time.sleep(sleep_time)

    def get_latest_frame(self):
        """Retorna el fotograma BGR crudo (para YOLO y VideoWriter)."""
        with self._lock:
            if self._latest_raw_frame is not None:
                return self._latest_raw_frame.copy()
            return None

    def get_latest_jpeg(self) -> Optional[bytes]:
        """Retorna el fotograma JPEG pre-codificado."""
        with self._lock:
            return self._latest_jpeg_bytes

    def get_status(self) -> Dict[str, Any]:
        with self._lock:
            return {
                "source": self._source,
                "connected": self._is_connected,
                "width": self._width,
                "height": self._height,
                "fps": self._fps,
                "frame_count": self._frame_count,
                "disconnect_count": self._disconnect_count,
                "last_frame_age_sec": round(time.time() - self._last_frame_time, 2) if self._last_frame_time > 0 else None
            }

    def generate_mjpeg_stream(self) -> Generator[bytes, None, None]:
        """
        Generador HTTP multipart para streaming continuo MJPEG.
        """
        last_yielded_time = 0
        while self._running:
            frame_bytes = self.get_latest_jpeg()
            if frame_bytes is not None:
                yield (b"--frame\r\n"
                       b"Content-Type: image/jpeg\r\n\r\n" + frame_bytes + b"\r\n")
            time.sleep(0.04)  # ~25 FPS máximo para el stream web

stream_hub = StreamHub()
