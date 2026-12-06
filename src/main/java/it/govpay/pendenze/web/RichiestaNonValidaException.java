package it.govpay.pendenze.web;

import java.util.Optional;

import it.govpay.pendenze.exception.ValidazioneNonSuperataException;

/** {@link ValidazioneNonSuperataException} con il codice di esito del core. */
public class RichiestaNonValidaException extends ValidazioneNonSuperataException implements ConCodiceEsito {

    private static final long serialVersionUID = 1L;

    private final CodiceEsito codiceEsito;

    public RichiestaNonValidaException(String messaggio, CodiceEsito codiceEsito) {
        super(messaggio);
        this.codiceEsito = codiceEsito;
    }

    @Override
    public Optional<CodiceEsito> codiceEsito() {
        return Optional.ofNullable(codiceEsito);
    }
}
