package com.reservacanchas.service.pago.impl;

import com.reservacanchas.service.pago.EstadoResultadoPasarela;
import com.reservacanchas.service.pago.IPasarelaPago;
import com.reservacanchas.service.pago.ResultadoPasarela;
import com.reservacanchas.service.pago.SolicitudPasarela;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Pasarela simulada para desarrollo y pruebas.
 * - Soporta tarjetas de prueba (4242 -> Aprobado, 0002 -> Fondos insuficientes, 0001 -> Expirada, 9999 -> Procesando).
 * - Deshabilitada en perfil de producción via pagos.pasarela.simulada.habilitada=false.
 * - Nunca guarda número completo ni CVV.
 */
@Service
public class PasarelaPagoSimulada implements IPasarelaPago {

    private final boolean habilitada;

    public PasarelaPagoSimulada(@Value("${pagos.pasarela.simulada.habilitada:true}") boolean habilitada) {
        this.habilitada = habilitada;
    }

    @Override
    public boolean estaHabilitada() {
        return habilitada;
    }

    @Override
    public ResultadoPasarela procesar(SolicitudPasarela solicitud) {
        if (!habilitada) {
            return new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    null,
                    "Pasarela de pago simulada deshabilitada en este entorno",
                    solicitud.numeroTarjetaTokenizado(),
                    solicitud.marca()
            );
        }

        String ultimos4 = solicitud.numeroTarjetaTokenizado();
        if (ultimos4 == null || ultimos4.isBlank()) {
            return new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    null,
                    "Datos de tarjeta inválidos: se requieren los últimos 4 dígitos de la tarjeta de prueba",
                    null,
                    solicitud.marca()
            );
        }

        String suffix = ultimos4.length() > 4 ? ultimos4.substring(ultimos4.length() - 4) : ultimos4;
        String txId = "SIM-TX-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        return switch (suffix) {
            case "0002" -> new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    txId,
                    "Fondos insuficientes en la tarjeta de prueba",
                    suffix,
                    solicitud.marca()
            );
            case "0001" -> new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    txId,
                    "Tarjeta de prueba expirada",
                    suffix,
                    solicitud.marca()
            );
            case "9999" -> new ResultadoPasarela(
                    EstadoResultadoPasarela.PROCESANDO,
                    txId,
                    "Pago en proceso de validación",
                    suffix,
                    solicitud.marca()
            );
            default -> new ResultadoPasarela(
                    EstadoResultadoPasarela.APROBADO,
                    txId,
                    "Pago aprobado exitosamente",
                    suffix,
                    solicitud.marca()
            );
        };
    }

    @Override
    public ResultadoPasarela comprobarYape(String codigoReferencia, String numeroOperacion, java.math.BigDecimal monto) {
        if (!habilitada) {
            return new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    null,
                    "Pasarela Yape simulada deshabilitada en este entorno",
                    null,
                    "YAPE"
            );
        }

        if (numeroOperacion == null || numeroOperacion.trim().length() < 6) {
            return new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    null,
                    "Número de operación Yape inválido (se requieren al menos 6 dígitos)",
                    null,
                    "YAPE"
            );
        }

        String op = numeroOperacion.trim().toUpperCase();
        String txId = "YAPE-SIM-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        return switch (op) {
            case "000000", "RECHAZADO" -> new ResultadoPasarela(
                    EstadoResultadoPasarela.RECHAZADO,
                    txId,
                    "Operación Yape no encontrada o rechazada por el proveedor",
                    null,
                    "YAPE"
            );
            case "999999", "PROCESANDO" -> new ResultadoPasarela(
                    EstadoResultadoPasarela.PROCESANDO,
                    txId,
                    "Operación Yape en proceso de validación",
                    null,
                    "YAPE"
            );
            default -> new ResultadoPasarela(
                    EstadoResultadoPasarela.APROBADO,
                    txId,
                    "Pago Yape comprobado y aprobado exitosamente",
                    null,
                    "YAPE"
            );
        };
    }
}
