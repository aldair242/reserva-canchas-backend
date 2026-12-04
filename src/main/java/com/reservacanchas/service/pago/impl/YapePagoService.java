package com.reservacanchas.service.pago.impl;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.dto.reserva.YapeComprobacionRequest;
import com.reservacanchas.dto.reserva.YapeComprobacionResponse;
import com.reservacanchas.dto.reserva.YapeQrResponse;
import com.reservacanchas.exception.OperacionNoPermitidaException;
import com.reservacanchas.exception.ResourceNotFoundException;
import com.reservacanchas.model.PagoBilletera;
import com.reservacanchas.model.Reserva;
import com.reservacanchas.model.Usuario;
import com.reservacanchas.model.enums.EstadoPago;
import com.reservacanchas.model.enums.EstadoReserva;
import com.reservacanchas.repository.ReservaRepository;
import com.reservacanchas.service.SecurityService;
import com.reservacanchas.service.pago.IPasarelaPago;
import com.reservacanchas.service.pago.ResultadoPasarela;
import com.reservacanchas.service.sse.SseNotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class YapePagoService {

    private final ReservaRepository reservaRepository;
    private final SecurityService securityService;
    private final IPasarelaPago pasarelaPago;
    private final SseNotificationService sseNotificationService;
    private final Clock clock;
    private final String numeroYapeDestino;
    private final String titularYape;

    private final Map<String, QrPendiente> qrsActivos = new ConcurrentHashMap<>();

    private record QrPendiente(Long reservaId, BigDecimal monto, LocalDateTime expiraEn) {}

    @Autowired
    public YapePagoService(
            ReservaRepository reservaRepository,
            SecurityService securityService,
            IPasarelaPago pasarelaPago,
            @Autowired(required = false) SseNotificationService sseNotificationService,
            Clock clock,
            @Value("${pagos.yape.numero:999888777}") String numeroYapeDestino,
            @Value("${pagos.yape.titular:ReservaCanchas SAC}") String titularYape) {
        this.reservaRepository = reservaRepository;
        this.securityService = securityService;
        this.pasarelaPago = pasarelaPago;
        this.sseNotificationService = sseNotificationService;
        this.clock = clock != null ? clock : Clock.system(ClockConfig.ZONA_HORARIA);
        this.numeroYapeDestino = numeroYapeDestino;
        this.titularYape = titularYape;
    }

    @Transactional(readOnly = true)
    public YapeQrResponse generarQr(Long reservaId, Authentication authentication) {
        Reserva reserva = obtenerYValidarReservaPagable(reservaId, authentication);
        BigDecimal monto = reserva.getSaldoPendiente();

        String codigoRef = "YAPE-RES" + reserva.getId() + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        LocalDateTime expiraEn = LocalDateTime.now(clock).plusMinutes(10);

        String qrPayload = String.format(
                "YAPE|DEST:%s|TITULAR:%s|MONTO:%s|MONEDA:PEN|REF:%s",
                numeroYapeDestino, titularYape, monto.toPlainString(), codigoRef
        );

        String qrBase64 = generarQrPngBase64(qrPayload, 260, 260);
        qrsActivos.put(codigoRef, new QrPendiente(reserva.getId(), monto, expiraEn));

        return new YapeQrResponse(
                reserva.getId(),
                reserva.getCodigo(),
                monto,
                "PEN",
                "YAPE",
                numeroYapeDestino,
                titularYape,
                codigoRef,
                qrPayload,
                qrBase64,
                expiraEn
        );
    }

    @Transactional
    public YapeComprobacionResponse comprobarPago(Long reservaId, YapeComprobacionRequest request, Authentication authentication) {
        Reserva reserva = obtenerYValidarReservaPagable(reservaId, authentication);

        QrPendiente qrInfo = qrsActivos.get(request.codigoReferencia());
        if (qrInfo != null) {
            if (!qrInfo.reservaId().equals(reservaId)) {
                throw new OperacionNoPermitidaException("El código QR no corresponde a esta reserva");
            }
            if (LocalDateTime.now(clock).isAfter(qrInfo.expiraEn())) {
                qrsActivos.remove(request.codigoReferencia());
                throw new OperacionNoPermitidaException("El código QR de Yape ha expirado. Genera uno nuevo.");
            }
        }

        BigDecimal monto = reserva.getSaldoPendiente();
        ResultadoPasarela resultado = pasarelaPago.comprobarYape(request.codigoReferencia(), request.numeroOperacion(), monto);

        PagoBilletera pago = new PagoBilletera();
        pago.setProveedor("YAPE");
        pago.setNumeroOperacion(request.numeroOperacion().trim());
        pago.setMonto(monto);
        pago.setReserva(reserva);

        switch (resultado.estado()) {
            case APROBADO -> {
                pago.setReferencia(resultado.transaccionId());
                pago.confirmar();
                reserva.agregarPago(pago);
                reserva.confirmar();
                qrsActivos.remove(request.codigoReferencia());
            }
            case PROCESANDO -> {
                pago.setReferencia(resultado.transaccionId());
                pago.setEstado(EstadoPago.PENDIENTE);
                reserva.agregarPago(pago);
            }
            case RECHAZADO -> {
                pago.marcarFallido();
                throw new IllegalArgumentException("Comprobación Yape rechazada: " + resultado.mensaje());
            }
        }

        Reserva guardada = reservaRepository.save(reserva);

        if (sseNotificationService != null) {
            sseNotificationService.notificarPago(pago.getId(), pago.getEstado().name(),
                    Map.of("reservaId", guardada.getId(), "monto", monto, "proveedor", "YAPE"));
            sseNotificationService.notificarReserva(guardada.getId(), guardada.getEstado().name(),
                    Map.of("precioTotal", guardada.getPrecioTotal()));
        }

        return new YapeComprobacionResponse(
                guardada.getId(),
                guardada.getEstado().name(),
                pago.getEstado().name(),
                monto,
                pago.getNumeroOperacion(),
                resultado.mensaje()
        );
    }

    private Reserva obtenerYValidarReservaPagable(Long reservaId, Authentication authentication) {
        Usuario actual = securityService.getUsuarioActual(authentication);
        Reserva reserva = reservaRepository.findById(reservaId)
                .orElseThrow(() -> new ResourceNotFoundException("Reserva", reservaId));

        if (!reserva.getOrganizador().getId().equals(actual.getId()) && !securityService.esAdministrador(authentication)) {
            throw new AccessDeniedException("No tienes permiso para pagar esta reserva");
        }

        if (reserva.getEstado() == EstadoReserva.CANCELADA
                || reserva.getEstado() == EstadoReserva.COMPLETADA
                || reserva.getEstado() == EstadoReserva.NO_SHOW) {
            throw new OperacionNoPermitidaException("No se puede pagar una reserva en estado " + reserva.getEstado());
        }

        if (reserva.estaPagada()) {
            throw new OperacionNoPermitidaException("La reserva ya se encuentra pagada");
        }

        return reserva;
    }

    private String generarQrPngBase64(String content, int width, int height) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix bitMatrix = writer.encode(content, BarcodeFormat.QR_CODE, width, height);
            ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(bitMatrix, "PNG", pngOut);
            String base64 = Base64.getEncoder().encodeToString(pngOut.toByteArray());
            return "data:image/png;base64," + base64;
        } catch (Exception e) {
            throw new IllegalStateException("Error generando imagen QR de Yape", e);
        }
    }
}
