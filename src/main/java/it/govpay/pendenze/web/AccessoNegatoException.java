package it.govpay.pendenze.web;

import java.util.Optional;

/**
 * Sollevata quando le credenziali della richiesta sono valide ma il chiamante non ha il
 * permesso per l'operazione richiesta — a differenza di 401 (nessuna autenticazione o
 * credenziali non valide, gestito dal filtro di govpay-common-auth). Tutti mappati su 403:
 * <ul>
 * <li>l'applicazione autenticata non coincide con l'{@code idA2A} indicato nel path — v2 la
 * applica su ogni operazione che prende {@code idA2A} (rifiuto esplicito,
 * {@code AutorizzazioneUtils}/{@code EsitoOperazione.APP_002} in
 * {@code wars/api-pendenze/.../v2/controller/PendenzeController.java} del monorepo legacy);</li>
 * <li>l'applicazione autenticata non ha il diritto ACL richiesto sul servizio "API Pendenze"
 * (vedi {@link it.govpay.pendenze.security.AclAuthorizer});</li>
 * <li>l'applicazione non e' autorizzata al dominio, all'unita' operativa o al tipo pendenza;</li>
 * <li>l'utenza autenticata (credenziali valide, {@code abilitato=true}) non e' associata a
 * nessuna {@code ApplicazioneEntity}: e' una condizione di dato reale (configurazione
 * incompleta), non un errore di programmazione — vedi Javadoc di
 * {@link it.govpay.pendenze.security.CurrentApplicazioneService#get}.</li>
 * </ul>
 */
public class AccessoNegatoException extends RuntimeException implements ConCodiceEsito {

    private static final long serialVersionUID = 1L;

    private CodiceEsito codiceEsito;

    public AccessoNegatoException(String messaggio) {
        super(messaggio);
    }

    public AccessoNegatoException(String messaggio, CodiceEsito codiceEsito) {
        super(messaggio);
        this.codiceEsito = codiceEsito;
    }

    @Override
    public Optional<CodiceEsito> codiceEsito() {
        return Optional.ofNullable(codiceEsito);
    }
}
