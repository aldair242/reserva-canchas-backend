package com.reservacanchas.service.pago;

import java.math.BigDecimal;

public interface IPasarelaPago {
    ResultadoPasarela procesar(SolicitudPasarela solicitud);
    ResultadoPasarela comprobarYape(String codigoReferencia, String numeroOperacion, BigDecimal monto);
    boolean estaHabilitada();
}
