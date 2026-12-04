package com.reservacanchas.service.impl;

import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.model.CamaraCancha;
import com.reservacanchas.model.Grabacion;
import com.reservacanchas.model.ParticipantePartido;
import com.reservacanchas.model.Partido;
import com.reservacanchas.model.Reserva;
import com.reservacanchas.model.enums.EstadoGrabacion;
import com.reservacanchas.model.enums.EstadoPartido;
import com.reservacanchas.model.enums.EstadoReserva;
import com.reservacanchas.model.enums.LadoEquipo;
import com.reservacanchas.repository.CamaraCanchaRepository;
import com.reservacanchas.repository.GrabacionRepository;
import com.reservacanchas.repository.PartidoRepository;
import com.reservacanchas.repository.ReservaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class PartidoCicloVidaService {

    private static final Logger log = LoggerFactory.getLogger(PartidoCicloVidaService.class);

    private final ReservaRepository reservaRepository;
    private final PartidoRepository partidoRepository;
    private final CamaraCanchaRepository camaraCanchaRepository;
    private final GrabacionRepository grabacionRepository;
    private final Clock clock;
    private final com.reservacanchas.service.DetectorClientService detectorClientService;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired
    public PartidoCicloVidaService(ReservaRepository reservaRepository,
                                  PartidoRepository partidoRepository,
                                  CamaraCanchaRepository camaraCanchaRepository,
                                  GrabacionRepository grabacionRepository,
                                  Clock clock,
                                  @org.springframework.beans.factory.annotation.Autowired(required = false) com.reservacanchas.service.DetectorClientService detectorClientService,
                                  @org.springframework.beans.factory.annotation.Autowired(required = false) com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        this.reservaRepository = reservaRepository;
        this.partidoRepository = partidoRepository;
        this.camaraCanchaRepository = camaraCanchaRepository;
        this.grabacionRepository = grabacionRepository;
        this.clock = clock != null ? clock : Clock.system(ClockConfig.ZONA_HORARIA);
        this.detectorClientService = detectorClientService;
        this.objectMapper = objectMapper != null ? objectMapper : new com.fasterxml.jackson.databind.ObjectMapper();
    }

    public PartidoCicloVidaService(ReservaRepository reservaRepository,
                                  PartidoRepository partidoRepository,
                                  CamaraCanchaRepository camaraCanchaRepository,
                                  GrabacionRepository grabacionRepository,
                                  Clock clock) {
        this(reservaRepository, partidoRepository, camaraCanchaRepository, grabacionRepository, clock, null, null);
    }

    public PartidoCicloVidaService(ReservaRepository reservaRepository,
                                  PartidoRepository partidoRepository,
                                  CamaraCanchaRepository camaraCanchaRepository,
                                  GrabacionRepository grabacionRepository) {
        this(reservaRepository, partidoRepository, camaraCanchaRepository, grabacionRepository, Clock.system(ClockConfig.ZONA_HORARIA), null, null);
    }

    @Scheduled(fixedRateString = "${partidos.ciclo-vida.intervalo-ms:30000}")
    @Transactional
    public void procesarCicloDeVida() {
        LocalDateTime ahora = LocalDateTime.now(clock);

        List<Reserva> activas = reservaRepository.findByEstadoIn(
                List.of(EstadoReserva.PENDIENTE, EstadoReserva.CONFIRMADA));

        for (Reserva reserva : activas) {
            // 1) Si la reserva está PENDIENTE y han transcurrido más de 15 minutos:
            if (reserva.getEstado() == EstadoReserva.PENDIENTE && reserva.estaExpirada(ahora)) {
                reserva.cancelar("Expirada automáticamente por falta de pago dentro de los 15 minutos");
                reservaRepository.save(reserva);
                log.info("Reserva {} cancelada por superar el límite de 15 minutos para pago", reserva.getId());
                continue;
            }

            LocalDateTime inicio = LocalDateTime.of(reserva.getFecha(), reserva.getHoraInicio());
            LocalDateTime fin = LocalDateTime.of(reserva.getFecha(), reserva.getHoraFin());

            // A) Si el horario ya terminó:
            if (!ahora.isBefore(fin)) {
                if (reserva.getEstado() == EstadoReserva.CONFIRMADA) {
                    finalizarPartidoYReserva(reserva);
                } else if (reserva.getEstado() == EstadoReserva.PENDIENTE) {
                    reserva.marcarNoShow();
                    reservaRepository.save(reserva);
                    log.info("Reserva {} marcada como NO_SHOW por haber finalizado sin confirmarse", reserva.getId());
                }
                continue;
            }

            // B) Si el horario ya inició pero aún no termina, y la reserva está CONFIRMADA:
            if (!ahora.isBefore(inicio) && ahora.isBefore(fin) && reserva.getEstado() == EstadoReserva.CONFIRMADA) {
                iniciarPartidoYGrabacion(reserva);
            }
        }
    }

    private void iniciarPartidoYGrabacion(Reserva reserva) {
        if (reserva.getEstado() == EstadoReserva.CANCELADA) {
            log.warn("No se puede iniciar partido para una reserva cancelada: {}", reserva.getId());
            return;
        }

        Partido partido = partidoRepository.findByReservaId(reserva.getId()).orElse(null);
        if (partido == null) {
            partido = new Partido();
            partido.setReserva(reserva);
            partido.setEstado(EstadoPartido.PROGRAMADO);
            partido.setNombreEquipoA("Equipo A");
            partido.setNombreEquipoB("Equipo B");
            partido.setGolesEquipoA(0);
            partido.setGolesEquipoB(0);
            partido.generarEnlaceInvitacion();

            ParticipantePartido participanteOrg = new ParticipantePartido();
            participanteOrg.setPersona(reserva.getOrganizador());
            participanteOrg.setEquipo(LadoEquipo.A);
            participanteOrg.setAsistio(true);
            partido.agregarParticipante(participanteOrg);
            partido = partidoRepository.save(partido);
        }

        if (partido.getEstado() == EstadoPartido.PROGRAMADO) {
            partido.iniciar();
            partido = partidoRepository.save(partido);
            log.info("Partido {} iniciado automáticamente para la reserva {}", partido.getId(), reserva.getId());

            // Iniciar grabación si la cancha tiene cámara activa y no hay grabación en curso
            if (reserva.getCancha() != null) {
                CamaraCancha camara = camaraCanchaRepository
                        .findFirstByCanchaIdAndActivoTrue(reserva.getCancha().getId())
                        .orElse(null);
                if (camara != null) {
                    boolean yaGrabando = !grabacionRepository
                            .findByPartidoIdAndEstado(partido.getId(), EstadoGrabacion.GRABANDO).isEmpty();
                    if (!yaGrabando) {
                        Grabacion grabacion = camara.iniciarGrabacion(partido);

                        // Disparar grabador segmentado en el detector si está configurado
                        if (detectorClientService != null) {
                            try {
                                java.util.Map<String, Object> recResp = detectorClientService.iniciarGrabacion(partido.getId());
                                java.util.Map<String, Object> status = detectorClientService.obtenerEstadoGrabacion(partido.getId());
                                boolean isWriting = Boolean.TRUE.equals(status.get("is_writing_video"));
                                grabacion.setEscribiendoVideo(isWriting);
                                if (status.get("output_dir") != null) {
                                    grabacion.setRutaDirectorio(status.get("output_dir").toString());
                                }
                                log.info("Grabador segmentado iniciado en detector para partido {}. Escribiendo video: {}", partido.getId(), isWriting);

                                // Iniciar también tracker YOLO
                                detectorClientService.iniciarTracker(partido.getId(), camara.getId());
                                log.info("Tracker YOLO iniciado automáticamente para partido {}", partido.getId());
                            } catch (Exception e) {
                                log.warn("No se pudo iniciar la grabación/tracker en el servicio detector para partido {}: {}", partido.getId(), e.getMessage());
                            }
                        }

                        grabacionRepository.save(grabacion);
                        log.info("Grabación iniciada automáticamente para el partido {}", partido.getId());
                    }
                }
            }
        }
    }

    private void finalizarPartidoYReserva(Reserva reserva) {
        Partido partido = partidoRepository.findByReservaId(reserva.getId()).orElse(null);
        if (partido != null) {
            if (partido.getEstado() == EstadoPartido.EN_JUEGO) {
                partido.finalizar();
                partidoRepository.save(partido);
                log.info("Partido {} finalizado automáticamente al término de la reserva {}", partido.getId(), reserva.getId());
            } else if (partido.getEstado() == EstadoPartido.PROGRAMADO) {
                partido.finalizar();
                partidoRepository.save(partido);
            }

            // Finalizar grabaciones activas y detener worker de segmentos
            List<Grabacion> grabacionesActivas = grabacionRepository
                    .findByPartidoIdAndEstado(partido.getId(), EstadoGrabacion.GRABANDO);
            for (Grabacion g : grabacionesActivas) {
                g.finalizar();
                g.setEscribiendoVideo(false);

                if (detectorClientService != null) {
                    try {
                        java.util.Map<String, Object> stopResp = detectorClientService.detenerGrabacion(partido.getId());
                        Object summaryObj = stopResp.get("summary");
                        if (summaryObj instanceof java.util.Map<?, ?> summary) {
                            Object segs = summary.get("total_segments");
                            if (segs instanceof Number num) {
                                g.setCantidadSegmentos(num.intValue());
                            }
                            Object tramos = summary.get("tramos_sin_video");
                            if (tramos != null) {
                                g.setTramosSinVideo(objectMapper.writeValueAsString(tramos));
                            }
                        }
                    } catch (Exception e) {
                        log.warn("Fallo al detener grabador en detector para partido {}: {}", partido.getId(), e.getMessage());
                    }

                    try {
                        detectorClientService.detenerTracker();
                        log.info("Tracker YOLO detenido al finalizar partido {}", partido.getId());
                    } catch (Exception e) {
                        log.warn("Fallo al detener tracker en detector para partido {}: {}", partido.getId(), e.getMessage());
                    }
                }

                grabacionRepository.save(g);
                log.info("Grabación {} finalizada automáticamente con {} segmentos", g.getId(), g.getCantidadSegmentos());
            }
        }

        reserva.completar();
        reservaRepository.save(reserva);
        log.info("Reserva {} marcada como COMPLETADA automáticamente", reserva.getId());
    }

    /**
     * Corrección 7: Recuperación resiliente tras reinicio del servidor.
     * Inspecciona partidos y grabaciones activas para sincronizar el estado.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Transactional
    public void recuperarEstadoTrasReinicio() {
        LocalDateTime ahora = LocalDateTime.now(clock);
        log.info("Iniciando verificación de recuperación tras reinicio a las {}", ahora);

        List<Grabacion> grabacionesEnCurso = grabacionRepository.findByEstado(EstadoGrabacion.GRABANDO);
        for (Grabacion grabacion : grabacionesEnCurso) {
            Partido partido = grabacion.getPartido();
            if (partido == null) {
                grabacion.finalizar();
                grabacionRepository.save(grabacion);
                continue;
            }

            Reserva reserva = partido.getReserva();
            if (reserva == null) {
                continue;
            }

            LocalDateTime fin = LocalDateTime.of(reserva.getFecha(), reserva.getHoraFin());
            if (!ahora.isBefore(fin)) {
                log.warn("Recuperación: El partido {} con grabación {} culminó durante el apagado del servidor. Finalizando limpiamente.",
                        partido.getId(), grabacion.getId());
                finalizarPartidoYReserva(reserva);
            } else {
                log.info("Recuperación: El partido {} sigue en horario activo. Verificando señal con el detector...", partido.getId());
                if (detectorClientService != null) {
                    try {
                        java.util.Map<String, Object> st = detectorClientService.obtenerEstadoGrabacion(partido.getId());
                        boolean recActiva = Boolean.TRUE.equals(st.get("is_recording"));
                        if (!recActiva) {
                            log.info("Reanudando grabación segmentada para partido {} en el detector...", partido.getId());
                            detectorClientService.iniciarGrabacion(partido.getId());
                        }
                    } catch (Exception e) {
                        log.warn("No se pudo verificar estado de grabación con detector para partido {}: {}", partido.getId(), e.getMessage());
                    }
                }
            }
        }
    }
}
