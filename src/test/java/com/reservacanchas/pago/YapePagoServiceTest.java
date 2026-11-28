package com.reservacanchas.pago;

import com.reservacanchas.config.ClockConfig;
import com.reservacanchas.dto.reserva.YapeComprobacionRequest;
import com.reservacanchas.dto.reserva.YapeComprobacionResponse;
import com.reservacanchas.dto.reserva.YapeQrResponse;
import com.reservacanchas.exception.OperacionNoPermitidaException;
import com.reservacanchas.model.Jugador;
import com.reservacanchas.model.Reserva;
import com.reservacanchas.model.enums.EstadoReserva;
import com.reservacanchas.repository.ReservaRepository;
import com.reservacanchas.service.SecurityService;
import com.reservacanchas.service.pago.impl.PasarelaPagoSimulada;
import com.reservacanchas.service.pago.impl.YapePagoService;
import com.reservacanchas.service.sse.SseNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class YapePagoServiceTest {

    @Mock
    private ReservaRepository reservaRepository;
    @Mock
    private SecurityService securityService;
    @Mock
    private SseNotificationService sseNotificationService;
    @Mock
    private Authentication authentication;

    private YapePagoService yapePagoService;
    private Jugador jugador;
    private Reserva reserva;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-28T15:00:00Z"), ClockConfig.ZONA_HORARIA);
        PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(true);
        yapePagoService = new YapePagoService(
                reservaRepository, securityService, pasarela, sseNotificationService,
                clock, "999888777", "ReservaCanchas SAC"
        );

        jugador = new Jugador();
        jugador.setId(1L);

        reserva = new Reserva();
        reserva.setId(35L);
        reserva.setCodigo("RES-12866172");
        reserva.setOrganizador(jugador);
        reserva.setPrecioTotal(BigDecimal.valueOf(100.00));
        reserva.setEstado(EstadoReserva.PENDIENTE);
    }

    @Test
    void generarQr_retornaQrPngBase64YPayloadValido() {
        when(securityService.getUsuarioActual(authentication)).thenReturn(jugador);
        when(reservaRepository.findById(35L)).thenReturn(Optional.of(reserva));

        YapeQrResponse qr = yapePagoService.generarQr(35L, authentication);

        assertEquals(35L, qr.reservaId());
        assertEquals(0, qr.monto().compareTo(BigDecimal.valueOf(100.00)));
        assertEquals("YAPE", qr.proveedor());
        assertTrue(qr.qrImagenBase64().startsWith("data:image/png;base64,"));
        assertTrue(qr.qrPayload().contains("MONTO:100"));
        assertNotNull(qr.codigoReferencia());
    }

    @Test
    void comprobarPago_operacionValida_confirmaReservaYPago() {
        when(securityService.getUsuarioActual(authentication)).thenReturn(jugador);
        when(reservaRepository.findById(35L)).thenReturn(Optional.of(reserva));
        when(reservaRepository.save(any(Reserva.class))).thenAnswer(inv -> inv.getArgument(0));

        YapeQrResponse qr = yapePagoService.generarQr(35L, authentication);
        YapeComprobacionResponse res = yapePagoService.comprobarPago(
                35L, new YapeComprobacionRequest(qr.codigoReferencia(), "123456"), authentication
        );

        assertEquals("CONFIRMADA", res.estadoReserva());
        assertEquals("PAGADO", res.estadoPago());
        assertEquals(EstadoReserva.CONFIRMADA, reserva.getEstado());
        assertTrue(reserva.estaPagada());
    }

    @Test
    void comprobarPago_operacionRechazada_lanzaExcepcion() {
        when(securityService.getUsuarioActual(authentication)).thenReturn(jugador);
        when(reservaRepository.findById(35L)).thenReturn(Optional.of(reserva));

        YapeQrResponse qr = yapePagoService.generarQr(35L, authentication);
        assertThrows(IllegalArgumentException.class, () ->
                yapePagoService.comprobarPago(35L, new YapeComprobacionRequest(qr.codigoReferencia(), "000000"), authentication)
        );
        assertEquals(EstadoReserva.PENDIENTE, reserva.getEstado());
    }

    @Test
    void comprobarPago_reservaYaPagada_rechazaDuplicado() {
        when(securityService.getUsuarioActual(authentication)).thenReturn(jugador);
        when(reservaRepository.findById(35L)).thenReturn(Optional.of(reserva));
        when(reservaRepository.save(any(Reserva.class))).thenAnswer(inv -> inv.getArgument(0));

        YapeQrResponse qr = yapePagoService.generarQr(35L, authentication);
        yapePagoService.comprobarPago(35L, new YapeComprobacionRequest(qr.codigoReferencia(), "123456"), authentication);

        assertThrows(OperacionNoPermitidaException.class, () ->
                yapePagoService.comprobarPago(35L, new YapeComprobacionRequest(qr.codigoReferencia(), "654321"), authentication)
        );
    }
}
