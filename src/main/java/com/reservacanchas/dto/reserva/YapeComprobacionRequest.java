package com.reservacanchas.dto.reserva;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Solicitud de comprobación de pago realizado por Yape")
public record YapeComprobacionRequest(
        @NotBlank(message = "El código de referencia es obligatorio")
        @Schema(description = "Código de referencia devuelto al generar el QR", example = "YAPE-RES35-A1B2C3")
        String codigoReferencia,

        @NotBlank(message = "El número de operación de Yape es obligatorio")
        @Schema(description = "Número de operación mostrado en el comprobante de Yape (en prueba: 123456 aprueba, 000000 rechaza, 999999 procesando)", example = "123456")
        String numeroOperacion
) {}
