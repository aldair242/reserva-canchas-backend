package com.reservacanchas.pago;

import com.reservacanchas.service.pago.EstadoResultadoPasarela;
import com.reservacanchas.service.pago.ResultadoPasarela;
import com.reservacanchas.service.pago.SolicitudPasarela;
import com.reservacanchas.service.pago.impl.PasarelaPagoSimulada;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class PasarelaPagoSimuladaTest {

    @Test
    void procesar_tarjetaAprobada_retornaAprobado() {
        PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(true);
        SolicitudPasarela req = new SolicitudPasarela("4242", "VISA", BigDecimal.valueOf(120.00), "PEN", "Test");

        ResultadoPasarela res = pasarela.procesar(req);
        assertEquals(EstadoResultadoPasarela.APROBADO, res.estado());
        assertNotNull(res.transaccionId());
        assertEquals("4242", res.ultimosCuatro());
    }

    @Test
    void procesar_tarjetaFondosInsuficientes_retornaRechazado() {
        PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(true);
        SolicitudPasarela req = new SolicitudPasarela("0002", "MASTERCARD", BigDecimal.valueOf(80.00), "PEN", "Test");

        ResultadoPasarela res = pasarela.procesar(req);
        assertEquals(EstadoResultadoPasarela.RECHAZADO, res.estado());
        assertTrue(res.mensaje().contains("insuficientes"));
    }

    @Test
    void procesar_tarjetaExpirada_retornaRechazado() {
        PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(true);
        SolicitudPasarela req = new SolicitudPasarela("0001", "VISA", BigDecimal.valueOf(100.00), "PEN", "Test");

        ResultadoPasarela res = pasarela.procesar(req);
        assertEquals(EstadoResultadoPasarela.RECHAZADO, res.estado());
        assertTrue(res.mensaje().contains("expirada"));
    }

    @Test
    void procesar_tarjetaPendiente_retornaProcesando() {
        PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(true);
        SolicitudPasarela req = new SolicitudPasarela("9999", "AMEX", BigDecimal.valueOf(150.00), "PEN", "Test");

        ResultadoPasarela res = pasarela.procesar(req);
        assertEquals(EstadoResultadoPasarela.PROCESANDO, res.estado());
    }

    @Test
    void procesar_pasarelaDeshabilitada_retornaRechazado() {
        PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(false); // Simula perfil prod
        SolicitudPasarela req = new SolicitudPasarela("4242", "VISA", BigDecimal.valueOf(100.00), "PEN", "Test");

        ResultadoPasarela res = pasarela.procesar(req);
        assertEquals(EstadoResultadoPasarela.RECHAZADO, res.estado());
        assertTrue(res.mensaje().contains("deshabilitada"));
        assertFalse(pasarela.estaHabilitada());
    }
}
