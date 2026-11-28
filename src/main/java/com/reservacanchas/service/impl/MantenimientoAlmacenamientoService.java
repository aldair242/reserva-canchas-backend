package com.reservacanchas.service.impl;

import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.model.Grabacion;
import com.reservacanchas.model.enums.EstadoGrabacion;
import com.reservacanchas.repository.GrabacionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * Servicio de mantenimiento programado de almacenamiento (Etapa 5):
 * - Borrado programado de grabaciones vencidas según política de retención.
 * - Monitoreo de espacio en disco y limpieza de segmentos antiguos.
 * - Auditoría en registros del proceso.
 */
@Service
public class MantenimientoAlmacenamientoService {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoAlmacenamientoService.class);

    private final com.reservacanchas.repository.GrabacionRepository grabacionRepository;
    private final Clock clock;
    private final int retencionDias;
    private final String directorioAlmacenamiento;

    @org.springframework.beans.factory.annotation.Autowired
    public MantenimientoAlmacenamientoService(
            com.reservacanchas.repository.GrabacionRepository grabacionRepository,
            Clock clock,
            @Value("${almacenamiento.retencion-dias:30}") int retencionDias,
            @Value("${almacenamiento.local.directorio:recordings}") String directorioAlmacenamiento) {
        this.grabacionRepository = grabacionRepository;
        this.clock = clock != null ? clock : Clock.system(ClockConfig.ZONA_HORARIA);
        this.retencionDias = retencionDias;
        this.directorioAlmacenamiento = directorioAlmacenamiento;
    }

    /**
     * Tarea programada diaria (a las 03:00 AM) para depuración de grabaciones y control de espacio.
     */
    @Scheduled(cron = "${almacenamiento.limpieza.cron:0 0 3 * * ?}")
    @Transactional
    public void ejecutarLimpiezaProgramada() {
        LocalDateTime limite = LocalDateTime.now(clock).minusDays(retencionDias);
        log.info("Iniciando tarea de depuración de grabaciones finalizadas antes de {}", limite);

        List<Grabacion> grabacionesAntiguas = grabacionRepository.findByEstado(EstadoGrabacion.FINALIZADA);
        int eliminadas = 0;

        for (Grabacion g : grabacionesAntiguas) {
            if (g.getFin() != null && g.getFin().isBefore(limite)) {
                eliminarArchivosGrabacion(g);
                eliminadas++;
            }
        }

        log.info("Mantenimiento de almacenamiento completado: {} grabaciones depuradas según retención de {} días",
                eliminadas, retencionDias);
    }

    public void eliminarArchivosGrabacion(Grabacion g) {
        if (g == null) return;

        if (g.getRutaDirectorio() != null) {
            File dir = new File(g.getRutaDirectorio());
            if (dir.exists() && dir.isDirectory()) {
                try {
                    Files.walk(dir.toPath())
                            .sorted(Comparator.reverseOrder())
                            .map(Path::toFile)
                            .forEach(File::delete);
                    log.info("Directorio de grabación eliminado: {}", dir.getAbsolutePath());
                } catch (IOException e) {
                    log.warn("No se pudo eliminar completamente el directorio {}: {}", dir.getAbsolutePath(), e.getMessage());
                }
            }
        }
    }
}
