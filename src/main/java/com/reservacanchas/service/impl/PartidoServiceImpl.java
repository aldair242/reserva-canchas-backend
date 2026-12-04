package com.reservacanchas.service.impl;

import com.reservacanchas.dto.partido.ParticipanteRequest;
import com.reservacanchas.dto.partido.PartidoResponse;
import com.reservacanchas.exception.OperacionNoPermitidaException;
import com.reservacanchas.exception.ResourceNotFoundException;
import com.reservacanchas.mapper.PartidoMapper;
import com.reservacanchas.model.Invitado;
import com.reservacanchas.model.Jugador;
import com.reservacanchas.model.ParticipantePartido;
import com.reservacanchas.model.Partido;
import com.reservacanchas.model.Persona;
import com.reservacanchas.model.Reserva;
import com.reservacanchas.model.Sede;
import com.reservacanchas.model.Usuario;
import com.reservacanchas.model.enums.EstadoPartido;
import com.reservacanchas.model.enums.EstadoReserva;
import com.reservacanchas.model.CamaraCancha;
import com.reservacanchas.model.Grabacion;
import com.reservacanchas.model.enums.EstadoGrabacion;
import com.reservacanchas.repository.CamaraCanchaRepository;
import com.reservacanchas.repository.GrabacionRepository;
import com.reservacanchas.repository.InvitadoRepository;
import com.reservacanchas.repository.JugadorRepository;
import com.reservacanchas.repository.PartidoRepository;
import com.reservacanchas.repository.ReservaRepository;
import com.reservacanchas.repository.SedeRepository;
import com.reservacanchas.service.PartidoService;
import com.reservacanchas.service.SecurityService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class PartidoServiceImpl implements PartidoService {

    private static final String RESOURCE_PARTIDO = "Partido";

    private final PartidoRepository partidoRepository;
    private final ReservaRepository reservaRepository;
    private final SedeRepository sedeRepository;
    private final JugadorRepository jugadorRepository;
    private final InvitadoRepository invitadoRepository;
    private final CamaraCanchaRepository camaraCanchaRepository;
    private final GrabacionRepository grabacionRepository;
    private final PartidoMapper partidoMapper;
    private final SecurityService securityService;
    private final com.reservacanchas.service.DetectorClientService detectorClientService;

    public PartidoServiceImpl(PartidoRepository partidoRepository,
                              ReservaRepository reservaRepository,
                              JugadorRepository jugadorRepository,
                              InvitadoRepository invitadoRepository,
                              CamaraCanchaRepository camaraCanchaRepository,
                              GrabacionRepository grabacionRepository,
                              PartidoMapper partidoMapper,
                              SecurityService securityService) {
        this(partidoRepository, reservaRepository, null, jugadorRepository, invitadoRepository,
                camaraCanchaRepository, grabacionRepository, partidoMapper, securityService, null);
    }

    public PartidoServiceImpl(PartidoRepository partidoRepository,
                              ReservaRepository reservaRepository,
                              SedeRepository sedeRepository,
                              JugadorRepository jugadorRepository,
                              InvitadoRepository invitadoRepository,
                              CamaraCanchaRepository camaraCanchaRepository,
                              GrabacionRepository grabacionRepository,
                              PartidoMapper partidoMapper,
                              SecurityService securityService) {
        this(partidoRepository, reservaRepository, sedeRepository, jugadorRepository, invitadoRepository,
                camaraCanchaRepository, grabacionRepository, partidoMapper, securityService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PartidoServiceImpl(PartidoRepository partidoRepository,
                              ReservaRepository reservaRepository,
                              SedeRepository sedeRepository,
                              JugadorRepository jugadorRepository,
                              InvitadoRepository invitadoRepository,
                              CamaraCanchaRepository camaraCanchaRepository,
                              GrabacionRepository grabacionRepository,
                              PartidoMapper partidoMapper,
                              SecurityService securityService,
                              @org.springframework.beans.factory.annotation.Autowired(required = false) com.reservacanchas.service.DetectorClientService detectorClientService) {
        this.partidoRepository = partidoRepository;
        this.reservaRepository = reservaRepository;
        this.sedeRepository = sedeRepository;
        this.jugadorRepository = jugadorRepository;
        this.invitadoRepository = invitadoRepository;
        this.camaraCanchaRepository = camaraCanchaRepository;
        this.grabacionRepository = grabacionRepository;
        this.partidoMapper = partidoMapper;
        this.securityService = securityService;
        this.detectorClientService = detectorClientService;
    }

    @Override
    @Transactional
    public PartidoResponse crearDesdeReserva(Long reservaId, Authentication authentication) {
        Usuario usuario = securityService.getUsuarioActual(authentication);
        if (!(usuario instanceof Jugador organizador)) {
            throw new OperacionNoPermitidaException("Solo los jugadores pueden crear partidos");
        }

        Reserva reserva = reservaRepository.findById(reservaId)
                .orElseThrow(() -> new ResourceNotFoundException("Reserva", reservaId));

        if (!reserva.getOrganizador().getId().equals(organizador.getId())) {
            throw new OperacionNoPermitidaException("No puede crear un partido de una reserva ajena");
        }
        if (reserva.getEstado() == EstadoReserva.CANCELADA) {
            throw new OperacionNoPermitidaException("No se puede crear un partido a partir de una reserva cancelada");
        }
        if (reserva.getEstado() != EstadoReserva.CONFIRMADA) {
            throw new OperacionNoPermitidaException(
                    "La reserva debe estar confirmada para crear un partido");
        }
        if (!reserva.estaPagada()) {
            throw new OperacionNoPermitidaException(
                    "La reserva debe estar pagada para crear un partido");
        }
        if (partidoRepository.findByReservaId(reservaId).isPresent()) {
            throw new OperacionNoPermitidaException(
                    "La reserva ya tiene un partido asociado");
        }

        Partido partido = new Partido();
        partido.setReserva(reserva);
        partido.setEstado(EstadoPartido.PROGRAMADO);
        partido.setNombreEquipoA("Equipo A");
        partido.setNombreEquipoB("Equipo B");
        partido.setGolesEquipoA(0);
        partido.setGolesEquipoB(0);
        partido.generarEnlaceInvitacion();

        // El organizador es el primer participante del equipo A
        ParticipantePartido participanteOrg = new ParticipantePartido();
        participanteOrg.setPersona(organizador);
        participanteOrg.setEquipo(com.reservacanchas.model.enums.LadoEquipo.A);
        participanteOrg.setAsistio(true);
        partido.agregarParticipante(participanteOrg);

        Partido guardado = partidoRepository.save(partido);
        return partidoMapper.toResponse(guardado);
    }

    @Override
    @Transactional(readOnly = true)
    public PartidoResponse obtenerPorId(Long id) {
        Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return obtenerPorId(id, auth);
    }

    @Override
    @Transactional(readOnly = true)
    public PartidoResponse obtenerPorId(Long id, Authentication authentication) {
        Partido partido = partidoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(RESOURCE_PARTIDO, id));
        PartidoResponse resp = partidoMapper.toResponse(partido);
        return sanitizarToken(resp, partido, authentication);
    }

    private PartidoResponse sanitizarToken(PartidoResponse response, Partido partido, Authentication authentication) {
        if (response == null || partido == null) {
            return response;
        }
        boolean autorizado = esUsuarioAutorizadoParaVerToken(partido, authentication);
        if (!autorizado) {
            return PartidoResponse.sinToken(response);
        }
        return response;
    }

    private boolean esUsuarioAutorizadoParaVerToken(Partido partido, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            return false;
        }
        try {
            if (securityService.esAdministrador(authentication)) {
                return true;
            }
            if (partido.getReserva() != null && partido.getReserva().getCancha() != null
                    && partido.getReserva().getCancha().getSede() != null
                    && securityService.esAdministradorSede(authentication)) {
                securityService.verificarGestionSede(partido.getReserva().getCancha().getSede(), authentication);
                return true;
            }
            Usuario usuario = securityService.getUsuarioActual(authentication);
            if (partido.getReserva() != null && partido.getReserva().getOrganizador() != null
                    && partido.getReserva().getOrganizador().getId().equals(usuario.getId())) {
                return true;
            }
            if (partido.getParticipantes() != null) {
                return partido.getParticipantes().stream()
                        .anyMatch(p -> p.getPersona() != null && p.getPersona().getId().equals(usuario.getId()));
            }
        } catch (Exception e) {
            return false;
        }
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PartidoResponse> listarMisPartidos(Authentication authentication) {
        Usuario usuario = securityService.getUsuarioActual(authentication);
        List<Partido> partidos = partidoRepository.findMisPartidos(usuario.getId());
        return partidos.stream()
                .map(partidoMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<PartidoResponse> listarTodos(
            Long sedeId,
            java.time.LocalDate fecha,
            com.reservacanchas.model.enums.EstadoPartido estado,
            org.springframework.data.domain.Pageable pageable,
            Authentication authentication) {
        if (!securityService.esAdministrador(authentication) && !securityService.esAdministradorSede(authentication)) {
            throw new org.springframework.security.access.AccessDeniedException("Acceso restringido a administradores");
        }
        Long sedeIdFiltro = sedeId;
        if (securityService.esAdministradorSede(authentication) && !securityService.esAdministrador(authentication)) {
            if (sedeIdFiltro == null) {
                if (sedeRepository != null) {
                    Usuario admin = securityService.getUsuarioActual(authentication);
                    List<Sede> misSedes = sedeRepository.findByAdministradorSedeId(admin.getId());
                    if (misSedes.isEmpty()) {
                        return org.springframework.data.domain.Page.empty(pageable != null ? pageable : org.springframework.data.domain.Pageable.unpaged());
                    }
                    sedeIdFiltro = misSedes.get(0).getId();
                } else {
                    throw new OperacionNoPermitidaException("El Administrador de Sede debe especificar el sedeId correspondiente a su administración");
                }
            } else if (sedeRepository != null) {
                final Long idSedeBuscada = sedeIdFiltro;
                Sede sede = sedeRepository.findById(idSedeBuscada)
                        .orElseThrow(() -> new ResourceNotFoundException("Sede", idSedeBuscada));
                securityService.verificarGestionSede(sede, authentication);
            }
        }
        org.springframework.data.domain.Page<Partido> partidos = partidoRepository.findPartidosGlobal(
                sedeIdFiltro, fecha, estado, pageable != null ? pageable : org.springframework.data.domain.Pageable.unpaged());
        return partidos.map(p -> sanitizarToken(partidoMapper.toResponse(p), p, authentication));
    }

    @Override
    @Transactional
    public PartidoResponse agregarParticipante(Long partidoId, ParticipanteRequest request,
                                               Authentication authentication) {
        Usuario usuario = securityService.getUsuarioActual(authentication);
        if (!(usuario instanceof Jugador jugadorActual)) {
            throw new OperacionNoPermitidaException("Solo los jugadores pueden participar o gestionar partidos");
        }

        Partido partido = partidoRepository.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException(RESOURCE_PARTIDO, partidoId));

        boolean esOrganizador = partido.getReserva() != null && partido.getReserva().getOrganizador() != null
                && partido.getReserva().getOrganizador().getId().equals(jugadorActual.getId());
        boolean esElMismoJugador = request.jugadorId() != null && request.jugadorId().equals(jugadorActual.getId());

        if (!esOrganizador && !esElMismoJugador) {
            throw new OperacionNoPermitidaException(
                    "No tiene permisos para gestionar este partido");
        }

        if (!esOrganizador) {
            if (request.tokenInvitacion() == null || request.tokenInvitacion().isBlank()
                    || !request.tokenInvitacion().equals(partido.getTokenInvitacion())) {
                throw new OperacionNoPermitidaException("Se requiere un token de invitación válido para unirse al partido");
            }
        }

        Persona persona;
        if (request.jugadorId() != null) {
            persona = jugadorRepository.findById(request.jugadorId())
                    .orElseThrow(() -> new ResourceNotFoundException("Jugador", request.jugadorId()));
        } else if (request.nombreInvitado() != null && request.apellidoInvitado() != null) {
            Invitado invitado = new Invitado();
            invitado.setNombre(request.nombreInvitado());
            invitado.setApellido(request.apellidoInvitado());
            invitado.setReclamado(false);
            invitado.setTokenReclamo("REC-" + UUID.randomUUID().toString().replace("-", "")
                    .substring(0, 20).toUpperCase());
            persona = invitadoRepository.save(invitado);
        } else {
            throw new IllegalArgumentException(
                    "Debe indicar un jugadorId o un nombre y apellido de invitado");
        }

        // Validar que la persona no esté ya inscrita en el partido
        boolean yaInscrito = partido.getParticipantes().stream()
                .anyMatch(p -> p.getPersona() != null && p.getPersona().getId().equals(persona.getId()));
        if (yaInscrito) {
            throw new OperacionNoPermitidaException("El jugador ya se encuentra registrado en este partido");
        }

        ParticipantePartido participante = new ParticipantePartido();
        participante.setPersona(persona);
        participante.setEquipo(request.equipo());
        participante.setAsistio(false);
        partido.agregarParticipante(participante);

        Partido guardado = partidoRepository.save(partido);
        return partidoMapper.toResponse(guardado);
    }

    @Override
    @Transactional
    public PartidoResponse iniciar(Long id, Authentication authentication) {
        Partido partido = obtenerPartidoPropio(id, authentication);
        if (partido.getReserva() != null && partido.getReserva().getEstado() == EstadoReserva.CANCELADA) {
            throw new OperacionNoPermitidaException("No se puede iniciar un partido cuya reserva ha sido cancelada");
        }
        if (partido.getEstado() != EstadoPartido.PROGRAMADO) {
            throw new OperacionNoPermitidaException(
                    "El partido no puede iniciarse en estado " + partido.getEstado());
        }
        partido.iniciar();
        Partido guardado = partidoRepository.save(partido);

        // Al iniciar un Partido se crea una Grabacion en estado GRABANDO
        if (guardado.getReserva() != null && guardado.getReserva().getCancha() != null) {
            Long canchaId = guardado.getReserva().getCancha().getId();
            CamaraCancha camara = camaraCanchaRepository.findFirstByCanchaIdAndActivoTrue(canchaId)
                    .orElse(null);
            if (camara != null) {
                Grabacion grabacion = camara.iniciarGrabacion(guardado);
                if (detectorClientService != null) {
                    try {
                        detectorClientService.iniciarGrabacion(guardado.getId());
                        java.util.Map<String, Object> status = detectorClientService.obtenerEstadoGrabacion(guardado.getId());
                        grabacion.setEscribiendoVideo(Boolean.TRUE.equals(status.get("is_writing_video")));
                        if (status.get("output_dir") != null) {
                            grabacion.setRutaDirectorio(status.get("output_dir").toString());
                        }
                        detectorClientService.iniciarTracker(guardado.getId(), camara.getId());
                    } catch (Exception ignored) {
                        // Si el detector no está disponible, se mantiene la grabación registrada en BD
                    }
                }
                grabacionRepository.save(grabacion);
            }
        }

        return partidoMapper.toResponse(guardado);
    }

    @Override
    @Transactional
    public PartidoResponse finalizar(Long id, Authentication authentication) {
        Partido partido = obtenerPartidoPropio(id, authentication);
        if (partido.getEstado() != EstadoPartido.EN_JUEGO) {
            throw new OperacionNoPermitidaException(
                    "El partido no puede finalizarse en estado " + partido.getEstado());
        }
        partido.finalizar();
        Partido guardado = partidoRepository.save(partido);

        // Al finalizarlo pasa a FINALIZADA
        List<Grabacion> grabacionesActivas = grabacionRepository
                .findByPartidoIdAndEstado(guardado.getId(), EstadoGrabacion.GRABANDO);
        for (Grabacion grabacion : grabacionesActivas) {
            grabacion.finalizar();
            grabacion.setEscribiendoVideo(false);
            if (detectorClientService != null) {
                try {
                    detectorClientService.detenerGrabacion(guardado.getId());
                    detectorClientService.detenerTracker();
                } catch (Exception ignored) {
                }
            }
            grabacionRepository.save(grabacion);
        }

        if (guardado.getReserva() != null && guardado.getReserva().getEstado() == EstadoReserva.CONFIRMADA) {
            guardado.getReserva().completar();
            reservaRepository.save(guardado.getReserva());
        }

        return partidoMapper.toResponse(guardado);
    }

    @Override
    @Transactional
    public PartidoResponse revocarTokenInvitacion(Long partidoId, Authentication authentication) {
        Partido partido = obtenerPartidoPropio(partidoId, authentication);
        partido.revocarTokenInvitacion();
        Partido guardado = partidoRepository.save(partido);
        return sanitizarToken(partidoMapper.toResponse(guardado), guardado, authentication);
    }

    private Partido obtenerPartidoPropio(Long id, Authentication authentication) {
        Usuario usuario = securityService.getUsuarioActual(authentication);
        if (!(usuario instanceof Jugador organizador)) {
            throw new OperacionNoPermitidaException("Solo los jugadores pueden gestionar partidos");
        }
        Partido partido = partidoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(RESOURCE_PARTIDO, id));
        if (!partido.getReserva().getOrganizador().getId().equals(organizador.getId())) {
            throw new OperacionNoPermitidaException(
                    "No tiene permisos para gestionar este partido");
        }
        return partido;
    }
}
