package it.govpay.pendenze.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import it.govpay.common.auth.GovpayPasswordEncoder;
import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.gde.GdeEventInfo;
import it.govpay.common.entity.DominioEntity;
import it.govpay.common.entity.TipoTributoEntity;
import it.govpay.common.entity.TipoVersamentoDominioEntity;
import it.govpay.common.entity.TipoVersamentoEntity;
import it.govpay.common.entity.TributoEntity;
import it.govpay.common.repository.ApplicazioneRepository;
import it.govpay.common.repository.DominioRepository;
import it.govpay.common.repository.TipoTributoRepository;
import it.govpay.common.repository.TipoVersamentoDominioRepository;
import it.govpay.common.repository.TipoVersamentoRepository;
import it.govpay.common.repository.TributoRepository;
import it.govpay.common.repository.UnitaOperativaRepository;
import it.govpay.pendenze.anagrafica.UnitaOperativaFixtures;
import it.govpay.pendenze.gde.PendenzeGdeService;
import it.govpay.pendenze.identificativo.IdentificatorePosizioneDebitoria;
import it.govpay.pendenze.repository.PosizioneDebitoriaRepository;

/**
 * Delega a operare per conto di altre applicazioni ({@code govpay.pendenze.delega.utenze}).
 *
 * <p>Il batch delegato ({@code BATCH-TRACCIATI}) e' un'applicazione {@code trusted} senza alcuna
 * ACL propria: i diritti e i controlli applicati sono sempre quelli dell'applicazione indicata da
 * {@code idA2A}. La pulizia e' esplicita (come in {@code PosizioneDebitoriaControllerTest}): la
 * creazione deve concludersi con una transazione reale.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "govpay.pendenze.delega.utenze[0]=BATCH-TRACCIATI")
class DelegaApplicazioniIntegrationTest {

    private static final String PASSWORD = "test-password";
    private static final String BATCH = "BATCH-TRACCIATI";
    private static final String DESTINATARIA = "A2A-DESTINATARIA";
    private static final String ALTRA = "A2A-ALTRA";
    private static final String COD_DOMINIO = "12345678901";

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private PendenzeGdeService pendenzeGdeService;
    @Autowired
    private ApplicazioneRepository applicazioneRepository;
    @Autowired
    private UtenzaRepository utenzaRepository;
    @Autowired
    private AclRepository aclRepository;
    @Autowired
    private GovpayPasswordEncoder passwordEncoder;
    @Autowired
    private DominioRepository dominioRepository;
    @Autowired
    private TipoVersamentoRepository tipoVersamentoRepository;
    @Autowired
    private TipoVersamentoDominioRepository tipoVersamentoDominioRepository;
    @Autowired
    private TipoTributoRepository tipoTributoRepository;
    @Autowired
    private TributoRepository tributoRepository;
    @Autowired
    private UnitaOperativaRepository unitaOperativaRepository;
    @Autowired
    private PosizioneDebitoriaRepository posizioneDebitoriaRepository;
    @Autowired
    private UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository;

    @BeforeEach
    void creaAnagrafiche() {
        DominioEntity dominio = dominioRepository.save(DominioEntity.builder()
                .codDominio(COD_DOMINIO)
                .ragioneSociale("Comune di Test")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .build());
        UnitaOperativaFixtures.salvaEc(unitaOperativaRepository, dominio);

        TipoVersamentoEntity tipoVersamento = nuovoTipoVersamento();
        tipoVersamentoRepository.save(tipoVersamento);
        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipoVersamento);
        override.setDominio(dominio);
        tipoVersamentoDominioRepository.save(override);

        TipoTributoEntity tipoTributo = new TipoTributoEntity();
        tipoTributo.setCodTributo("DIRITTI_SEGRETERIA");
        tipoTributo.setDescrizione("DIRITTI_SEGRETERIA");
        tipoTributoRepository.save(tipoTributo);
        TributoEntity tributo = new TributoEntity();
        tributo.setAbilitato(true);
        tributo.setDominio(dominio);
        tributo.setTipoTributo(tipoTributo);
        tributoRepository.save(tributo);

        // Il batch e' trusted e non ha nessuna ACL: non deve trasferire a nessuno ne' il flag ne' i diritti.
        creaApplicazione(BATCH, null, true, true, true);
        creaApplicazione(DESTINATARIA, "RW", false, true, true);
        creaApplicazione(ALTRA, "RW", true, true, true);
    }

    @AfterEach
    void pulisci() {
        posizioneDebitoriaRepository.deleteAll();
        utenzaTipoVersamentoRepository.deleteAll();
        tipoVersamentoDominioRepository.deleteAll();
        tipoVersamentoRepository.deleteAll();
        tributoRepository.deleteAll();
        tipoTributoRepository.deleteAll();
        unitaOperativaRepository.deleteAll();
        dominioRepository.deleteAll();
        applicazioneRepository.deleteAll();
        aclRepository.deleteAll();
        utenzaRepository.deleteAll();
    }

    @Test
    @DisplayName("il batch in elenco crea una posizione per conto di un'altra applicazione e la rilegge")
    void batchDelegatoCreaELeggePerContoDellaDestinataria() throws Exception {
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", DESTINATARIA)
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idA2A").value(DESTINATARIA));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{id}", DESTINATARIA,
                        IdentificatorePosizioneDebitoria.comporre(DESTINATARIA, COD_DOMINIO, "DOC-1"))
                        .with(httpBasic(BATCH, PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idA2A").value(DESTINATARIA));
    }

    @Test
    @DisplayName("un'applicazione non in elenco non opera per conto di altre, nemmeno con l'header di tracciabilita'")
    void applicazioneNonDelegataRifiutata() throws Exception {
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", DESTINATARIA)
                        .with(httpBasic(ALTRA, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-2")))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", DESTINATARIA)
                        .with(httpBasic(ALTRA, PASSWORD))
                        .header("GOVPAY-ON-BEHALF-OF", BATCH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-2")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("l'elenco non basta: l'applicazione destinataria deve avere il diritto di scrittura")
    void destinatariaSenzaDirittoDiScritturaRifiutata() throws Exception {
        creaApplicazione("A2A-SOLO-LETTURA", "R", false, true, true);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-SOLO-LETTURA")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-3")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("l'elenco non basta: l'utenza dell'applicazione destinataria deve essere abilitata")
    void destinatariaDisabilitataRifiutata() throws Exception {
        creaApplicazione("A2A-DISABILITATA", "RW", false, true, false);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-DISABILITATA")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-4")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("l'applicazione destinataria deve esistere")
    void destinatariaInesistente() throws Exception {
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-INESISTENTE")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-5")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("il flag trusted del batch non si trasferisce: la destinataria non trusted e non autorizzata al tipo e' rifiutata")
    void trustedDelBatchNonSiTrasferisce() throws Exception {
        creaApplicazione("A2A-LIMITATA", "RW", false, false, true);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-LIMITATA")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-6")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(
                        org.hamcrest.Matchers.containsString("non e' autorizzata alla gestione del tipo pendenza")));
    }

    @Test
    @DisplayName("nella v3 si applicano i limiti di dominio della destinataria, non quelli del batch")
    void limitiDiDominioDellaDestinatariaNellaV3() throws Exception {
        creaApplicazione("A2A-SENZA-DOMINIO", "RW", true, true, false, true);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-SENZA-DOMINIO")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpo("DOC-7")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(
                        org.hamcrest.Matchers.containsString("non e' autorizzata al dominio")));
    }

    @Test
    @DisplayName("l'evento distingue utenza autenticata, applicazione destinataria e operatore dichiarato")
    void eventoRegistraLeTreIdentita() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{id}", DESTINATARIA, "inesistente")
                        .with(httpBasic(BATCH, PASSWORD))
                        .header("GOVPAY-ON-BEHALF-OF", "mario.rossi"))
                .andExpect(status().isNotFound());

        GdeEventInfo evento = eventoInviato();
        assertThat(evento.getPrincipal()).isEqualTo(BATCH);
        assertThat(evento.getIdA2A()).isEqualTo(DESTINATARIA);
        assertThat(evento.getUtente()).isEqualTo("mario.rossi");
    }

    @Test
    @DisplayName("l'operatore dichiarato da un'utenza non delegata non entra nell'evento come utente")
    void operatoreDiUtenzaNonDelegataNonRegistrato() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{id}", ALTRA, "inesistente")
                        .with(httpBasic(ALTRA, PASSWORD))
                        .header("GOVPAY-ON-BEHALF-OF", "mario.rossi"))
                .andExpect(status().isNotFound());

        GdeEventInfo evento = eventoInviato();
        assertThat(evento.getPrincipal()).isEqualTo(ALTRA);
        assertThat(evento.getIdA2A()).isEqualTo(ALTRA);
        assertThat(evento.getUtente()).isNull();
    }

    @Test
    @DisplayName("la v2 segue le stesse regole: il batch crea per conto della destinataria, un'altra applicazione e' rifiutata")
    void delegaNellaV2() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", DESTINATARIA, "pend-v2-1")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoV2()))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", DESTINATARIA, "pend-v2-2")
                        .with(httpBasic(ALTRA, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoV2()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("nella v2 si applicano i limiti di dominio della destinataria, non il flag trusted del batch")
    void limitiDiDominioDellaDestinatariaNellaV2() throws Exception {
        creaApplicazione("A2A-SENZA-DOMINIO", "RW", false, true, false, true);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", "A2A-SENZA-DOMINIO", "pend-v2-3")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoV2()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(
                        org.hamcrest.Matchers.containsString("non e' autorizzata al dominio")));
        assertThat(posizioneDebitoriaRepository.count()).isZero();
    }

    @Test
    @DisplayName("il log HTTP riporta applicazione e operatore solo se a dichiararlo e' un'utenza delegata")
    void logHttpRiportaOperatoreSoloSeDelegata() throws Exception {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
                .getLogger(it.govpay.pendenze.web.RequestLoggingFilter.class);
        ch.qos.logback.classic.Level livello = logger.getLevel();
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        logger.setLevel(ch.qos.logback.classic.Level.INFO);
        appender.start();
        logger.addAppender(appender);
        try {
            mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{id}", DESTINATARIA, "inesistente")
                    .with(httpBasic(BATCH, PASSWORD)).header("GOVPAY-ON-BEHALF-OF", "mario.rossi"));
            mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{id}", ALTRA, "inesistente")
                    .with(httpBasic(ALTRA, PASSWORD)).header("GOVPAY-ON-BEHALF-OF", "luigi.verdi"));

            java.util.List<String> righe = appender.list.stream().map(e -> e.getFormattedMessage()).toList();
            assertThat(righe).anyMatch(r -> r.contains("principal=" + BATCH)
                    && r.contains("idA2A=" + DESTINATARIA) && r.contains("utente=mario.rossi"));
            assertThat(righe).anyMatch(r -> r.contains("principal=" + ALTRA) && r.contains("idA2A=" + ALTRA));
            assertThat(righe).noneMatch(r -> r.contains("luigi.verdi"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(livello);
        }
    }

    @Test
    @DisplayName("la v2 indica APP_000 per un'applicazione inesistente e APP_001 per una disabilitata")
    void codiciDellApplicazioneNellaV2() throws Exception {
        creaApplicazione("A2A-SPENTA", "RW", false, true, false);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", "A2A-INESISTENTE", "pend-v2-4")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoV2()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codice").value("APP_000"));
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", "A2A-SPENTA", "pend-v2-4")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoV2()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codice").value("APP_001"));
    }

    @Test
    @DisplayName("il batch riceve i dati dell'avviso nella risposta del PUT per conto della destinataria")
    void datiDellAvvisoPerContoDellaDestinataria() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", DESTINATARIA, "pend-v2-5")
                        .with(httpBasic(BATCH, PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoV2()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stato").value("NON_ESEGUITA"))
                .andExpect(jsonPath("$.qrcode").isNotEmpty())
                .andExpect(jsonPath("$.barcode").exists());
    }

    private GdeEventInfo eventoInviato() {
        ArgumentCaptor<GdeEventInfo> captor = ArgumentCaptor.forClass(GdeEventInfo.class);
        verify(pendenzeGdeService).inviaEventoAsync(captor.capture());
        return captor.getValue();
    }

    private void creaApplicazione(String codApplicazione, String diritti, boolean trusted, boolean tipiStar,
            boolean abilitata) {
        creaApplicazione(codApplicazione, diritti, trusted, tipiStar, true, abilitata);
    }

    private void creaApplicazione(String codApplicazione, String diritti, boolean trusted, boolean tipiStar,
            boolean dominiStar, boolean abilitata) {
        UtenzaEntity utenza = new UtenzaEntity();
        utenza.setPrincipal(codApplicazione);
        utenza.setPrincipalOriginale(codApplicazione);
        utenza.setAbilitato(abilitata);
        utenza.setAutorizzazioneTipiVersStar(tipiStar);
        utenza.setAutorizzazioneDominiStar(dominiStar);
        utenza.setPassword(passwordEncoder.encode(PASSWORD));
        utenza = utenzaRepository.save(utenza);

        if (diritti != null) {
            AclEntity acl = new AclEntity();
            acl.setServizio("API Pendenze");
            acl.setDiritti(diritti);
            acl.setIdUtenza(utenza.getId());
            aclRepository.save(acl);
        }

        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(codApplicazione)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(trusted)
                .idUtenza(utenza.getId())
                .build());
    }

    private static TipoVersamentoEntity nuovoTipoVersamento() {
        TipoVersamentoEntity tipoVersamento = new TipoVersamentoEntity();
        tipoVersamento.setCodTipoVersamento("DIRITTI_SEGRETERIA");
        tipoVersamento.setDescrizione("Diritti di segreteria");
        tipoVersamento.setAbilitato(true);
        tipoVersamento.setPagaTerzi(false);
        tipoVersamento.setBoAbilitato(false);
        tipoVersamento.setPagAbilitato(false);
        tipoVersamento.setAvvMailPromAvvAbilitato(false);
        tipoVersamento.setAvvMailPromRicAbilitato(false);
        tipoVersamento.setAvvMailPromScadAbilitato(false);
        tipoVersamento.setAvvAppIoPromAvvAbilitato(false);
        tipoVersamento.setAvvAppIoPromRicAbilitato(false);
        tipoVersamento.setAvvAppIoPromScadAbilitato(false);
        return tipoVersamento;
    }

    private static String corpoV2() {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "Diritti di segreteria",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": 16.00,
                  "voci": [ { "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(COD_DOMINIO);
    }

    private static String corpo(String codDocumento) {
        return """
                {
                  "codDocumento": "%s",
                  "idDominio": "%s",
                  "descrizione": "Diritti di segreteria",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y", "anagrafica": "Paola Ferrari" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "%s-UNICA",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "%s-UNICA_1", "importo": 16.00,
                                  "descrizione": "Diritti di segreteria", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """.formatted(codDocumento, COD_DOMINIO, codDocumento, codDocumento);
    }
}
