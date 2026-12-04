package com.reservacanchas.service.impl;

import com.reservacanchas.dto.reserva.PagoRequest;
import com.reservacanchas.model.Pago;
import com.reservacanchas.model.PagoTarjeta;
import com.reservacanchas.model.Reserva;
import com.reservacanchas.model.enums.EstadoPago;
import com.reservacanchas.model.pago.PagoFactory;
import com.reservacanchas.service.PagoService;
import com.reservacanchas.service.pago.IPasarelaPago;
import com.reservacanchas.service.pago.ResultadoPasarela;
import com.reservacanchas.service.pago.SolicitudPasarela;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class PagoServiceImpl implements PagoService {

    private final PagoFactory pagoFactory;
    private final IPasarelaPago pasarelaPago;

    @Autowired
    public PagoServiceImpl(PagoFactory pagoFactory, @Autowired(required = false) IPasarelaPago pasarelaPago) {
        this.pagoFactory = pagoFactory;
        this.pasarelaPago = pasarelaPago;
    }

    public PagoServiceImpl(PagoFactory pagoFactory) {
        this(pagoFactory, null);
    }

    @Override
    public Pago procesarPago(Reserva reserva, PagoRequest request) {
        Pago pago = pagoFactory.crear(request, reserva);

        if (pago instanceof PagoTarjeta tarjeta && pasarelaPago != null) {
            SolicitudPasarela solicitud = new SolicitudPasarela(
                    tarjeta.getUltimosCuatro(),
                    tarjeta.getMarca(),
                    tarjeta.getMonto(),
                    "PEN",
                    "Reserva #" + (reserva != null ? reserva.getId() : "")
            );
            ResultadoPasarela resultado = pasarelaPago.procesar(solicitud);
            switch (resultado.estado()) {
                case APROBADO -> {
                    tarjeta.setReferencia(resultado.transaccionId());
                    tarjeta.confirmar();
                }
                case PROCESANDO -> {
                    tarjeta.setReferencia(resultado.transaccionId());
                    tarjeta.setEstado(EstadoPago.PENDIENTE);
                }
                case RECHAZADO -> {
                    tarjeta.marcarFallido();
                    throw new IllegalArgumentException("Pago rechazado por pasarela: " + resultado.mensaje());
                }
            }
        } else {
            boolean procesado = pago.procesar();
            if (!procesado) {
                throw new IllegalArgumentException("El pago no pudo ser procesado");
            }
        }

        reserva.agregarPago(pago);
        return pago;
    }
}
