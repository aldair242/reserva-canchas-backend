package com.reservacanchas.dto.reserva;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Schema(description = "Datos y código QR generado para pago con Yape")
public record YapeQrResponse(
        @Schema(description = "ID de la reserva", example = "35")
        Long reservaId,

        @Schema(description = "Código de la reserva", example = "RES-12866172")
        String codigoReserva,

        @Schema(description = "Monto calculado en servidor a pagar", example = "100.00")
        BigDecimal monto,

        @Schema(description = "Moneda del pago", example = "PEN")
        String moneda,

        @Schema(description = "Proveedor de billetera digital", example = "YAPE")
        String proveedor,

        @Schema(description = "Número Yape de destino", example = "999888777")
        String numeroDestino,

        @Schema(description = "Nombre del titular receptor", example = "ReservaCanchas SAC")
        String titular,

        @Schema(description = "Código único de referencia para comprobación", example = "YAPE-RES35-A1B2C3")
        String codigoReferencia,

        @Schema(description = "Cadena EMV/Yape codificada en el QR")
        String qrPayload,

        @Schema(description = "Imagen PNG del código QR en formato Data URI Base64")
        String qrImagenBase64,

        @Schema(description = "Fecha y hora de expiración del QR")
        LocalDateTime expiraEn
) {}
