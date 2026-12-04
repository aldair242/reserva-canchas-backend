package com.reservacanchas.service;

import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.model.Grabacion;
import com.reservacanchas.model.enums.EstadoGrabacion;
import com.reservacanchas.repository.GrabacionRepository;
import com.reservacanchas.service.impl.MantenimientoAlmacenamientoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MantenimientoAlmacenamientoServiceTest {

    @Mock
    private GrabacionRepository grabacionRepository;

    @Test
    void ejecutarLimpiezaProgramada_eliminaDirectoriosVencidos() throws IOException {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-25T12:00:00Z"), ClockConfig.ZONA_HORARIA);
        MantenimientoAlmacenamientoService service = new MantenimientoAlmacenamientoService(
                grabacionRepository, fixedClock, 30, "recordings"
        );

        Path tempDir = Files.createTempDirectory("grabacion_test_vencida_");
        Path tempFile = Files.createFile(tempDir.resolve("segment_0000.mp4"));

        Grabacion g = new Grabacion();
        g.setId(10L);
        g.setEstado(EstadoGrabacion.FINALIZADA);
        g.setFin(LocalDateTime.now(fixedClock).minusDays(35)); // Vencida (35 > 30)
        g.setRutaDirectorio(tempDir.toFile().getAbsolutePath());

        when(grabacionRepository.findByEstado(EstadoGrabacion.FINALIZADA)).thenReturn(List.of(g));

        service.ejecutarLimpiezaProgramada();

        assertFalse(Files.exists(tempFile));
        assertFalse(Files.exists(tempDir));
    }
}
