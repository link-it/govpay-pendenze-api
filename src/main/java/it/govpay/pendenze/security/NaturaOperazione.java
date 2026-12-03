package it.govpay.pendenze.security;

/** Natura di un'operazione di scrittura, ai fini dell'autorizzazione sul tipo pendenza. */
public enum NaturaOperazione {

    /** Creazione o aggiornamento di dati: un'applicazione {@code trusted} e' esente dal tipo pendenza. */
    CREAZIONE_O_AGGIORNAMENTO_DATI(true),

    /** Cambio di stato (annullamento, ripristino, rimozione di un debitore): nessuna esenzione. */
    CAMBIO_DI_STATO(false);

    private final boolean trustedEsenteDalTipo;

    NaturaOperazione(boolean trustedEsenteDalTipo) {
        this.trustedEsenteDalTipo = trustedEsenteDalTipo;
    }

    boolean isTrustedEsenteDalTipo() {
        return trustedEsenteDalTipo;
    }
}
