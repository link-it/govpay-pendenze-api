package it.govpay.pendenze.v2.pendenza;

import java.util.List;

import org.springframework.stereotype.Component;

import it.govpay.pendenze.web.CodiceEsito;
import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.entity.DominioEntity;
import it.govpay.common.entity.UnitaOperativaEntity;
import it.govpay.common.repository.DominioRepository;
import it.govpay.common.repository.UnitaOperativaRepository;
import it.govpay.pendenze.security.UtenzaDominioEntity;
import it.govpay.pendenze.security.UtenzaDominioRepository;
import it.govpay.pendenze.security.UtenzaEntity;
import it.govpay.pendenze.security.UtenzaRepository;
import it.govpay.pendenze.security.UtenzaTipoVersamentoRepository;
import it.govpay.pendenze.web.AccessoNegatoException;

/**
 * Autorizzazione dell'applicazione sulle scritture della v2. Il rifiuto e' un
 * {@link AccessoNegatoException} (403). Le regole non sono quelle della v3, vedi
 * {@link it.govpay.pendenze.security.AutorizzazioneAmbiti}.
 *
 * <ul>
 * <li>PUT, dominio e unita' operativa della richiesta: il flag {@code trusted} non esenta.
 * Autorizzano il flag {@code autorizzazione_domini_star} o una riga sul dominio intero. Con
 * l'unita' operativa indicata autorizza anche la riga su quel codice, {@code EC} compreso; con
 * l'unita' operativa omessa autorizza una riga su una qualsiasi unita' del dominio.</li>
 * <li>PUT, tipo pendenza: il flag {@code trusted} esenta.</li>
 * <li>PATCH, dominio e tipo della pendenza salvata: il flag {@code trusted} non esenta, e per il
 * dominio basta una riga su una sua unita' operativa.</li>
 * </ul>
 */
@Component
public class AutorizzazionePendenzaV2 {

    private final UtenzaRepository utenzaRepository;
    private final UtenzaDominioRepository utenzaDominioRepository;
    private final UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository;
    private final DominioRepository dominioRepository;
    private final UnitaOperativaRepository unitaOperativaRepository;

    public AutorizzazionePendenzaV2(UtenzaRepository utenzaRepository,
            UtenzaDominioRepository utenzaDominioRepository,
            UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository, DominioRepository dominioRepository,
            UnitaOperativaRepository unitaOperativaRepository) {
        this.utenzaRepository = utenzaRepository;
        this.utenzaDominioRepository = utenzaDominioRepository;
        this.utenzaTipoVersamentoRepository = utenzaTipoVersamentoRepository;
        this.dominioRepository = dominioRepository;
        this.unitaOperativaRepository = unitaOperativaRepository;
    }

    /**
     * Dominio e unita' operativa ricevuti in un PUT, verificati sui codici della richiesta: senza
     * il flag "tutti", un dominio inesistente e' rifiutato.
     */
    public void verificaPut(ApplicazioneEntity applicazione, String codDominio, String codUnitaOperativa) {
        UtenzaEntity utenza = utenza(applicazione);
        if (Boolean.TRUE.equals(utenza.getAutorizzazioneDominiStar())) {
            return;
        }
        boolean autorizzata = dominioRepository.findByCodDominio(codDominio)
                .map(DominioEntity::getId)
                .map(idDominio -> {
                    List<UtenzaDominioEntity> righe = utenzaDominioRepository.findByIdUtenza(utenza.getId());
                    return rigaSulDominioIntero(righe, idDominio)
                            || unitaAutorizzate(righe, idDominio).stream()
                                    .anyMatch(uo -> codUnitaOperativa == null
                                            || codUnitaOperativa.equals(uo.getCodUo()));
                })
                .orElse(false);
        if (!autorizzata) {
            throw new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                    + "] non e' autorizzata al dominio [" + codDominio + "]"
                    + (codUnitaOperativa == null ? "" : " per l'unita' operativa [" + codUnitaOperativa + "]"));
        }
    }

    /** Tipo pendenza di un PUT. */
    public void verificaTipoPut(ApplicazioneEntity applicazione, Long idTipoVersamento) {
        if (!Boolean.TRUE.equals(applicazione.getTrusted())) {
            verificaTipo(applicazione, utenza(applicazione), idTipoVersamento);
        }
    }

    /** Dominio e tipo pendenza della pendenza salvata, per un PATCH. */
    public void verificaPatch(ApplicazioneEntity applicazione, Long idDominio, Long idTipoVersamento) {
        UtenzaEntity utenza = utenza(applicazione);
        if (!Boolean.TRUE.equals(utenza.getAutorizzazioneDominiStar())) {
            List<UtenzaDominioEntity> righe = utenzaDominioRepository.findByIdUtenza(utenza.getId());
            if (!rigaSulDominioIntero(righe, idDominio) && unitaAutorizzate(righe, idDominio).isEmpty()) {
                throw new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                        + "] non e' autorizzata al dominio [id:" + idDominio + "]");
            }
        }
        verificaTipo(applicazione, utenza, idTipoVersamento);
    }

    private void verificaTipo(ApplicazioneEntity applicazione, UtenzaEntity utenza, Long idTipoVersamento) {
        if (!Boolean.TRUE.equals(utenza.getAutorizzazioneTipiVersStar())
                && !utenzaTipoVersamentoRepository.existsByIdUtenzaAndIdTipoVersamento(utenza.getId(),
                        idTipoVersamento)) {
            throw new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                    + "] non e' autorizzata alla gestione del tipo pendenza [id:" + idTipoVersamento + "]",
                    CodiceEsito.VER_022);
        }
    }

    private UtenzaEntity utenza(ApplicazioneEntity applicazione) {
        return utenzaRepository.findById(applicazione.getIdUtenza())
                .orElseThrow(() -> new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                        + "] non ha un'utenza valida"));
    }

    private static boolean rigaSulDominioIntero(List<UtenzaDominioEntity> righe, Long idDominio) {
        return righe.stream().anyMatch(riga -> idDominio.equals(riga.getIdDominio()));
    }

    /** Le unita' operative del dominio su cui l'utenza ha una riga. */
    private List<UnitaOperativaEntity> unitaAutorizzate(List<UtenzaDominioEntity> righe, Long idDominio) {
        return righe.stream()
                .filter(riga -> riga.getIdUo() != null)
                .flatMap(riga -> unitaOperativaRepository.findById(riga.getIdUo()).stream())
                .filter(uo -> idDominio.equals(uo.getDominio().getId()))
                .toList();
    }
}
