package it.govpay.pendenze.security;

import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Service;

import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.entity.UnitaOperativaEntity;
import it.govpay.common.repository.UnitaOperativaRepository;
import it.govpay.pendenze.anagrafica.UnitaOperativaResolver;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.web.AccessoNegatoException;

/**
 * Autorizzazione dell'applicazione effettiva su dominio, unita' operativa e tipo pendenza nelle
 * scritture della v3. Il rifiuto e' un {@link AccessoNegatoException} (403).
 *
 * <ul>
 * <li>Dominio e unita' operativa: autorizzano il flag {@code autorizzazione_domini_star}, una riga
 * di {@code utenze_domini} sul dominio, o una riga sull'unita' operativa indicata. L'unita'
 * operativa assente equivale a quella con codice EC; se il dominio non la ha, serve il flag o la
 * riga sul dominio. Il flag {@code trusted} non esenta.</li>
 * <li>Tipo pendenza: autorizzano il flag {@code autorizzazione_tipi_vers_star} o una riga di
 * {@code utenze_tipo_vers}. Il flag {@code trusted} esenta secondo la {@link NaturaOperazione}.</li>
 * </ul>
 */
@Service
public class AutorizzazioneAmbiti {

    private final UtenzaRepository utenzaRepository;
    private final UtenzaDominioRepository utenzaDominioRepository;
    private final UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository;
    private final UnitaOperativaRepository unitaOperativaRepository;

    public AutorizzazioneAmbiti(UtenzaRepository utenzaRepository, UtenzaDominioRepository utenzaDominioRepository,
            UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository,
            UnitaOperativaRepository unitaOperativaRepository) {
        this.utenzaRepository = utenzaRepository;
        this.utenzaDominioRepository = utenzaDominioRepository;
        this.utenzaTipoVersamentoRepository = utenzaTipoVersamentoRepository;
        this.unitaOperativaRepository = unitaOperativaRepository;
    }

    public void verificaDominioEUnitaOperativa(ApplicazioneEntity applicazione, Long idDominio,
            Long idUnitaOperativa) {
        UtenzaEntity utenza = utenza(applicazione);
        if (Boolean.TRUE.equals(utenza.getAutorizzazioneDominiStar())) {
            return;
        }
        List<UtenzaDominioEntity> righe = utenzaDominioRepository.findByIdUtenza(utenza.getId());
        if (righe.stream().anyMatch(riga -> idDominio.equals(riga.getIdDominio()))) {
            return;
        }
        Long idUnitaEffettiva = idUnitaOperativa != null ? idUnitaOperativa : idUnitaOperativaEc(idDominio);
        if (idUnitaEffettiva != null && righe.stream().anyMatch(riga -> idUnitaEffettiva.equals(riga.getIdUo()))) {
            return;
        }
        throw new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                + "] non e' autorizzata al dominio [id:" + idDominio + "] per l'unita' operativa richiesta");
    }

    public void verificaTipiPendenza(ApplicazioneEntity applicazione, Collection<Long> idTipiVersamento,
            NaturaOperazione natura) {
        if (natura.isTrustedEsenteDalTipo() && Boolean.TRUE.equals(applicazione.getTrusted())) {
            return;
        }
        UtenzaEntity utenza = utenza(applicazione);
        if (Boolean.TRUE.equals(utenza.getAutorizzazioneTipiVersStar())) {
            return;
        }
        for (Long idTipoVersamento : idTipiVersamento.stream().distinct().toList()) {
            if (!utenzaTipoVersamentoRepository.existsByIdUtenzaAndIdTipoVersamento(utenza.getId(),
                    idTipoVersamento)) {
                throw new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                        + "] non e' autorizzata alla gestione del tipo pendenza [id:" + idTipoVersamento + "]");
            }
        }
    }

    /** Come {@link #verificaTipiPendenza}, sui tipi di pendenze esistenti. */
    public void verificaPendenze(ApplicazioneEntity applicazione, Collection<Pendenza> pendenze,
            NaturaOperazione natura) {
        verificaTipiPendenza(applicazione, pendenze.stream().map(Pendenza::getIdTipoVersamento).toList(), natura);
    }

    private UtenzaEntity utenza(ApplicazioneEntity applicazione) {
        return utenzaRepository.findById(applicazione.getIdUtenza())
                .orElseThrow(() -> new AccessoNegatoException("l'applicazione [" + applicazione.getCodApplicazione()
                        + "] non ha un'utenza valida"));
    }

    private Long idUnitaOperativaEc(Long idDominio) {
        return unitaOperativaRepository
                .findByCodUoAndDominioId(UnitaOperativaResolver.COD_UNITA_OPERATIVA_EC, idDominio)
                .map(UnitaOperativaEntity::getId)
                .orElse(null);
    }
}
