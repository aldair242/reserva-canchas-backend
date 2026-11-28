package com.reservacanchas.service.impl;

import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.dto.partido.AtribuirRequest;
import com.reservacanchas.dto.partido.EventoRequest;
import com.reservacanchas.dto.partido.EventoResponse;
import com.reservacanchas.exception.OperacionNoPermitidaException;
import com.reservacanchas.exception.ResourceNotFoundException;
import com.reservacanchas.mapper.EventoMapper;
import com.reservacanchas.model.EventoPartido;
import com.reservacanchas.model.Gol;
import com.reservacanchas.model.GolEnContra;
import com.reservacanchas.model.Jugador;
import com.reservacanchas.model.ParticipantePartido;
import com.reservacanchas.model.Partido;
import com.reservacanchas.model.TarjetaAmarilla;
import com.reservacanchas.model.TarjetaRoja;
import com.reservacanchas.model.Usuario;
import com.reservacanchas.model.enums.EstadoEvento;
import com.reservacanchas.model.enums.EstadoPartido;
import com.reservacanchas.model.enums.OrigenEvento;
import com.reservacanchas.repository.EventoPartidoRepository;
import com.reservacanchas.repository.ParticipantePartidoRepository;
import com.reservacanchas.repository.PartidoRepository;
import com.reservacanchas.service.EventoService;
import com.reservacanchas.service.SecurityService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class EventoServiceImpl implements EventoService {

    private static final String RESOURCE_EVENTO = "Evento";

    private final EventoPartidoRepository eventoRepository;
    private final PartidoRepository partidoRepository;
    private final EventoMapper eventoMapper;
    private final SecurityService securityService;
    private final Clock clock;
    private final com.reservacanchas.repository.GrabacionRepository grabacionRepository;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final com.reservacanchas.service.sse.SseNotificationService sseNotificationService;

    @Value("${partidos.atribucion.horas-limite:48}")
    private int horasLimiteAtribucion;

    @org.springframework.beans.factory.annotation.Autowired
    public EventoServiceImpl(EventoPartidoRepository eventoRepository,
                             PartidoRepository partidoRepository,
                             EventoMapper eventoMapper,
                             SecurityService securityService,
                             Clock clock,
                             @org.springframework.beans.factory.annotation.Autowired(required = false) com.reservacanchas.repository.GrabacionRepository grabacionRepository,
                             @org.springframework.beans.factory.annotation.Autowired(required = false) org.springframework.context.ApplicationEventPublisher eventPublisher,
                             @org.springframework.beans.factory.annotation.Autowired(required = false) com.reservacanchas.service.sse.SseNotificationService sseNotificationService) {
        this.eventoRepository = eventoRepository;
        this.partidoRepository = partidoRepository;
        this.eventoMapper = eventoMapper;
        this.securityService = securityService;
        this.clock = clock != null ? clock : Clock.system(ClockConfig.ZONA_HORARIA);
        this.grabacionRepository = grabacionRepository;
        this.eventPublisher = eventPublisher;
        this.sseNotificationService = sseNotificationService;
    }

    public EventoServiceImpl(EventoPartidoRepository eventoRepository,
                             PartidoRepository partidoRepository,
                             EventoMapper eventoMapper,
                             SecurityService securityService,
                             Clock clock,
                             com.reservacanchas.repository.GrabacionRepository grabacionRepository,
                             org.springframework.context.ApplicationEventPublisher eventPublisher) {
        this(eventoRepository, partidoRepository, eventoMapper, securityService, clock, grabacionRepository, eventPublisher, null);
    }

    public EventoServiceImpl(EventoPartidoRepository eventoRepository,
                             PartidoRepository partidoRepository,
                             EventoMapper eventoMapper,
                             SecurityService securityService,
                             Clock clock) {
        this(eventoRepository, partidoRepository, eventoMapper, securityService, clock, null, null);
    }

    public EventoServiceImpl(EventoPartidoRepository eventoRepository,
                             PartidoRepository partidoRepository,
                             EventoMapper eventoMapper,
                             SecurityService securityService) {
        this(eventoRepository, partidoRepository, eventoMapper, securityService, Clock.system(ClockConfig.ZONA_HORARIA), null, null);
    }

    public EventoServiceImpl(EventoPartidoRepository eventoRepository,
                             PartidoRepository partidoRepository,
                             ParticipantePartidoRepository participanteRepository,
                             EventoMapper eventoMapper,
                             SecurityService securityService) {
        this(eventoRepository, partidoRepository, eventoMapper, securityService, Clock.system(ClockConfig.ZONA_HORARIA), null, null);
    }

    @Override
    @Transactional
    public EventoResponse registrarEvento(Long partidoId, EventoRequest request,
                                          Authentication authentication) {
        Partido partido = partidoRepository.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido", partidoId));

        validarAutorizacionRegistrarEvento(partido, authentication);

        if (partido.getEstado() != EstadoPartido.EN_JUEGO
                && partido.getEstado() != EstadoPartido.PROGRAMADO) {
            throw new OperacionNoPermitidaException(
                    "No se pueden registrar eventos en un partido en estado " + partido.getEstado());
        }

        LocalDateTime instante = request.instante() != null
                ? request.instante() : LocalDateTime.now(clock);
        int minuto = request.minuto() != null ? request.minuto() : 0;

        EventoPartido evento = switch (request.tipo()) {
            case GOL -> crearGol(partido, request, instante, minuto, authentication);
            case GOL_EN_CONTRA -> crearGolEnContra(partido, request, instante, minuto);
            case TARJETA_AMARILLA -> crearTarjetaAmarilla(partido, request, instante, minuto);
            case TARJETA_ROJA -> crearTarjetaRoja(partido, request, instante, minuto);
        };

        partido.registrarEvento(evento);
        EventoPartido guardado = eventoRepository.save(evento);
        partido.recalcularMarcador();
        partidoRepository.save(partido);

        // Corrección 5: Disparar generación de clip real para gol manual si hay grabación en curso
        if (guardado instanceof Gol gol && grabacionRepository != null && eventPublisher != null) {
            java.util.List<com.reservacanchas.model.Grabacion> grabaciones = grabacionRepository
                    .findByPartidoIdAndEstado(partido.getId(), com.reservacanchas.model.enums.EstadoGrabacion.GRABANDO);
            if (!grabaciones.isEmpty()) {
                com.reservacanchas.model.Grabacion grabacion = grabaciones.get(0);
                eventPublisher.publishEvent(new com.reservacanchas.event.GolDetectadoEvent(grabacion, gol, instante, 15, 8));
            }
        }

        if (sseNotificationService != null) {
            if (guardado instanceof Gol gol) {
                sseNotificationService.notificarGol(partido.getId(), gol.getEquipo() != null ? gol.getEquipo().name() : "A", java.util.Map.of("golId", guardado.getId()));
            }
            sseNotificationService.notificarMarcador(partido.getId(), partido.getGolesEquipoA(), partido.getGolesEquipoB());
        }

        return eventoMapper.toResponse(guardado);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventoResponse> listarPorPartido(Long partidoId) {
        if (!partidoRepository.existsById(partidoId)) {
            throw new ResourceNotFoundException("Partido", partidoId);
        }
        return eventoRepository.findByPartidoId(partidoId).stream()
                .map(eventoMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public EventoResponse atribuir(Long eventoId, AtribuirRequest request,
                                   Authentication authentication) {
        Jugador jugador = obtenerJugadorAutenticado(authentication);
        EventoPartido evento = eventoRepository.findById(eventoId)
                .orElseThrow(() -> new ResourceNotFoundException(RESOURCE_EVENTO, eventoId));

        if (!(evento instanceof Gol gol)) {
            throw new OperacionNoPermitidaException("Solo los goles pueden ser atribuidos");
        }
        if (gol.getEstado() != EstadoEvento.PENDIENTE_ATRIBUCION) {
            throw new OperacionNoPermitidaException(
                    "El evento no esta en estado de pendiente de atribucion");
        }
        if (gol.estaVencido()) {
            throw new OperacionNoPermitidaException(
                    "El plazo de atribucion ha vencido");
        }

        // El atribuidor debe ser participante del partido
        validarParticipanteJugador(gol.getPartido(), jugador);

        ParticipantePartido anotador = null;
        ParticipantePartido asistente = null;
        if (request.anotadorId() != null) {
            anotador = obtenerParticipanteDelPartido(gol.getPartido(), request.anotadorId());
        }
        if (request.asistenteId() != null) {
            asistente = obtenerParticipanteDelPartido(gol.getPartido(), request.asistenteId());
        }

        gol.atribuir(anotador, asistente);
        gol.setAtribuidor(jugador);
        EventoPartido guardado = eventoRepository.save(gol);
        return eventoMapper.toResponse(guardado);
    }

    @Override
    @Transactional
    public EventoResponse confirmar(Long eventoId, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            throw new org.springframework.security.access.AccessDeniedException("Debe estar autenticado para confirmar eventos");
        }

        EventoPartido evento = eventoRepository.findById(eventoId)
                .orElseThrow(() -> new ResourceNotFoundException(RESOURCE_EVENTO, eventoId));

        if (evento.getEstado() != EstadoEvento.PENDIENTE_ATRIBUCION) {
            throw new OperacionNoPermitidaException(
                    "El evento no esta en estado de pendiente de atribucion");
        }
        if (evento.getAtribuidor() == null) {
            throw new OperacionNoPermitidaException(
                    "El evento debe ser atribuido antes de confirmarse");
        }

        Usuario usuario = securityService.getUsuarioActual(authentication);
        boolean esAdmin = securityService.esAdministrador(authentication);
        boolean esAdminSede = false;
        if (evento.getPartido().getReserva() != null && evento.getPartido().getReserva().getCancha() != null
                && evento.getPartido().getReserva().getCancha().getSede() != null
                && securityService.esAdministradorSede(authentication)) {
            try {
                securityService.verificarGestionSede(evento.getPartido().getReserva().getCancha().getSede(), authentication);
                esAdminSede = true;
            } catch (Exception ignored) {}
        }

        Jugador jugador = null;
        if (usuario instanceof Jugador j) {
            jugador = j;
        }

        if (!esAdmin && !esAdminSede) {
            if (jugador == null) {
                throw new org.springframework.security.access.AccessDeniedException("No tiene permisos para confirmar este evento");
            }
            long jugadoresRegistrados = evento.getPartido().getParticipantes().stream()
                    .filter(p -> org.hibernate.Hibernate.unproxy(p.getPersona()) instanceof Jugador)
                    .count();
            if (jugadoresRegistrados > 1 && evento.getAtribuidor().getId().equals(jugador.getId())) {
                throw new OperacionNoPermitidaException(
                        "El confirmador debe ser distinto del atribuidor");
            }
            validarParticipanteJugador(evento.getPartido(), jugador);
        }

        evento.confirmar(jugador != null ? jugador : (evento.getAtribuidor() instanceof Jugador j ? j : null));
        EventoPartido guardado = eventoRepository.save(evento);

        evento.getPartido().recalcularMarcador();
        partidoRepository.save(evento.getPartido());
        return eventoMapper.toResponse(guardado);
    }

    @Override
    @Transactional
    public EventoResponse descartar(Long eventoId, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            throw new org.springframework.security.access.AccessDeniedException("Debe estar autenticado para descartar eventos");
        }

        EventoPartido evento = eventoRepository.findById(eventoId)
                .orElseThrow(() -> new ResourceNotFoundException(RESOURCE_EVENTO, eventoId));

        boolean esAdmin = securityService.esAdministrador(authentication);
        boolean esAdminSede = false;
        if (evento.getPartido().getReserva() != null && evento.getPartido().getReserva().getCancha() != null
                && evento.getPartido().getReserva().getCancha().getSede() != null
                && securityService.esAdministradorSede(authentication)) {
            try {
                securityService.verificarGestionSede(evento.getPartido().getReserva().getCancha().getSede(), authentication);
                esAdminSede = true;
            } catch (Exception ignored) {}
        }

        if (!esAdmin && !esAdminSede) {
            Jugador jugador = obtenerJugadorAutenticado(authentication);
            validarParticipanteJugador(evento.getPartido(), jugador);
        }

        evento.descartar();
        EventoPartido guardado = eventoRepository.save(evento);

        evento.getPartido().recalcularMarcador();
        partidoRepository.save(evento.getPartido());
        return eventoMapper.toResponse(guardado);
    }

    private void validarAutorizacionRegistrarEvento(Partido partido, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            throw new org.springframework.security.access.AccessDeniedException("Debe estar autenticado para registrar eventos");
        }
        if (securityService.esAdministrador(authentication)) {
            return;
        }
        if (partido.getReserva() != null && partido.getReserva().getCancha() != null
                && partido.getReserva().getCancha().getSede() != null
                && securityService.esAdministradorSede(authentication)) {
            try {
                securityService.verificarGestionSede(partido.getReserva().getCancha().getSede(), authentication);
                return;
            } catch (Exception ignored) {}
        }
        Usuario usuario = securityService.getUsuarioActual(authentication);
        if (partido.getReserva() != null && partido.getReserva().getOrganizador() != null
                && partido.getReserva().getOrganizador().getId().equals(usuario.getId())) {
            return;
        }
        if (partido.getParticipantes() != null) {
            boolean esParticipante = partido.getParticipantes().stream()
                    .anyMatch(p -> p.getPersona() != null && p.getPersona().getId().equals(usuario.getId()));
            if (esParticipante) {
                return;
            }
        }
        throw new org.springframework.security.access.AccessDeniedException("No tiene permisos para registrar eventos en este partido");
    }

    private Gol crearGol(Partido partido, EventoRequest request,
                         LocalDateTime instante, int minuto, Authentication authentication) {
        Gol gol = new Gol();
        gol.setPartido(partido);
        gol.setEquipo(request.equipo());
        gol.setInstante(instante);
        gol.setMinuto(minuto);
        gol.setOrigen(OrigenEvento.MANUAL);
        gol.setEstado(EstadoEvento.PENDIENTE_ATRIBUCION);
        gol.setFechaLimiteAtribucion(LocalDateTime.now(clock).plusHours(horasLimiteAtribucion));
        if (request.jugadorParticipanteId() != null) {
            gol.setAnotador(obtenerParticipanteDelPartido(partido, request.jugadorParticipanteId()));
            if (authentication != null) {
                Usuario usuario = securityService.getUsuarioActual(authentication);
                if (usuario instanceof Jugador j) {
                    gol.setAtribuidor(j);
                }
            }
        }
        return gol;
    }

    private GolEnContra crearGolEnContra(Partido partido, EventoRequest request,
                                         LocalDateTime instante, int minuto) {
        GolEnContra gol = new GolEnContra();
        gol.setPartido(partido);
        gol.setEquipo(request.equipo());
        gol.setInstante(instante);
        gol.setMinuto(minuto);
        gol.setOrigen(OrigenEvento.MANUAL);
        gol.setEstado(EstadoEvento.CONFIRMADO);
        gol.setAutor(obtenerParticipanteDelPartido(partido, request.jugadorParticipanteId()));
        return gol;
    }

    private TarjetaAmarilla crearTarjetaAmarilla(Partido partido, EventoRequest request,
                                                 LocalDateTime instante, int minuto) {
        TarjetaAmarilla tarjeta = new TarjetaAmarilla();
        tarjeta.setPartido(partido);
        tarjeta.setEquipo(request.equipo());
        tarjeta.setInstante(instante);
        tarjeta.setMinuto(minuto);
        tarjeta.setOrigen(OrigenEvento.MANUAL);
        tarjeta.setEstado(EstadoEvento.CONFIRMADO);
        tarjeta.setJugador(obtenerParticipanteDelPartido(partido, request.jugadorParticipanteId()));
        tarjeta.setMotivo(request.motivo());
        return tarjeta;
    }

    private TarjetaRoja crearTarjetaRoja(Partido partido, EventoRequest request,
                                         LocalDateTime instante, int minuto) {
        TarjetaRoja tarjeta = new TarjetaRoja();
        tarjeta.setPartido(partido);
        tarjeta.setEquipo(request.equipo());
        tarjeta.setInstante(instante);
        tarjeta.setMinuto(minuto);
        tarjeta.setOrigen(OrigenEvento.MANUAL);
        tarjeta.setEstado(EstadoEvento.CONFIRMADO);
        tarjeta.setJugador(obtenerParticipanteDelPartido(partido, request.jugadorParticipanteId()));
        tarjeta.setMotivo(request.motivo());
        return tarjeta;
    }

    private Jugador obtenerJugadorAutenticado(Authentication authentication) {
        Usuario usuario = securityService.getUsuarioActual(authentication);
        if (!(usuario instanceof Jugador jugador)) {
            throw new OperacionNoPermitidaException("Solo los jugadores pueden realizar esta accion");
        }
        return jugador;
    }

    private void validarParticipanteJugador(Partido partido, Jugador jugador) {
        boolean esParticipante = partido.getParticipantes().stream()
                .anyMatch(p -> org.hibernate.Hibernate.unproxy(p.getPersona()) instanceof Jugador j
                        && j.getId().equals(jugador.getId()));
        if (!esParticipante) {
            throw new OperacionNoPermitidaException(
                    "Debe ser participante del partido para realizar esta accion");
        }
    }

    private ParticipantePartido obtenerParticipanteDelPartido(Partido partido, Long participanteId) {
        if (participanteId == null) {
            throw new IllegalArgumentException("Debe indicar el participante");
        }
        return partido.getParticipantes().stream()
                .filter(p -> p.getId().equals(participanteId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Participante", participanteId));
    }
}
