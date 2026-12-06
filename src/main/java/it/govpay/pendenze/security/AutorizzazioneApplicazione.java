package it.govpay.pendenze.security;

import java.util.function.Consumer;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import it.govpay.pendenze.web.CodiceEsito;
import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.repository.ApplicazioneRepository;
import it.govpay.pendenze.web.AccessoNegatoException;
import it.govpay.pendenze.web.AnagraficaNonTrovataException;

/**
 * Risolve l'applicazione effettiva di una richiesta con {@code idA2A} nel percorso e ne verifica
 * i diritti sul servizio "API Pendenze".
 *
 * <p>L'applicazione effettiva e' quella autenticata quando coincide con {@code idA2A}. Se non
 * coincide, lo e' l'applicazione indicata da {@code idA2A} solo quando il principal autenticato
 * e' tra le utenze di {@link DelegaProperties}; in ogni altro caso la richiesta e' rifiutata
 * (403). I diritti si valutano sempre sull'utenza dell'applicazione effettiva, mai su quella
 * del chiamante delegato.</p>
 *
 * <p>Con la delega l'applicazione indicata deve esistere e avere l'utenza abilitata: essere
 * nell'elenco non evita questi controlli.</p>
 */
@Service
@EnableConfigurationProperties(DelegaProperties.class)
public class AutorizzazioneApplicazione {

    private final CurrentApplicazioneService currentApplicazioneService;
    private final AclAuthorizer aclAuthorizer;
    private final DelegaProperties delega;
    private final ApplicazioneRepository applicazioneRepository;
    private final UtenzaRepository utenzaRepository;

    public AutorizzazioneApplicazione(CurrentApplicazioneService currentApplicazioneService,
            AclAuthorizer aclAuthorizer, DelegaProperties delega, ApplicazioneRepository applicazioneRepository,
            UtenzaRepository utenzaRepository) {
        this.currentApplicazioneService = currentApplicazioneService;
        this.aclAuthorizer = aclAuthorizer;
        this.delega = delega;
        this.applicazioneRepository = applicazioneRepository;
        this.utenzaRepository = utenzaRepository;
    }

    /** Richiede il diritto di lettura su "API Pendenze" per l'applicazione effettiva di {@code idA2A}. */
    @Transactional(readOnly = true)
    public ApplicazioneEntity autorizzaLettura(String idA2A) {
        return autorizza(idA2A, aclAuthorizer::richiedeLettura);
    }

    /** Richiede il diritto di scrittura su "API Pendenze" per l'applicazione effettiva di {@code idA2A}. */
    @Transactional(readOnly = true)
    public ApplicazioneEntity autorizzaScrittura(String idA2A) {
        return autorizza(idA2A, aclAuthorizer::richiedeScrittura);
    }

    private ApplicazioneEntity autorizza(String idA2A, Consumer<UtenzaEntity> verificaDiritto) {
        ApplicazioneEntity corrente = currentApplicazioneService.get();
        ApplicazioneEntity effettiva = risolviEffettiva(corrente, idA2A);
        UtenzaEntity utenza = utenzaRepository.findById(effettiva.getIdUtenza())
                .orElseThrow(() -> new AccessoNegatoException("l'applicazione [" + effettiva.getCodApplicazione()
                        + "] non ha un'utenza valida"));
        if (effettiva != corrente && !Boolean.TRUE.equals(utenza.getAbilitato())) {
            throw new AccessoNegatoException("l'applicazione [" + effettiva.getCodApplicazione()
                    + "] indicata da idA2A non e' abilitata", CodiceEsito.APP_001);
        }
        verificaDiritto.accept(utenza);
        return effettiva;
    }

    private ApplicazioneEntity risolviEffettiva(ApplicazioneEntity corrente, String idA2A) {
        if (corrente.getCodApplicazione().equals(idA2A)) {
            return corrente;
        }
        if (!delega.autorizza(principalCorrente())) {
            // L'applicazione non coincide con idA2A e non e' delegata: lancia 403.
            currentApplicazioneService.verificaIdA2A(idA2A);
        }
        return applicazioneRepository.findByCodApplicazione(idA2A)
                .orElseThrow(() -> new AnagraficaNonTrovataException(
                        "nessuna applicazione con idA2A [" + idA2A + "]", CodiceEsito.APP_000));
    }

    private static String principalCorrente() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }
}
