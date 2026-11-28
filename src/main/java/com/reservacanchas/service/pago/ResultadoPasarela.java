package com.reservacanchas.service.pago;

public record ResultadoPasarela(
        EstadoResultadoPasarela estado,
        String transaccionId,
        String mensaje,
        String ultimosCuatro,
        String marca
) {}
