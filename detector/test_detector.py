import pytest
import time
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from fastapi.testclient import TestClient

from config import config
from tokens import token_manager
from server import app
from stream_hub import StreamHub
from camera_scanner import CameraScanner

client = TestClient(app)

def test_token_manager_single_use_and_expiration():
    # 1. Crear ticket con TTL de 1 segundo
    ticket = token_manager.create_ticket(purpose="test_purpose", ttl_seconds=1)
    assert ticket is not None and len(ticket) > 20

    # 2. Consumir con propósito incorrecto -> falla
    assert token_manager.validate_and_consume(ticket, expected_purpose="wrong_purpose") is False

    # 3. Consumir con propósito correcto -> éxito
    assert token_manager.validate_and_consume(ticket, expected_purpose="test_purpose") is True

    # 4. Segundo intento (single-use) -> falla porque ya fue consumido
    assert token_manager.validate_and_consume(ticket, expected_purpose="test_purpose") is False

    # 5. Probar expiración
    ticket2 = token_manager.create_ticket(purpose="test_exp", ttl_seconds=1)
    time.sleep(1.2)
    assert token_manager.validate_and_consume(ticket2, expected_purpose="test_exp") is False

def test_security_endpoints_require_api_key():
    # Sin clave API -> 401
    resp = client.get("/cameras")
    assert resp.status_code == 401

    # Con clave API incorrecta -> 401
    resp = client.get("/cameras", headers={"X-API-Key": "clave_falsa"})
    assert resp.status_code == 401

    # Con clave API correcta -> 200
    resp = client.get("/cameras", headers={"X-API-Key": config.api_key})
    assert resp.status_code == 200
    data = resp.json()
    assert "cameras" in data
    assert isinstance(data["cameras"], list)

def test_stream_protection_requires_valid_ticket():
    # Acceso a /stream/live sin ticket -> 422 o 403
    resp = client.get("/stream/live")
    assert resp.status_code in (422, 403)

    # Acceso con ticket inventado -> 403
    resp = client.get("/stream/live?ticket=invalido_total")
    assert resp.status_code == 403
    assert "Ticket de acceso inválido" in resp.json()["detail"]

    # Generar ticket legítimo a través de la API
    auth_resp = client.post(
        "/auth/ticket",
        json={"purpose": "live_stream", "ttl_seconds": 30},
        headers={"X-API-Key": config.api_key}
    )
    assert auth_resp.status_code == 200
    ticket = auth_resp.json()["ticket"]
    assert ticket is not None

def test_camera_scanner_returns_real_results():
    # Comprobar que el escáner se ejecuta y retorna lista de cámaras
    cams = CameraScanner.scan_local_cameras(max_indices=3)
    assert isinstance(cams, list)
    for c in cams:
        assert "id" in c
        assert "width" in c
        assert "height" in c
        assert "fps" in c

def test_stream_hub_resilience_and_status():
    hub = StreamHub()
    status = hub.get_status()
    assert status["connected"] is False
    assert status["frame_count"] == 0

    # Detener hub no inicializado no debe lanzar excepción
    hub.stop()
    assert hub.get_status()["connected"] is False

def test_stream_hub_disconnection_simulation():
    # Probar que desconexiones no corrompen el hub y registran disconnect_count
    hub = StreamHub()
    # Asignar source inválido para simular cámara desconectada
    hub.select_camera(9999)
    time.sleep(0.5)
    status = hub.get_status()
    assert status["connected"] is False
    assert status["disconnect_count"] >= 1
    hub.stop()
    assert hub.get_status()["connected"] is False

def test_segmented_recorder_lifecycle_and_resilience():
    from recorder import SegmentedRecorder
    rec = SegmentedRecorder()
    rec._segment_duration_sec = 1  # 1 segundo para prueba ágil

    partido_test_id = 99999
    # Iniciar grabación
    st = rec.start_recording(partido_test_id)
    assert st["is_recording"] is True

    # Como no hay frames fluyendo de la cámara en esta prueba unitaria,
    # 'is_writing_video' debe ser estrictamente False (cumpliendo con la regla)
    assert rec.get_status(partido_test_id)["is_writing_video"] is False

    time.sleep(1.2)
    summary = rec.stop_recording(partido_test_id)
    assert summary["is_recording"] is False
    assert "tramos_sin_video" in summary
    assert "output_dir" in summary

    # Limpiar directorio de prueba
    if os.path.exists(summary["output_dir"]):
        import shutil
        shutil.rmtree(summary["output_dir"], ignore_errors=True)

