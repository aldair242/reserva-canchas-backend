import os
from pydantic import BaseModel

class DetectorConfig(BaseModel):
    host: str = "127.0.0.1"  # Estrictamente localhost por defecto
    port: int = int(os.getenv("DETECTOR_PORT", "8000"))
    api_key: str = os.getenv("DETECTOR_API_KEY", "dev-detector-secret-key-32-chars-ok")
    backend_url: str = os.getenv("BACKEND_URL", "http://localhost:8080")
    reconnect_interval_sec: float = 1.5
    ticket_ttl_sec: int = 60
    recordings_dir: str = os.getenv("RECORDINGS_DIR", os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "recordings"))
    segment_duration_sec: int = int(os.getenv("SEGMENT_DURATION_SEC", "10"))

config = DetectorConfig()
