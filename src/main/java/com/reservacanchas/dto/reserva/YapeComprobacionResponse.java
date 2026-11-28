package com.reservacanchas.dto.reserva;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Resultado de la comprobación de pago Yape")
public record YapeComprobacionResponse(
        @Schema(description = "ID de la reserva", example = "35")
        Long reservaId,

        @Schema(description = "Estado actualizado de la reserva", example = "CONFIRMADA")
        String estadoReserva,

        @Schema(description = "Estado del pago", example = "PAGADO")
        String estadoPago,

        @Schema(description = "Monto procesado", example = "100.00")
        BigDecimal monto,

        @Schema(description = "Número de operación validado", example = "123456")
        String numeroOperacion,

        @Schema(description = "Mensaje descriptivo del resultado")
        String mensaje
) {}