def test_screen_calibrator_perspective_and_arcos():
    import numpy as np
    from calibrator import ScreenCalibrator

    calib_file = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test_calib.json")
    if os.path.exists(calib_file):
        os.remove(calib_file)

    calib = ScreenCalibrator(config_path=calib_file)

    # 1. Configurar esquinas (simulando pantalla de celular oblicua en 1280x720)
    corners = [[200, 100], [1080, 120], [1060, 650], [220, 640]]
    goal_a = [[0, 150], [150, 150], [150, 390], [0, 390]]
    goal_b = [[810, 150], [960, 150], [960, 390], [810, 390]]

    res = calib.set_calibration(screen_corners=corners, goal_a=goal_a, goal_b=goal_b, ball_confidence=0.35)
    assert res["has_screen_corners"] is True
    assert res["ball_confidence"] == 0.35

    # 2. Verificar detección de puntos en arcos (espacio 960x540)
    assert calib.is_point_in_goal_a(50, 200) is True   # Dentro de arco A
    assert calib.is_point_in_goal_a(500, 270) is False # Centro de cancha
    assert calib.is_point_in_goal_b(900, 200) is True  # Dentro de arco B
    assert calib.is_point_in_goal_b(500, 270) is False # Centro de cancha

    # 3. Comprobar estabilidad de escena
    black_frame = np.zeros((720, 1280, 3), dtype=np.uint8)
    assert calib.check_stability(black_frame) is True

    # Frame idéntico -> estable
    assert calib.check_stability(black_frame) is True

    # Frame con cambio masivo de píxeles (movimiento brusco de cámara/celular)
    white_frame = np.full((720, 1280, 3), 255, dtype=np.uint8)
    assert calib.check_stability(white_frame) is False # Inestable

    if os.path.exists(calib_file):
        os.remove(calib_file)

def test_ball_tracker_goal_logic_and_cooldown():
    from ball_tracker import BallTracker
    from calibrator import calibrator
    calibrator.set_calibration(
        goal_a=[[0, 180], [120, 180], [120, 360], [0, 360]],
        goal_b=[[840, 180], [960, 180], [960, 360], [840, 360]]
    )
    tracker = BallTracker()

    # 1. Simular trayectoria: balón fuera del arco -> dentro de arco A
    # Arco A por defecto: [0, 180] a [120, 360]
    now = time.time()
    tracker._trajectory = [
        (300.0, 250.0, now - 0.2) # Fuera (campo)
    ]

    # Forzar active partido para prueba sin disparar network real
    tracker._active_partido_id = 123
    tracker._dispatch_goal_to_backend = lambda eq, conf: None

    tracker._process_ball_movement(50.0, 250.0, 0.88, now)
    assert tracker._goals_detected_a == 1

    # 2. Prueba de Cooldown (deduplicación): si la pelota sigue en el arco 0.5s después, NO debe duplicar
    tracker._process_ball_movement(45.0, 250.0, 0.85, now + 0.5)
    assert tracker._goals_detected_a == 1  # Sigue en 1, no se duplicó

    # 3. Probar Arco B: fuera de arco B -> dentro de arco B
    tracker._trajectory = [
        (500.0, 250.0, now - 0.2) # Centro de campo
    ]
    tracker._process_ball_movement(900.0, 250.0, 0.89, now + 1.0)
    assert tracker._goals_detected_b == 1

def test_calibration_and_tracker_endpoints():
    # 1. Configurar calibración vía API
    calib_payload = {
        "screen_corners": [[100, 100], [900, 100], [900, 600], [100, 600]],
        "ball_confidence": 0.30
    }
    resp = client.post("/calibration/1", json=calib_payload, headers={"X-API-Key": config.api_key})
    assert resp.status_code == 200
    data = resp.json()
    assert data["calibration"]["has_screen_corners"] is True

    # 2. Consultar calibración
    resp_get = client.get("/calibration/1", headers={"X-API-Key": config.api_key})
    assert resp_get.status_code == 200
    assert resp_get.json()["ball_confidence"] == 0.30

    # 3. Consultar estado del tracker
    resp_tracker = client.get("/tracker/status", headers={"X-API-Key": config.api_key})
    assert resp_tracker.status_code == 200
    st = resp_tracker.json()
    assert "running" in st
    assert "frames_processed" in st
    assert "goals_a" in st
    assert "goals_b" in st
    assert "is_stable" in st

if __name__ == "__main__":
    print("Ejecutando suite de pruebas de detector...", flush=True)
    test_token_manager_single_use_and_expiration()
    print("[1/10] test_token_manager_single_use_and_expiration PASSED", flush=True)
    test_security_endpoints_require_api_key()
    print("[2/10] test_security_endpoints_require_api_key PASSED", flush=True)
    test_stream_protection_requires_valid_ticket()
    print("[3/10] test_stream_protection_requires_valid_ticket PASSED", flush=True)
    test_camera_scanner_returns_real_results()
    print("[4/10] test_camera_scanner_returns_real_results PASSED", flush=True)
    test_stream_hub_resilience_and_status()
    print("[5/10] test_stream_hub_resilience_and_status PASSED", flush=True)
    test_stream_hub_disconnection_simulation()
    print("[6/10] test_stream_hub_disconnection_simulation PASSED", flush=True)
    test_segmented_recorder_lifecycle_and_resilience()
    print("[7/10] test_segmented_recorder_lifecycle_and_resilience PASSED", flush=True)
    test_screen_calibrator_perspective_and_arcos()
    print("[8/10] test_screen_calibrator_perspective_and_arcos PASSED", flush=True)
    test_ball_tracker_goal_logic_and_cooldown()
    print("[9/10] test_ball_tracker_goal_logic_and_cooldown PASSED", flush=True)
    test_calibration_and_tracker_endpoints()
    print("[10/10] test_calibration_and_tracker_endpoints PASSED", flush=True)
    print("TODAS LAS PRUEBAS DEL DETECTOR PASARON CON EXITO (10/10).", flush=True)

