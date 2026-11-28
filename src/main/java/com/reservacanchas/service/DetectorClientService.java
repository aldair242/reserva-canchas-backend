package com.reservacanchas.service;

import java.util.Map;

public interface DetectorClientService {
    Map<String, Object> listarCamarasDetectadas();
    Map<String, Object> conectarCamara(Object source);
    Map<String, Object> obtenerEstadoCamara();
    Map<String, Object> crearTicketStream(String purpose, int ttlSeconds);
    Map<String, Object> iniciarGrabacion(Long partidoId);
    Map<String, Object> detenerGrabacion(Long partidoId);
    Map<String, Object> obtenerEstadoGrabacion(Long partidoId);
    Map<String, Object> obtenerManifiestoGrabacion(Long partidoId);
    Map<String, Object> guardarCalibracion(Long canchaId, Map<String, Object> calibData);
    Map<String, Object> obtenerCalibracion(Long canchaId);
    Map<String, Object> iniciarTracker(Long partidoId, Long camaraId);
    Map<String, Object> detenerTracker();
    Map<String, Object> obtenerEstadoTracker();
}
