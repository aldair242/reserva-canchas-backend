import os
import cv2
import time
import json
import shutil
import logging
import threading
import subprocess
from datetime import datetime
from typing import Optional, Dict, Any, List

from config import config
from stream_hub import stream_hub

logger = logging.getLogger("segmented_recorder")

class SegmentedRecorder:
    """
    Grabador en segmentos continuos MP4 H.264 sin audio.
    Garantiza que caídas del sistema o fallas de alimentación no corrompan
    la grabación completa del partido.
    Monitorea pérdidas de señal y registra tramos sin video.
    """

    def __init__(self):
        self._lock = threading.RLock()
        self._active_partido_id: Optional[int] = None
        self._thread: Optional[threading.Thread] = None
        self._running: bool = False
        self._is_writing_video: bool = False

        self._recordings_dir = config.recordings_dir
        self._partido_dir: Optional[str] = None
        self._current_segment_idx: int = 0
        self._current_writer: Optional[cv2.VideoWriter] = None
        self._current_segment_path: Optional[str] = None
        self._segment_start_time: float = 0
        self._segment_duration_sec: int = config.segment_duration_sec

        self._segments: List[Dict[str, Any]] = []
        self._tramos_sin_video: List[Dict[str, Any]] = []
        self._gap_start_time: Optional[float] = None

        self._total_frames_written: int = 0
        self._start_epoch: float = 0
        self._fps: float = 30.0
        self._width: int = 640
        self._height: int = 480

    def start_recording(self, partido_id: int) -> Dict[str, Any]:
        with self._lock:
            if self._running and self._active_partido_id == partido_id:
                logger.info(f"Grabación para partido {partido_id} ya se encuentra en curso")
                return self.get_status(partido_id)

            if self._running:
                # Detener grabación previa si existiera
                self._stop_internal()

            self._active_partido_id = partido_id
            self._partido_dir = os.path.join(self._recordings_dir, str(partido_id))
            os.makedirs(self._partido_dir, exist_ok=True)

            self._current_segment_idx = 0
            self._segments = []
            self._tramos_sin_video = []
            self._gap_start_time = None
            self._total_frames_written = 0
            self._start_epoch = time.time()
            self._running = True
            self._is_writing_video = False

            # Parámetros desde el hub
            hub_status = stream_hub.get_status()
            self._fps = hub_status.get("fps") or 30.0
            if self._fps <= 0 or self._fps > 120:
                self._fps = 30.0
            self._width = hub_status.get("width") or 640
            self._height = hub_status.get("height") or 480

            self._thread = threading.Thread(target=self._recording_loop, daemon=True)
            self._thread.start()

            logger.info(f"Iniciada grabación segmentada para partido {partido_id} en {self._partido_dir}")
            return self.get_status(partido_id)

    def stop_recording(self, partido_id: int) -> Dict[str, Any]:
        with self._lock:
            if self._active_partido_id != partido_id or not self._running:
                logger.warning(f"No hay grabación activa para el partido {partido_id}")
                return {
                    "partido_id": partido_id,
                    "is_recording": False,
                    "is_writing_video": False,
                    "total_segments": len(self._segments),
                    "output_dir": self._partido_dir or ""
                }

            result = self._stop_internal()
            logger.info(f"Grabación detenida para partido {partido_id}. Segmentos totales: {result.get('total_segments')}")
            return result

    def get_status(self, partido_id: Optional[int] = None) -> Dict[str, Any]:
        with self._lock:
            active = self._running and (partido_id is None or self._active_partido_id == partido_id)
            return {
                "partido_id": self._active_partido_id if active else partido_id,
                "is_recording": active,
                "is_writing_video": self._is_writing_video if active else False,
                "current_segment": self._current_segment_idx if active else 0,
                "total_segments": len(self._segments),
                "total_frames_written": self._total_frames_written,
                "tramos_sin_video": list(self._tramos_sin_video),
                "output_dir": self._partido_dir or "",
                "elapsed_seconds": round(time.time() - self._start_epoch, 2) if active and self._start_epoch > 0 else 0
            }

    def _start_new_segment(self):
        self._close_current_segment()

        seg_name = f"segment_{self._current_segment_idx:04d}.mp4"
        self._current_segment_path = os.path.join(self._partido_dir, seg_name)
        self._segment_start_time = time.time()

        fourcc = cv2.VideoWriter_fourcc(*'mp4v')
        self._current_writer = cv2.VideoWriter(
            self._current_segment_path,
            fourcc,
            self._fps,
            (self._width, self._height)
        )
        logger.debug(f"Iniciando segmento {seg_name}")

    def _close_current_segment(self):
        if self._current_writer is not None:
            self._current_writer.release()
            self._current_writer = None

            if self._current_segment_path and os.path.exists(self._current_segment_path):
                now = time.time()
                dur = round(now - self._segment_start_time, 2)
                size_bytes = os.path.getsize(self._current_segment_path)

                # Optimizar / remuxear con FFmpeg a H.264 sin audio si hay contenido válido
                if size_bytes > 1024:
                    try:
                        h264_path = self._current_segment_path.replace(".mp4", "_h264.mp4")
                        cmd = [
                            "ffmpeg", "-y", "-loglevel", "error",
                            "-i", self._current_segment_path,
                            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an",
                            h264_path
                        ]
                        res = subprocess.run(cmd, capture_output=True, timeout=5)
                        if res.returncode == 0 and os.path.exists(h264_path) and os.path.getsize(h264_path) > 0:
                            os.replace(h264_path, self._current_segment_path)
                    except Exception as e:
                        logger.debug(f"Remuxing FFmpeg no aplicado (usando archivo nativo): {e}")

                seg_info = {
                    "index": self._current_segment_idx,
                    "filename": os.path.basename(self._current_segment_path),
                    "path": self._current_segment_path,
                    "start_time": self._segment_start_time,
                    "end_time": now,
                    "duration_sec": dur,
                    "size_bytes": size_bytes
                }
                self._segments.append(seg_info)
                self._current_segment_idx += 1

                self._write_manifest()

    def _write_manifest(self):
        if not self._partido_dir:
            return
        manifest_path = os.path.join(self._partido_dir, "manifest.json")
        try:
            data = {
                "partido_id": self._active_partido_id,
                "created_at": datetime.now().isoformat(),
                "fps": self._fps,
                "width": self._width,
                "height": self._height,
                "total_segments": len(self._segments),
                "segments": self._segments,
                "tramos_sin_video": self._tramos_sin_video
            }
            with open(manifest_path, "w", encoding="utf-8") as f:
                json.dump(data, f, indent=2)
        except Exception as e:
            logger.error(f"Error escribiendo manifest.json: {e}")

    def _recording_loop(self):
        frame_interval = 1.0 / self._fps
        last_frame_write_time = time.time()
        self._start_new_segment()

        while self._running:
            loop_start = time.time()

            frame = stream_hub.get_latest_frame()
            now = time.time()
            age = stream_hub.get_status().get("last_frame_age_sec")
            is_fresh = (frame is not None) and (age is not None) and (age < 1.5)

            if is_fresh:
                # Cámara transmitiendo activamente
                if not self._is_writing_video:
                    self._is_writing_video = True
                    # Cerrar tramo sin video si estaba abierto
                    if self._gap_start_time is not None:
                        gap_dur = round(now - self._gap_start_time, 2)
                        self._tramos_sin_video.append({
                            "inicio": self._gap_start_time,
                            "fin": now,
                            "duracion_sec": gap_dur,
                            "motivo": "SEÑAL_PERDIDA"
                        })
                        logger.warning(f"Señal de video restablecida. Tramo sin video: {gap_dur}s")
                        self._gap_start_time = None

                # Redimensionar si la resolución cambió
                if frame.shape[1] != self._width or frame.shape[0] != self._height:
                    frame = cv2.resize(frame, (self._width, self._height))

                # Escribir fotograma
                if self._current_writer is not None:
                    self._current_writer.write(frame)
                    self._total_frames_written += 1
                    last_frame_write_time = now

                # Verificar si el segmento actual cumplió su tiempo
                if (now - self._segment_start_time) >= self._segment_duration_sec:
                    self._start_new_segment()

            else:
                # Señal interrumpida o cámara desconectada
                if self._is_writing_video:
                    self._is_writing_video = False
                    self._gap_start_time = now
                    logger.warning("Pérdida de señal de cámara durante grabación activa. Marcando tramo sin video.")

            # Respetar FPS de captura
            elapsed = time.time() - loop_start
            sleep_time = max(0.001, frame_interval - elapsed)
            time.sleep(sleep_time)

        self._close_current_segment()
        self._write_manifest()
        self._is_writing_video = False

    def _stop_internal(self) -> Dict[str, Any]:
        self._running = False
        if self._thread and self._thread.is_alive():
            self._thread.join(timeout=3.0)

        # Cerrar tramo sin video pendiente al detener
        if self._gap_start_time is not None:
            now = time.time()
            self._tramos_sin_video.append({
                "inicio": self._gap_start_time,
                "fin": now,
                "duracion_sec": round(now - self._gap_start_time, 2),
                "motivo": "INTERRUPCION_FINALIZACION"
            })
            self._gap_start_time = None

        self._write_manifest()

        summary = {
            "partido_id": self._active_partido_id,
            "is_recording": False,
            "is_writing_video": False,
            "total_segments": len(self._segments),
            "total_frames_written": self._total_frames_written,
            "tramos_sin_video": self._tramos_sin_video,
            "output_dir": self._partido_dir or ""
        }
        self._active_partido_id = None
        return summary

recorder = SegmentedRecorder()
