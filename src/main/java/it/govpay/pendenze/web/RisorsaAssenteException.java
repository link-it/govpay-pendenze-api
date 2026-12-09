package it.govpay.pendenze.web;

import java.util.Optional;

import it.govpay.pendenze.exception.RisorsaNonTrovataException;

/** {@link RisorsaNonTrovataException} con il codice di esito del core. */
public class RisorsaAssenteException extends RisorsaNonTrovataException implements ConCodiceEsito {

    private static final long serialVersionUID = 1L;

    private final CodiceEsito codiceEsito;

    public RisorsaAssenteException(String messaggio, CodiceEsito codiceEsito) {
        super(messaggio);
        this.codiceEsito = codiceEsito;
    }

    @Override
    public Optional<CodiceEsito> codiceEsito() {
        return Optional.ofNullable(codiceEsito);
    }
}
