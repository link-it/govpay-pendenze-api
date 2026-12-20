package it.govpay.pendenze.v2.pendenza;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.entity.DominioEntity;
import it.govpay.common.repository.ApplicazioneRepository;
import it.govpay.common.repository.DominioRepository;
import it.govpay.common.repository.IbanAccreditoRepository;
import it.govpay.common.repository.TipoVersamentoDominioRepository;
import it.govpay.common.repository.TributoRepository;
import it.govpay.common.repository.UnitaOperativaRepository;
import it.govpay.pendenze.entity.OpzionePagamento;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.PosizioneDebitoria;
import it.govpay.pendenze.entity.Debitore;
import it.govpay.pendenze.entity.PdDebitore;
import it.govpay.pendenze.entity.VocePendenza;
import it.govpay.pendenze.model.StatoPagamento;
import it.govpay.pendenze.model.StatoPendenza;
import it.govpay.pendenze.model.StatoVocePendenza;
import it.govpay.pendenze.model.TipoRiferimentoVocePendenza;
import it.govpay.pendenze.model.TipoSoggetto;
import it.govpay.pendenze.model.TipologiaOpzionePagamento;

class PendenzaV2MapperTest {

    private static final Long ID_APPLICAZIONE = 10L;
    private static final Long ID_DOMINIO = 20L;

    private final ApplicazioneRepository applicazioneRepository = mock(ApplicazioneRepository.class);
    private final DominioRepository dominioRepository = mock(DominioRepository.class);
    private final UnitaOperativaRepository unitaOperativaRepository = mock(UnitaOperativaRepository.class);
    private final TipoVersamentoDominioRepository tipoVersamentoDominioRepository =
            mock(TipoVersamentoDominioRepository.class);
    private final TributoRepository tributoRepository = mock(TributoRepository.class);
    private final IbanAccreditoRepository ibanAccreditoRepository = mock(IbanAccreditoRepository.class);
    private final PendenzaV2Mapper mapper = new PendenzaV2Mapper(applicazioneRepository, dominioRepository,
            unitaOperativaRepository, tipoVersamentoDominioRepository, tributoRepository, ibanAccreditoRepository,
            java.time.Clock.systemDefaultZone());

    private void confAnagraficaBase() {
        ApplicazioneEntity applicazione = new ApplicazioneEntity();
        applicazione.setCodApplicazione("A2A-PROVA");
        when(applicazioneRepository.findById(eq(ID_APPLICAZIONE))).thenReturn(Optional.of(applicazione));

        DominioEntity dominio = new DominioEntity();
        dominio.setCodDominio("12345678901");
        dominio.setRagioneSociale("Comune di Prova");
        when(dominioRepository.findById(eq(ID_DOMINIO))).thenReturn(Optional.of(dominio));
    }

    private static VocePendenza voceEntrata() {
        VocePendenza voce = new VocePendenza();
        voce.setIdVocePendenza("voce-1");
        voce.setImporto(10.01);
        voce.setDescrizione("TARI 2026 saldo");
        voce.setIndice(1);
        voce.setStato(StatoVocePendenza.NON_ESEGUITO);
        voce.setIdIbanAccredito(55L);
        voce.setTipoContabilita(it.govpay.common.entity.TipoContabilita.CAPITOLO);
        voce.setCodiceContabilita("CAP-123");
        return voce;
    }

