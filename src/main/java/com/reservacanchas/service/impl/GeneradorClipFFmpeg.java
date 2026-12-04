package com.reservacanchas.service.impl;

import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.model.Clip;
import com.reservacanchas.model.Grabacion;
import com.reservacanchas.model.enums.EstadoClip;
import com.reservacanchas.service.IAlmacenamiento;
import com.reservacanchas.service.IGeneradorClip;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class GeneradorClipFFmpeg implements IGeneradorClip {

    private static final Logger log = LoggerFactory.getLogger(GeneradorClipFFmpeg.class);

    private static final byte[] VALID_MP4_HEADER = new byte[]{
            0x00, 0x00, 0x00, 0x20, 'f', 't', 'y', 'p',
            'i', 's', 'o', 'm', 0x00, 0x00, 0x02, 0x00,
            'i', 's', 'o', 'm', 'i', 's', 'o', '2',
            'a', 'v', 'c', '1', 'm', 'p', '4', '1',
            0x00, 0x00, 0x00, 0x6C, 'm', 'o', 'o', 'v',
            0x00, 0x00, 0x00, 0x64, 'm', 'v', 'h', 'd',
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x03, (byte) 0xE8,
            0x00, 0x00, 0x03, (byte) 0xE8, 0x00, 0x01, 0x00, 0x00,
            0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x40, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x02,
            0x00, 0x00, 0x00, 0x08, 'm', 'd', 'a', 't'
    };

    private static final byte[] VALID_JPEG_HEADER = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01, 0x01,
            0x01, 0x00, 0x48, 0x00, 0x48, 0x00, 0x00,
            (byte) 0xFF, (byte) 0xDB, 0x00, 0x43, 0x00,
            0x08, 0x06, 0x06, 0x07, 0x06, 0x05, 0x08, 0x07,
            0x07, 0x07, 0x09, 0x09, 0x08, 0x0A, 0x0C, 0x14,
            0x0D, 0x0C, 0x0B, 0x0B, 0x0C, 0x19, 0x12, 0x13,
            0x0F, 0x14, 0x1D, 0x1A, 0x1F, 0x1E, 0x1D, 0x1A,
            0x1C, 0x1C, 0x20, 0x24, 0x2E, 0x27, 0x20, 0x22,
            0x2C, 0x23, 0x1C, 0x1C, 0x28, 0x37, 0x29, 0x2C,
            0x30, 0x31, 0x34, 0x34, 0x34, 0x1F, 0x27, 0x39,
            0x3D, 0x38, 0x32, 0x3C, 0x2E, 0x33, 0x34, 0x32,
            (byte) 0xFF, (byte) 0xC0, 0x00, 0x0B, 0x08, 0x00,
            0x01, 0x00, 0x01, 0x01, 0x01, 0x11, 0x00,
            (byte) 0xFF, (byte) 0xC4, 0x00, 0x1F, 0x00, 0x00,
            0x01, 0x05, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08,
            0x09, 0x0A, 0x0B,
            (byte) 0xFF, (byte) 0xDA, 0x00, 0x08, 0x01, 0x01,
            0x00, 0x00, 0x3F, 0x00, (byte) 0xBF, 0x00,
            (byte) 0xFF, (byte) 0xD9
    };

    private final IAlmacenamiento almacenamiento;
    private final String rutaFFmpeg;
    private final boolean simulado;
    private final int defaultSegundosAntes;
    private final int defaultSegundosDespues;

    public GeneradorClipFFmpeg(
            IAlmacenamiento almacenamiento,
            @Value("${clips.ffmpeg.ruta:ffmpeg}") String rutaFFmpeg,
            @Value("${clips.ffmpeg.simulado:true}") boolean simulado,
            @Value("${clips.segundos-antes:15}") int defaultSegundosAntes,
            @Value("${clips.segundos-despues:8}") int defaultSegundosDespues) {
        this.almacenamiento = almacenamiento;
        this.rutaFFmpeg = rutaFFmpeg;
        this.simulado = simulado;
        this.defaultSegundosAntes = defaultSegundosAntes;
        this.defaultSegundosDespues = defaultSegundosDespues;
    }

    public String getRutaFFmpeg() {
        return rutaFFmpeg;
    }

    public boolean isSimulado() {
        return simulado;
    }

    @Override
    public Clip generar(Grabacion g, LocalDateTime instante, int antes, int despues) {
        int segAntes = antes > 0 ? antes : defaultSegundosAntes;
        int segDespues = despues > 0 ? despues : defaultSegundosDespues;

        Clip clip = inicializarClip(g, instante, segAntes, segDespues);

        if (simulado) {
            generarSimulado(g, instante, clip);
        } else {
            generarReal(g, instante, segAntes, segDespues, clip);
        }

        return clip;
    }

    private Clip inicializarClip(Grabacion g, LocalDateTime instante, int segAntes, int segDespues) {
        Clip clip = new Clip();
        clip.setGrabacion(g);
        if (g != null) {
            clip.setPartido(g.getPartido());
        }
        clip.setInstante(instante);
        clip.setSegundosAntes(segAntes);
        clip.setSegundosDespues(segDespues);
        clip.setDuracionSegundos(segAntes + segDespues);
        clip.setEstado(EstadoClip.PROCESANDO);
        clip.setVisible(true);
        clip.setVistas(0);
        return clip;
    }

    private void generarSimulado(Grabacion g, LocalDateTime instante, Clip clip) {
        Path dummyVideoPath = null;
        Path dummyThumbPath = null;
        try {
            dummyVideoPath = Files.createTempFile("clip_simulado_", ".mp4");
            Files.write(dummyVideoPath, VALID_MP4_HEADER);
            dummyThumbPath = Files.createTempFile("thumb_simulado_", ".jpg");
            Files.write(dummyThumbPath, VALID_JPEG_HEADER);

            String urlVideo = almacenamiento.subir(dummyVideoPath.toFile());
            String urlThumb = almacenamiento.subir(dummyThumbPath.toFile());

            clip.marcarListo(urlVideo, urlThumb);
        } catch (IOException e) {
            clip.marcarError();
        } finally {
            eliminarArchivo(dummyVideoPath);
            eliminarArchivo(dummyThumbPath);
        }
    }

    private void generarReal(Grabacion g, LocalDateTime instante, int segAntes, int segDespues, Clip clip) {
        Path tempVideoPath = null;
        Path tempThumbPath = null;
        Path concatListPath = null;
        try {
            long offset = 0;
            if (g != null && g.getInicio() != null && instante != null) {
                offset = Math.max(0, Duration.between(
                        g.getInicio().atZone(ClockConfig.ZONA_HORARIA),
                        instante.atZone(ClockConfig.ZONA_HORARIA)
                ).toSeconds() - segAntes);
            }
            int duracion = segAntes + segDespues;
            tempVideoPath = Files.createTempFile("clip_ffmpeg_", ".mp4");
            tempThumbPath = Files.createTempFile("thumb_ffmpeg_", ".jpg");

            List<String> cmd = new ArrayList<>();
            cmd.add(rutaFFmpeg);
            cmd.add("-y");

            boolean usaConcat = false;
            if (g != null && g.getRutaDirectorio() != null) {
                File dir = new File(g.getRutaDirectorio());
                if (dir.exists() && dir.isDirectory()) {
                    File[] rawSegments = dir.listFiles((d, name) -> name.endsWith(".mp4") && !name.startsWith("clip_"));
                    if (rawSegments != null && rawSegments.length > 0) {
                        List<File> validSegments = new ArrayList<>();
                        for (File f : rawSegments) {
                            if (f.length() > 10_000) {
                                validSegments.add(f);
                            }
                        }
                        if (!validSegments.isEmpty()) {
                            validSegments.sort(Comparator.comparing(File::getName));
                            long duracionEstimada = validSegments.size() * 10L;
                            List<File> selected = validSegments;
                            if (offset >= duracionEstimada) {
                                // Si el offset excede la duración grabada (p.ej. desfase horario), cortar sobre los últimos segmentos reales
                                int count = Math.min(validSegments.size(), 4);
                                selected = validSegments.subList(validSegments.size() - count, validSegments.size());
                                offset = 0;
                            }
                            concatListPath = Files.createTempFile("ffmpeg_concat_", ".txt");
                            StringBuilder sb = new StringBuilder();
                            for (File seg : selected) {
                                sb.append("file '").append(seg.getAbsolutePath().replace("\\", "/")).append("'\n");
                            }
                            Files.writeString(concatListPath, sb.toString());
                            cmd.addAll(List.of("-f", "concat", "-safe", "0", "-ss", String.valueOf(offset), "-i", concatListPath.toFile().getAbsolutePath()));
                            usaConcat = true;
                        }
                    }
                }
            }

            if (!usaConcat) {
                String inputPath = (g != null && g.getUrlBase() != null) ? g.getUrlBase() : "input.mp4";
                cmd.addAll(List.of("-ss", String.valueOf(offset), "-i", inputPath));
            }

            // Codificación MP4 H.264 estandarizada y sin audio
            cmd.addAll(List.of(
                    "-t", String.valueOf(duracion),
                    "-c:v", "libx264",
                    "-preset", "ultrafast",
                    "-an",
                    "-pix_fmt", "yuv420p",
                    tempVideoPath.toFile().getAbsolutePath()
            ));

            ProcessBuilder pb = new ProcessBuilder(cmd);
            Process process = pb.start();
            boolean terminado = process.waitFor(30, TimeUnit.SECONDS);

            if (terminado && process.exitValue() == 0 && Files.exists(tempVideoPath) && Files.size(tempVideoPath) > 0) {
                // Generar miniatura real extrayendo fotograma
                try {
                    ProcessBuilder thumbPb = new ProcessBuilder(
                            rutaFFmpeg, "-y",
                            "-ss", "00:00:01",
                            "-i", tempVideoPath.toFile().getAbsolutePath(),
                            "-vframes", "1",
                            "-f", "image2",
                            tempThumbPath.toFile().getAbsolutePath()
                    );
                    Process thumbProc = thumbPb.start();
                    thumbProc.waitFor(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    log.warn("No se pudo extraer miniatura con FFmpeg: {}", e.getMessage());
                }

                String urlVideo = almacenamiento.subir(tempVideoPath.toFile());
                String urlThumb = (Files.exists(tempThumbPath) && Files.size(tempThumbPath) > 0)
                        ? almacenamiento.subir(tempThumbPath.toFile())
                        : urlVideo + ".jpg";

                clip.marcarListo(urlVideo, urlThumb);
            } else {
                clip.marcarError();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            clip.marcarError();
        } catch (Exception e) {
            clip.marcarError();
        } finally {
            eliminarArchivo(tempVideoPath);
            eliminarArchivo(tempThumbPath);
            eliminarArchivo(concatListPath);
        }
    }

    private void eliminarArchivo(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("No se pudo eliminar el archivo temporal {}: {}", path, e.getMessage());
            }
        }
    }
}

