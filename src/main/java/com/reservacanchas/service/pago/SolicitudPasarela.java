package com.reservacanchas.service.pago;

import java.math.BigDecimal;

public record SolicitudPasarela(
        String numeroTarjetaTokenizado, // Solo últimos 4 dígitos o token, nunca número completo ni CVV
        String marca,
        BigDecimal monto,
        String moneda,
        String descripcion
) {}