    private static Pendenza pendenzaBase(StatoPendenza stato, StatoPagamento statoPagamento, boolean anomalo) {
        PosizioneDebitoria posizione = new PosizioneDebitoria();
        posizione.setCodDocumento("DOC-REALE-1");
        posizione.setDescrizione("Sanzione CdS n. abc00000");
        Debitore soggetto = new Debitore();
        soggetto.setTipo(TipoSoggetto.F);
        soggetto.setIdentificativo("RSSMRA80A01H501U");
        soggetto.setAnagrafica("Mario Rossi");
        PdDebitore pdDebitore = new PdDebitore();
        pdDebitore.setDebitore(soggetto);
        posizione.addPdDebitore(pdDebitore);

        OpzionePagamento opzione = new OpzionePagamento();
        opzione.setTipologia(TipologiaOpzionePagamento.PIANO_RATEALE);
        pdDebitore.addOpzionePagamento(opzione);

        Pendenza pendenza = new Pendenza();
        pendenza.setIdApplicazione(ID_APPLICAZIONE);
        pendenza.setIdDominio(ID_DOMINIO);
        pendenza.setIdPendenza("pend-1");
        pendenza.setImporto(10.01);
        pendenza.setNumeroRata(2);
        pendenza.setDataCreazione(OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        pendenza.setStato(stato);
        pendenza.setStatoPagamento(statoPagamento);
        pendenza.setAnomalo(anomalo);
        pendenza.setCausaleVersamento("Causale di prova");
        pendenza.addVocePendenza(voceEntrata());
        opzione.addPendenza(pendenza);
        return pendenza;
    }

    @Test
    @DisplayName("mappa i campi principali: stato ESEGUITO+INCASSATO -> INCASSATA, documento rateale, soggetto, voce, causale in chiaro")
    void mappaCampiPrincipali() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.ESEGUITO, StatoPagamento.INCASSATO, false);

        var dto = mapper.toDto(entity, List.of(), List.of());

