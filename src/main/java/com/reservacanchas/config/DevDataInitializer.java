package com.reservacanchas.config;

import com.reservacanchas.model.Administrador;
import com.reservacanchas.model.AdministradorSede;
import com.reservacanchas.model.CamaraCancha;
import com.reservacanchas.model.CanchaBasquet;
import com.reservacanchas.model.CanchaFutbol;
import com.reservacanchas.model.CanchaPadel;
import com.reservacanchas.model.EstadisticaJugador;
import com.reservacanchas.model.Jugador;
import com.reservacanchas.model.Sede;
import com.reservacanchas.model.SensorArco;
import com.reservacanchas.model.enums.FormatoFutbol;
import com.reservacanchas.model.enums.TipoSuperficie;
import com.reservacanchas.model.enums.UbicacionSensor;
import com.reservacanchas.model.tarifa.TarifaEstandar;
import com.reservacanchas.repository.AdministradorRepository;
import com.reservacanchas.repository.AdministradorSedeRepository;
import com.reservacanchas.repository.CamaraCanchaRepository;
import com.reservacanchas.repository.CanchaRepository;
import com.reservacanchas.repository.JugadorRepository;
import com.reservacanchas.repository.SedeRepository;
import com.reservacanchas.repository.SensorArcoRepository;
import com.reservacanchas.repository.UsuarioRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Component
@Profile("dev")
public class DevDataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataInitializer.class);

    private static final String CORREO_ADMIN_SEDE = "admin@prueba.com";
    private static final String CORREO_ADMIN_GENERAL = "admingeneral@prueba.com";
    private static final String CORREO_JUGADOR = "jugador@prueba.com";

    private final UsuarioRepository usuarioRepository;
    private final AdministradorSedeRepository administradorSedeRepository;
    private final AdministradorRepository administradorRepository;
    private final JugadorRepository jugadorRepository;
    private final SedeRepository sedeRepository;
    private final CanchaRepository canchaRepository;
    private final CamaraCanchaRepository camaraCanchaRepository;
    private final SensorArcoRepository sensorArcoRepository;
    private final PasswordEncoder passwordEncoder;
    private final String passwordAdminSede;
    private final String passwordAdminGeneral;

    public DevDataInitializer(UsuarioRepository usuarioRepository,
                              AdministradorSedeRepository administradorSedeRepository,
                              AdministradorRepository administradorRepository,
                              JugadorRepository jugadorRepository,
                              SedeRepository sedeRepository,
                              CanchaRepository canchaRepository,
                              CamaraCanchaRepository camaraCanchaRepository,
                              SensorArcoRepository sensorArcoRepository,
                              PasswordEncoder passwordEncoder,
                              @Value("${dev.data.admin-sede-password:Admin123!}") String passwordAdminSede,
                              @Value("${dev.data.admin-general-password:Admin123!}") String passwordAdminGeneral) {
        this.usuarioRepository = usuarioRepository;
        this.administradorSedeRepository = administradorSedeRepository;
        this.administradorRepository = administradorRepository;
        this.jugadorRepository = jugadorRepository;
        this.sedeRepository = sedeRepository;
        this.canchaRepository = canchaRepository;
        this.camaraCanchaRepository = camaraCanchaRepository;
        this.sensorArcoRepository = sensorArcoRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordAdminSede = (passwordAdminSede != null && !passwordAdminSede.isBlank())
                ? passwordAdminSede
                : "Admin123!";
        this.passwordAdminGeneral = (passwordAdminGeneral != null && !passwordAdminGeneral.isBlank())
                ? passwordAdminGeneral
                : "Admin123!";
    }

    @Override
    @Transactional
    public void run(String... args) {
        AdministradorSede adminSede = crearAdminSedeSiNoExiste();
        crearAdminGeneralSiNoExiste(CORREO_ADMIN_GENERAL, passwordAdminGeneral);
        crearAdminGeneralSiNoExiste("admin.general@prueba.com", passwordAdminGeneral);
        crearJugadorSiNoExiste();
        if (sedeRepository.count() == 0 && adminSede != null) {
            inicializarSedesYCanchasDemo(adminSede);
        }
    }

    private AdministradorSede crearAdminSedeSiNoExiste() {
        return usuarioRepository.findByCorreo(CORREO_ADMIN_SEDE)
                .filter(AdministradorSede.class::isInstance)
                .map(AdministradorSede.class::cast)
                .map(existing -> {
                    existing.setPasswordHash(passwordEncoder.encode(passwordAdminSede));
                    existing.setActivo(true);
                    return administradorSedeRepository.save(existing);
                })
                .orElseGet(() -> {
                    AdministradorSede admin = new AdministradorSede();
                    admin.setNombre("Admin");
                    admin.setApellido("Sede");
                    admin.setTelefono("999999999");
                    admin.setCorreo(CORREO_ADMIN_SEDE);
                    admin.setPasswordHash(passwordEncoder.encode(passwordAdminSede));
                    admin.setFechaRegistro(LocalDateTime.now(ClockConfig.ZONA_HORARIA));
                    admin.setActivo(true);
                    AdministradorSede guardado = administradorSedeRepository.save(admin);
                    log.info("Usuario AdministradorSede de prueba inicializado: {}", CORREO_ADMIN_SEDE);
                    return guardado;
                });
    }

    private void crearAdminGeneralSiNoExiste(String correo, String password) {
        usuarioRepository.findByCorreo(correo)
                .filter(Administrador.class::isInstance)
                .map(Administrador.class::cast)
                .ifPresentOrElse(existing -> {
                    existing.setPasswordHash(passwordEncoder.encode(password));
                    existing.setActivo(true);
                    administradorRepository.save(existing);
                }, () -> {
                    Administrador admin = new Administrador();
                    admin.setNombre("Admin");
                    admin.setApellido("General");
                    admin.setTelefono("999888777");
                    admin.setCorreo(correo);
                    admin.setPasswordHash(passwordEncoder.encode(password));
                    admin.setFechaRegistro(LocalDateTime.now(ClockConfig.ZONA_HORARIA));
                    admin.setActivo(true);
                    administradorRepository.save(admin);
                    log.info("Usuario Administrador (Admin General) de prueba inicializado: {}", correo);
                });
    }

    private void crearJugadorSiNoExiste() {
        usuarioRepository.findByCorreo(CORREO_JUGADOR)
                .filter(Jugador.class::isInstance)
                .map(Jugador.class::cast)
                .ifPresentOrElse(existing -> {
                    existing.setPasswordHash(passwordEncoder.encode("Jugador123!"));
                    existing.setActivo(true);
                    jugadorRepository.save(existing);
                }, () -> {
                    Jugador jugador = new Jugador();
                    jugador.setNombre("Diego");
                    jugador.setApellido("Salazar");
                    jugador.setTelefono("987654321");
                    jugador.setCorreo(CORREO_JUGADOR);
                    jugador.setPasswordHash(passwordEncoder.encode("Jugador123!"));
                    jugador.setFechaRegistro(LocalDateTime.now(ClockConfig.ZONA_HORARIA));
                    jugador.setActivo(true);
                    jugador.setApodo("El 10");
                    jugador.setPosicionPreferida("Delantero");
                    jugador.setEstadistica(new EstadisticaJugador());
                    jugadorRepository.save(jugador);
                    log.info("Usuario Jugador de prueba inicializado: {}", CORREO_JUGADOR);
                });
    }

    private void inicializarSedesYCanchasDemo(AdministradorSede adminSede) {
        Sede miraflores = crearSede("Sede Central Miraflores", "Av. Pardo 450", "Miraflores", -12.1191, -77.0349, adminSede);
        CanchaFutbol c1 = crearCanchaFutbol("Cancha 1 - Fútbol 7 [Con Cámara + YOLO]", FormatoFutbol.FUTBOL_7, 100.00, false, miraflores);
        CanchaFutbol c2 = crearCanchaFutbol("Cancha 2 - Fútbol 5 [Con Cámara + YOLO + Sensores]", FormatoFutbol.FUTBOL_5, 80.00, true, miraflores);
        crearCanchaFutbol("Cancha 3 - Fútbol 7 [Sin YOLO - Estándar]", FormatoFutbol.FUTBOL_7, 90.00, false, miraflores);

        registrarCamara(c1, "CAM-C1-YOLO", "http://127.0.0.1:8000/stream/live");
        registrarCamara(c2, "CAM-C2-YOLO", "http://127.0.0.1:8000/stream/live");
        registrarSensor(c2, "SENS-C2-ARCO-A", UbicacionSensor.ARCO_A);
        registrarSensor(c2, "SENS-C2-ARCO-B", UbicacionSensor.ARCO_B);

        Sede ate = crearSede("Sede Ate Vitarte", "Av. Nicolás Ayllón 4210", "Ate", -12.0261, -76.9182, adminSede);
        crearCanchaFutbol("Cancha Ate 1 - Fútbol 7", FormatoFutbol.FUTBOL_7, 85.00, false, ate);
        crearCanchaFutbol("Cancha Ate 2 - Fútbol 5 Techada", FormatoFutbol.FUTBOL_5, 70.00, true, ate);

        Sede surco = crearSede("Sede Santiago de Surco", "Av. Caminos del Inca 1890", "Santiago de Surco", -12.1355, -76.9896, adminSede);
        crearCanchaFutbol("Cancha Surco 1 - Fútbol 7 FIFA", FormatoFutbol.FUTBOL_7, 110.00, false, surco);
        CanchaPadel padel = new CanchaPadel();
        padel.setNombre("Cancha Surco 2 - Pádel Panorámica");
        padel.setSuperficie(TipoSuperficie.CESPED_SINTETICO);
        padel.setTechada(true);
        padel.setIluminacion(true);
        padel.setActiva(true);
        padel.setSede(surco);
        padel.setParedesDeVidrio(true);
        padel.setTarifa(new TarifaEstandar(BigDecimal.valueOf(95.00)));
        canchaRepository.save(padel);

        Sede olivos = crearSede("Sede Los Olivos", "Av. Alfredo Mendiola 3698", "Los Olivos", -11.9912, -77.0631, adminSede);
        crearCanchaFutbol("Cancha Los Olivos 1 - Fútbol 7", FormatoFutbol.FUTBOL_7, 75.00, false, olivos);
        CanchaBasquet basquet = new CanchaBasquet();
        basquet.setNombre("Cancha Los Olivos 2 - Básquet Pro");
        basquet.setSuperficie(TipoSuperficie.PARQUET);
        basquet.setTechada(true);
        basquet.setIluminacion(true);
        basquet.setActiva(true);
        basquet.setSede(olivos);
        basquet.setMedioCampo(false);
        basquet.setTarifa(new TarifaEstandar(BigDecimal.valueOf(65.00)));
        canchaRepository.save(basquet);

        log.info("Datos iniciales de sedes, canchas y dispositivos creados para entorno dev.");
    }

    private Sede crearSede(String nombre, String direccion, String distrito, double lat, double lon, AdministradorSede admin) {
        Sede s = new Sede();
        s.setNombre(nombre);
        s.setDireccion(direccion);
        s.setDistrito(distrito);
        s.setLatitud(lat);
        s.setLongitud(lon);
        s.setHoraApertura(LocalTime.of(7, 0));
        s.setHoraCierre(LocalTime.of(23, 0));
        s.setActiva(true);
        s.setAdministradorSede(admin);
        return sedeRepository.save(s);
    }

    private CanchaFutbol crearCanchaFutbol(String nombre, FormatoFutbol formato, double precio, boolean techada, Sede sede) {
        CanchaFutbol c = new CanchaFutbol();
        c.setNombre(nombre);
        c.setFormato(formato);
        c.setSuperficie(TipoSuperficie.CESPED_SINTETICO);
        c.setTechada(techada);
        c.setIluminacion(true);
        c.setActiva(true);
        c.setSede(sede);
        c.setTarifa(new TarifaEstandar(BigDecimal.valueOf(precio)));
        return canchaRepository.save(c);
    }

    private void registrarCamara(CanchaFutbol cancha, String codigo, String urlStream) {
        CamaraCancha cam = new CamaraCancha();
        cam.setCodigo(codigo);
        cam.setClaveApiHash(passwordEncoder.encode("dev-detector-secret-key-32-chars-ok"));
        cam.setActivo(true);
        cam.setCancha(cancha);
        cam.setUrlStream(urlStream);
        cam.setResolucion("640x480");
        cam.setFps(30);
        camaraCanchaRepository.save(cam);
    }

    private void registrarSensor(CanchaFutbol cancha, String codigo, UbicacionSensor ubicacion) {
        SensorArco s = new SensorArco();
        s.setCodigo(codigo);
        s.setClaveApiHash(passwordEncoder.encode("dev-detector-secret-key-32-chars-ok"));
        s.setActivo(true);
        s.setCancha(cancha);
        s.setUbicacion(ubicacion);
        s.setSensibilidad(80);
        sensorArcoRepository.save(s);
    }
}
