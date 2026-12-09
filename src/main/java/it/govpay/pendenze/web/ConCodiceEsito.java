package it.govpay.pendenze.web;

import java.util.Optional;

/** Eccezione che puo' indicare il codice di esito del core corrispondente al rifiuto. */
public interface ConCodiceEsito {

    /** Il codice di esito, vuoto se il rifiuto non ne ha uno. */
    Optional<CodiceEsito> codiceEsito();
}