        assertThat(dto.getIdA2A()).isEqualTo("A2A-PROVA");
        assertThat(dto.getIdPendenza()).isEqualTo("pend-1");
        assertThat(dto.getDominio().getIdDominio()).isEqualTo("12345678901");
        assertThat(dto.getDominio().getRagioneSociale()).isEqualTo("Comune di Prova");
        assertThat(dto.getStato()).isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.INCASSATA);
        assertThat(dto.getCausale()).isEqualTo("Causale di prova");
        assertThat(dto.getSoggettoPagatore().getIdentificativo()).isEqualTo("RSSMRA80A01H501U");
        assertThat(dto.getDocumento().getIdentificativo()).isEqualTo("DOC-REALE-1");
        assertThat(dto.getDocumento().getDescrizione()).isEqualTo("Sanzione CdS n. abc00000");
        assertThat(dto.getDocumento().getRata()).isEqualTo(2);
        assertThat(dto.getDocumento().getSoglia()).isNull();
        assertThat(dto.getVoci()).hasSize(1);
        assertThat(dto.getVoci().get(0).getIbanAccredito()).isNull(); // repository non configurato in questo test
        assertThat(dto.getTipo()).isEqualTo(it.govpay.pendenze.v2.api.model.TipoPendenzaTipologia.DOVUTO);
    }

    /**
     * Dalla patch 3.10.0 del core {@code versamenti.causale_versamento} e' testo in chiaro: la
     * causale esce cosi' com'e', anche quando somiglia al vecchio formato {@code "01 <base64>"}.
     */
    @ParameterizedTest
    @ValueSource(strings = { "Più però perché città", "Diritti € 10,00 «saldo»", "01 VEFSSSAyMDI2" })
    @DisplayName("la causale in chiaro esce invariata nel dettaglio e nell'indice")
    void causaleInChiaroInvariata(String causale) {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        entity.setCausaleVersamento(causale);

        assertThat(mapper.toDto(entity, List.of(), List.of()).getCausale()).isEqualTo(causale);
        assertThat(mapper.toIndexDto(entity).getCausale()).isEqualTo(causale);
    }

    @Test
    @DisplayName("un documento sintetizzato dalla migrazione (prefisso MIGR-) non viene mai mostrato")
    void documentoSintetizzatoOmesso() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        entity.getOpzionePagamento().getPosizioneDebitoria().setCodDocumento("MIGR-42");

        var dto = mapper.toDto(entity, List.of(), List.of());

        assertThat(dto.getDocumento()).isNull();
    }

    @Test
    @DisplayName("ANNULLATO -> ANNULLATA, ma anomalo=true prevale sempre su qualunque altro stato")
    void anomaloPrevaleSuAnnullato() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.ANNULLATO, StatoPagamento.NON_PAGATO, true);

        var dto = mapper.toDto(entity, List.of(), List.of());

        assertThat(dto.getStato()).isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.ANOMALA);
    }

    @Test
    @DisplayName("NON_ESEGUITO con dataScadenza nel passato -> SCADUTA, altrimenti NON_ESEGUITA")
    void nonEseguitoScadutaOMeno() {
        confAnagraficaBase();
        Pendenza passata = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        passata.setDataScadenza(OffsetDateTime.now().minusDays(1));
        assertThat(mapper.toDto(passata, List.of(), List.of()).getStato())
                .isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.SCADUTA);

        Pendenza futura = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        futura.setDataScadenza(OffsetDateTime.now().plusDays(1));
        assertThat(mapper.toDto(futura, List.of(), List.of()).getStato())
                .isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.NON_ESEGUITA);
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "pendenza {0}, opzione {1} -> {2}")
    @org.junit.jupiter.params.provider.CsvSource(nullValues = "-", value = {
            "10,  -,  10",
            "10,  3,  3",
            "3,   10, 3",
            "-,   3,  3",
            "-,   -,  -" })
    @DisplayName("dataScadenza di dettaglio ed elenco: la prima tra pendenza e opzione")
    void dataScadenzaEffettiva(Integer giorniPendenza, Integer giorniOpzione, Integer giorniAttesi) {
        confAnagraficaBase();
        java.time.LocalDate oggi = java.time.LocalDate.now();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        entity.setDataScadenza(giorniPendenza == null ? null : OffsetDateTime.now().plusDays(giorniPendenza));
        entity.getOpzionePagamento().setDataScadenza(giorniOpzione == null ? null : oggi.plusDays(giorniOpzione));
        java.time.LocalDate attesa = giorniAttesi == null ? null : oggi.plusDays(giorniAttesi);

        assertThat(mapper.toDto(entity, List.of(), List.of()).getDataScadenza()).isEqualTo(attesa);
        assertThat(mapper.toIndexDto(entity).getDataScadenza()).isEqualTo(attesa);
    }

    @Test
    @DisplayName("NON_ESEGUITO con la sola opzione di pagamento scaduta -> SCADUTA; scadenza dell'opzione "
            + "di oggi -> NON_ESEGUITA; la scadenza della pendenza non scaduta non annulla quella dell'opzione")
    void nonEseguitoScadutaPerLaScadenzaDellOpzione() {
        confAnagraficaBase();
        Pendenza opzioneScaduta = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        opzioneScaduta.getOpzionePagamento().setDataScadenza(java.time.LocalDate.now().minusDays(1));
        assertThat(mapper.toDto(opzioneScaduta, List.of(), List.of()).getStato())
                .isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.SCADUTA);

        Pendenza opzioneDiOggi = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        opzioneDiOggi.getOpzionePagamento().setDataScadenza(java.time.LocalDate.now());
        assertThat(mapper.toDto(opzioneDiOggi, List.of(), List.of()).getStato())
                .isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.NON_ESEGUITA);

        Pendenza pendenzaFuturaOpzionePassata = pendenzaBase(StatoPendenza.NON_ESEGUITO,
                StatoPagamento.NON_PAGATO, false);
        pendenzaFuturaOpzionePassata.setDataScadenza(OffsetDateTime.now().plusDays(30));
        pendenzaFuturaOpzionePassata.getOpzionePagamento().setDataScadenza(java.time.LocalDate.now().minusDays(1));
        assertThat(mapper.toDto(pendenzaFuturaOpzionePassata, List.of(), List.of()).getStato())
                .isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.SCADUTA);
    }

    @Test
    @DisplayName("segnalazioni: formato legacy \"codice#descrizione|...\" decodificato in piu' elementi")
    void segnalazioniDecodificate() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        entity.setAnomalie("0013#Pagamento rendicontato senza RPT|0099#Altra segnalazione");

        var dto = mapper.toDto(entity, List.of(), List.of());

        assertThat(dto.getSegnalazioni()).hasSize(2);
        assertThat(dto.getSegnalazioni().get(0).getCodice()).isEqualTo("0013");
        assertThat(dto.getSegnalazioni().get(0).getDescrizione()).isEqualTo("Pagamento rendicontato senza RPT");
        assertThat(dto.getSegnalazioni().get(1).getCodice()).isEqualTo("0099");
    }

    @Test
    @DisplayName("documento con opzione SOLUZIONE_UNICA_ENTRO riporta la soglia con giorni")
    void documentoConSogliaEntro() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        entity.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        entity.getOpzionePagamento().setGiorni(5);

        var dto = mapper.toDto(entity, List.of(), List.of());

        assertThat(dto.getDocumento().getSoglia().getTipo())
                .isEqualTo(it.govpay.pendenze.v2.api.model.TipoSogliaVincoloPagamento.ENTRO);
        assertThat(dto.getDocumento().getSoglia().getGiorni()).isEqualTo(5);
        assertThat(dto.getDocumento().getRata()).isNull();
    }

    @Test
    @DisplayName("voce BOLLO riporta tipoBollo/hashDocumento/provinciaResidenza, non codEntrata/ibanAccredito")
    void voceBollo() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        VocePendenza bollo = new VocePendenza();
        bollo.setIdVocePendenza("voce-bollo");
        bollo.setImporto(16.00);
        bollo.setDescrizione("Marca da bollo digitale");
        bollo.setIndice(2);
        bollo.setTipoBollo("01");
        bollo.setHashDocumento("aGFzaA==");
        bollo.setProvinciaResidenza("RM");
        entity.addVocePendenza(bollo);

        var dto = mapper.toDto(entity, List.of(), List.of());

        var voceDto = dto.getVoci().stream().filter(v -> "voce-bollo".equals(v.getIdVocePendenza())).findFirst()
                .orElseThrow();
        assertThat(voceDto.getTipoBollo().getValue()).isEqualTo("01");
        assertThat(voceDto.getHashDocumento()).isEqualTo("aGFzaA==");
        assertThat(voceDto.getProvinciaResidenza()).isEqualTo("RM");
        assertThat(voceDto.getCodEntrata()).isNull();
        assertThat(voceDto.getIbanAccredito()).isNull();
    }

    @Test
    @DisplayName("allegati: nome/tipo/descrizione dall'entity, contenuto come URL /allegati/{id}")
    void allegatiMappatiConUrlContenuto() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.NON_ESEGUITO, StatoPagamento.NON_PAGATO, false);
        AllegatoEntity allegato = new AllegatoEntity();
        allegato.setId(42L);
        allegato.setNome("determina.pdf");
        allegato.setTipo("application/pdf");
        allegato.setDescrizione("Determina di accertamento");

        var dto = mapper.toDto(entity, List.of(), List.of(allegato));

        assertThat(dto.getAllegati()).hasSize(1);
        var allegatoDto = dto.getAllegati().get(0);
        assertThat(allegatoDto.getNome()).isEqualTo("determina.pdf");
        assertThat(allegatoDto.getTipo()).isEqualTo("application/pdf");
        assertThat(allegatoDto.getDescrizione()).isEqualTo("Determina di accertamento");
        assertThat(allegatoDto.getContenuto()).isEqualTo("/allegati/42");
    }

    @Test
    @DisplayName("toIndexDto: stessi campi core di toDto, ma rpp/pagamenti sono URL filtrati per idA2A+idPendenza")
    void toIndexDtoUrlRppEPagamenti() {
        confAnagraficaBase();
        Pendenza entity = pendenzaBase(StatoPendenza.ESEGUITO, StatoPagamento.INCASSATO, false);

        var dto = mapper.toIndexDto(entity);

        assertThat(dto.getIdA2A()).isEqualTo("A2A-PROVA");
        assertThat(dto.getIdPendenza()).isEqualTo("pend-1");
        assertThat(dto.getStato()).isEqualTo(it.govpay.pendenze.v2.api.model.StatoPendenza.INCASSATA);
        assertThat(dto.getRpp()).isEqualTo("/rpp?idA2A=A2A-PROVA&idPendenza=pend-1");
        assertThat(dto.getPagamenti()).isEqualTo("/pagamenti?idA2A=A2A-PROVA&idPendenza=pend-1");
    }
}
