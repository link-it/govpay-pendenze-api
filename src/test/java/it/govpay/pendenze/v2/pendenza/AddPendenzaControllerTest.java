package it.govpay.pendenze.v2.pendenza;

import it.govpay.pendenze.service.PosizioneDebitoriaService;
import org.springframework.test.web.servlet.ResultActions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.hamcrest.Matchers.blankOrNullString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.sun.net.httpserver.HttpServer;

import it.govpay.common.auth.GovpayPasswordEncoder;
import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.entity.DominioEntity;
import it.govpay.common.entity.IbanAccreditoEntity;
import it.govpay.common.entity.TipoTributoEntity;
import it.govpay.common.entity.TipoVersamentoDominioEntity;
import it.govpay.common.entity.TipoVersamentoEntity;
import it.govpay.common.entity.TributoEntity;
import it.govpay.common.entity.UnitaOperativaEntity;
import it.govpay.common.repository.ApplicazioneRepository;
import it.govpay.common.repository.DominioRepository;
import it.govpay.common.repository.IbanAccreditoRepository;
import it.govpay.common.repository.TipoTributoRepository;
import it.govpay.common.repository.TipoVersamentoDominioRepository;
import it.govpay.common.repository.TipoVersamentoRepository;
import it.govpay.common.repository.TributoRepository;
import it.govpay.common.repository.UnitaOperativaRepository;
import it.govpay.pendenze.anagrafica.UnitaOperativaFixtures;
import it.govpay.pendenze.entity.OpzionePagamento;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.PosizioneDebitoria;
import it.govpay.pendenze.entity.Debitore;
import it.govpay.pendenze.identificativo.IdentificatorePosizioneDebitoria;
import it.govpay.pendenze.model.StatoPendenza;
import it.govpay.pendenze.model.TipologiaOpzionePagamento;
import it.govpay.pendenze.repository.PendenzaRepository;
import it.govpay.pendenze.repository.PosizioneDebitoriaRepository;
import it.govpay.pendenze.repository.RptRepository;
import it.govpay.pendenze.security.AclEntity;
import it.govpay.pendenze.security.AclRepository;
import it.govpay.pendenze.security.UtenzaEntity;
import it.govpay.pendenze.security.UtenzaRepository;

/**
 * Verifica {@code PUT /v2/pendenze/{idA2A}/{idPendenza}} ({@code addPendenza}) a livello di
 * integrazione (contesto Spring completo, DB H2 con lo schema reale) — stesso impianto di
 * {@link PendenzaV2ControllerTest}/{@code it.govpay.pendenze.posizionedebitoria.PosizioneDebitoriaControllerTest},
 * duplicato in una classe propria per isolare il fixture del microservizio govpay-stampe (un
 * server HTTP embedded, vedi {@link #avviaStampeStub()}), non condiviso dagli altri test di
 * questo package.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AddPendenzaControllerTest.BasicAuthDiDefaultConfig.class)
class AddPendenzaControllerTest {

    private static final String PRINCIPAL = "A2A-TEST";
    private static final String PASSWORD = "test-password";
    private static final String ID_DOMINIO = "12345678901";

    @TestConfiguration
    static class BasicAuthDiDefaultConfig {
        @Bean
        MockMvcBuilderCustomizer basicAuthDiDefaultCustomizer() {
            return builder -> builder.defaultRequest(
                    MockMvcRequestBuilders.get("/").with(httpBasic(PRINCIPAL, PASSWORD)));
        }
    }

    /** Stub minimale (JDK {@link HttpServer}, nessuna dipendenza di test aggiuntiva) del
     *  microservizio govpay-stampe: risponde a {@code POST /standard} con pochi byte fissi,
     *  solo per verificare che {@code addPendenza} propaghi un {@code pdf} non vuoto quando
     *  {@code stampaAvviso=true} — non e' un PDF valido, il contenuto esatto non e'
     *  rilevante per questa classe di test (nessun parsing lato GovPay). */
    private static HttpServer stampeStub;
    private static final byte[] FINTO_PDF = "%PDF-finto-per-test".getBytes(StandardCharsets.UTF_8);
    private static final java.util.concurrent.atomic.AtomicInteger CHIAMATE_STAMPE =
            new java.util.concurrent.atomic.AtomicInteger();

    @BeforeAll
    static void avviaStampeStub() throws IOException {
        stampeStub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        stampeStub.createContext("/standard", exchange -> {
            CHIAMATE_STAMPE.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "application/pdf");
            exchange.sendResponseHeaders(200, FINTO_PDF.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(FINTO_PDF);
            }
        });
        stampeStub.start();
    }

    @AfterAll
    static void fermaStampeStub() {
        stampeStub.stop(0);
    }

    @DynamicPropertySource
    static void registraBaseUrlStampe(DynamicPropertyRegistry registry) {
        registry.add("app.stampe.base-url",
                () -> "http://localhost:" + stampeStub.getAddress().getPort());
    }

    @Autowired
    private MockMvc mockMvc;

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
    private PendenzaRepository pendenzaRepository;

    @Autowired
    private PosizioneDebitoriaService posizioneDebitoriaService;

    @Autowired
    private RptRepository rptRepository;

    @Autowired
    private AllegatoRepository allegatoRepository;

    @Autowired
    private IbanAccreditoRepository ibanAccreditoRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Long idApplicazione;
    private Long idDominio;

    /**
     * Ogni chiamata a un repository Spring Data apre e chiude la propria transazione
     * (default di {@code SimpleJpaRepository}): l'entity restituita e' gia' "detached"
     * quando il metodo ritorna, quindi leggere qui una collezione/proxy LAZY
     * (es. {@code Pendenza.getOpzionePagamento()}) solleverebbe
     * {@code LazyInitializationException}. Usato SOLO per le asserzioni di questa classe di
     * test, mai per avvolgere la chiamata {@code mockMvc.perform(...)} stessa: avvolgere
     * anche quella maschererebbe un eventuale bug reale di confine transazionale nel
     * controller/mapper sotto test (stesso principio di "nessun {@code @Transactional} di
     * classe" documentato in {@link PendenzaV2ControllerTest}).
     */
    private <T> T inTransazioneDiLettura(java.util.function.Supplier<T> azione) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template.execute(status -> azione.get());
    }

    @BeforeEach
    void creaAnagrafiche() {
        UtenzaEntity utenza = new UtenzaEntity();
        utenza.setPrincipal(PRINCIPAL);
        utenza.setPrincipalOriginale(PRINCIPAL);
        utenza.setAbilitato(true);
        utenza.setAutorizzazioneTipiVersStar(true);
        utenza.setAutorizzazioneDominiStar(true);
        utenza.setPassword(passwordEncoder.encode(PASSWORD));
        utenza = utenzaRepository.save(utenza);

        AclEntity acl = new AclEntity();
        acl.setServizio("API Pendenze");
        acl.setDiritti("RW");
        acl.setIdUtenza(utenza.getId());
        aclRepository.save(acl);

        ApplicazioneEntity applicazione = applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(PRINCIPAL)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(utenza.getId())
                .build());
        idApplicazione = applicazione.getId();

        DominioEntity dominio = dominioRepository.save(DominioEntity.builder()
                .codDominio(ID_DOMINIO)
                .ragioneSociale("Comune di Test")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .build());
        idDominio = dominio.getId();
        UnitaOperativaFixtures.salvaEc(unitaOperativaRepository, dominio);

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
        tipoVersamentoRepository.save(tipoVersamento);

        TipoTributoEntity tipoTributo = new TipoTributoEntity();
        tipoTributo.setCodTributo("DIRITTI_SEGRETERIA");
        tipoTributo.setDescrizione("Diritti di segreteria");
        tipoTributoRepository.save(tipoTributo);

        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipoVersamento);
        override.setDominio(dominio);
        tipoVersamentoDominioRepository.save(override);

        TributoEntity tributo = new TributoEntity();
        tributo.setAbilitato(true);
        tributo.setDominio(dominio);
        tributo.setTipoTributo(tipoTributo);
        tributoRepository.save(tributo);
    }

    @AfterEach
    void pulisci() {
        allegatoRepository.deleteAll();
        rptRepository.deleteAll();
        posizioneDebitoriaRepository.deleteAll();
        unitaOperativaRepository.deleteAll();
        tipoVersamentoDominioRepository.deleteAll();
        tipoVersamentoRepository.deleteAll();
        tributoRepository.deleteAll();
        tipoTributoRepository.deleteAll();
        ibanAccreditoRepository.deleteAll();
        dominioRepository.deleteAll();
        applicazioneRepository.deleteAll();
        aclRepository.deleteAll();
        utenzaRepository.deleteAll();
    }

    private String corpoBase(String causale, double importo, String idVocePendenza) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, idVocePendenza, importo);
    }

    private ResultActions putPendenza(String idPendenza, String corpo) throws Exception {
        return mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, idPendenza)
                .contentType(MediaType.APPLICATION_JSON).content(corpo));
    }

    private String conCampi(String corpo, String campi) {
        return corpo.replaceFirst("\\{", "{ " + campi + ",");
    }

    private Pendenza leggi(String idPendenza) {
        return inTransazioneDiLettura(() -> pendenzaRepository
                .findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(idApplicazione, idPendenza)
                .orElseThrow());
    }

    @Test
    @DisplayName("sendAbilitato e sendNav sulla pendenza: persistiti e restituiti in lettura; se omesso in "
            + "aggiornamento resta il NAV salvato, con sendAbilitato false il NAV e' azzerato")
    void sendAbilitatoESendNavSullaPendenza() throws Exception {
        String base = corpoBase("send", 16.00, "voce-send-1");
        putPendenza("pend-send-1", conCampi(base, "\"sendAbilitato\": true, \"sendNav\": \"999999999999999999\""))
                .andExpect(status().isCreated());
        org.junit.jupiter.api.Assertions.assertEquals("999999999999999999", leggi("pend-send-1").getSendNav());

        putPendenza("pend-send-1", conCampi(base, "\"sendAbilitato\": true")).andExpect(status().isOk());
        org.junit.jupiter.api.Assertions.assertEquals("999999999999999999", leggi("pend-send-1").getSendNav());

        mockMvc.perform(get("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-send-1"))
                .andExpect(jsonPath("$.sendAbilitato").value(true))
                .andExpect(jsonPath("$.sendNav").value("999999999999999999"));

        putPendenza("pend-send-1", base).andExpect(status().isOk());
        org.junit.jupiter.api.Assertions.assertNull(leggi("pend-send-1").getSendNav());
        org.junit.jupiter.api.Assertions.assertFalse(leggi("pend-send-1").isSendAbilitato());
    }

    @Test
    @DisplayName("sendNav senza sendAbilitato, di formato errato o uguale al numero avviso: 400")
    void sendNavNonValidoRestituisce400() throws Exception {
        String base = corpoBase("send", 16.00, "voce-send-ko");
        putPendenza("pend-send-ko1", conCampi(base, "\"sendNav\": \"999999999999999999\""))
                .andExpect(status().isBadRequest());
        putPendenza("pend-send-ko2", conCampi(base, "\"sendAbilitato\": true, \"sendNav\": \"12\""))
                .andExpect(status().isBadRequest());
        putPendenza("pend-send-ko3", conCampi(base, "\"sendAbilitato\": true, \"numeroAvviso\": "
                + "\"100000000000000910\", \"sendNav\": \"100000000000000910\""))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("cambiare il sendNav toglie la quota SEND gia' acquisita")
    void cambiareSendNavTogliLaQuotaSend() throws Exception {
        String base = corpoBase("send", 16.00, "voce-send-q");
        putPendenza("pend-send-q", conCampi(base, "\"sendAbilitato\": true")).andExpect(status().isCreated());
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(stato -> {
            posizioneDebitoriaService.registraImportoSend(PRINCIPAL, "pend-send-q", 5.0,
                    java.time.OffsetDateTime.now());
            return null;
        });
        org.junit.jupiter.api.Assertions.assertEquals(5.0, leggi("pend-send-q").getSendImportoTotale());

        putPendenza("pend-send-q", conCampi(base, "\"sendAbilitato\": true, \"sendNav\": \"999999999999999999\""))
                .andExpect(status().isOk());

        org.junit.jupiter.api.Assertions.assertNull(leggi("pend-send-q").getSendImportoTotale());
    }

    @Test
    @DisplayName("dataPubblicazione futura: la pendenza e' NON_PUBBLICATA in lettura e nel filtro di ricerca, "
            + "NON_ESEGUITA non la comprende")
    void dataPubblicazioneFuturaRendeLaPendenzaNonPubblicata() throws Exception {
        String data = java.time.LocalDate.now().plusDays(3).toString();
        putPendenza("pend-pubb-1", conCampi(corpoBase("pubb", 16.00, "voce-pubb-1"),
                "\"dataPubblicazione\": \"" + data + "\"")).andExpect(status().isCreated());
        putPendenza("pend-pubb-2", corpoBase("subito", 16.00, "voce-pubb-2")).andExpect(status().isCreated());

        mockMvc.perform(get("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pubb-1"))
                .andExpect(jsonPath("$.stato").value("NON_PUBBLICATA"))
                .andExpect(jsonPath("$.dataPubblicazione").value(data));
        mockMvc.perform(get("/v2/pendenze").queryParam("stato", "NON_PUBBLICATA"))
                .andExpect(jsonPath("$.numRisultati").value(1));
        mockMvc.perform(get("/v2/pendenze").queryParam("stato", "NON_ESEGUITA"))
                .andExpect(jsonPath("$.numRisultati").value(1))
                .andExpect(jsonPath("$.risultati[0].idPendenza").value("pend-pubb-2"));
    }

    @Test
    @DisplayName("la lettura v3 espone NON_PUBBLICATA per una pendenza non eseguita con pubblicazione futura")
    void letturaV3EsponeNonPubblicata() throws Exception {
        putPendenza("pend-pubb-v3a", conCampi(corpoBase("pubb", 16.00, "voce-pubb-v3a"),
                "\"dataPubblicazione\": \"" + java.time.LocalDate.now().plusDays(3) + "\"")).andExpect(status().isCreated());
        putPendenza("pend-pubb-v3b", corpoBase("subito", 16.00, "voce-pubb-v3b")).andExpect(status().isCreated());

        mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pubb-v3a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stato").value("NON_PUBBLICATA"));
        mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pubb-v3b"))
                .andExpect(jsonPath("$.stato").value("NON_ESEGUITO"));
    }

    @Test
    @DisplayName("seconda soglia complementare con pubblicazione e scadenza anticipate: si valida lo stato finale")
    void aggiuntaDellaSogliaComplementareConDataPubblicazioneDiversa() throws Exception {
        java.time.LocalDate oggi = java.time.LocalDate.now();
        putPendenza("pend-pubb-so1", conCampi(corpoConSoglia("ridotta", 70.00, "voce-pubb-so1", "DOC-PUBB-SO", "ENTRO", 5),
                "\"dataPubblicazione\": \"" + oggi.plusDays(5) + "\", \"dataScadenza\": \"" + oggi.plusDays(6) + "\""))
                .andExpect(status().isCreated());

        putPendenza("pend-pubb-so2", conCampi(corpoConSoglia("intera", 100.00, "voce-pubb-so2", "DOC-PUBB-SO", "OLTRE", 5),
                "\"dataPubblicazione\": \"" + oggi.plusDays(1) + "\", \"dataScadenza\": \"" + oggi.plusDays(2) + "\""))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pubb-so2"))
                .andExpect(jsonPath("$.dataPubblicazione").value(oggi.plusDays(1).toString()));
    }

    @Test
    @DisplayName("PUT che anticipa insieme pubblicazione e scadenza: si valida lo stato finale, non la data salvata")
    void aggiornamentoCoordinatoDiPubblicazioneEScadenza() throws Exception {
        String base = corpoBase("pubb", 16.00, "voce-pubb-coord");
        java.time.LocalDate oggi = java.time.LocalDate.now();
        putPendenza("pend-pubb-coord", conCampi(base, "\"dataPubblicazione\": \"" + oggi.plusDays(5)
                + "\", \"dataScadenza\": \"" + oggi.plusDays(6) + "\"")).andExpect(status().isCreated());

        putPendenza("pend-pubb-coord", conCampi(base, "\"dataPubblicazione\": \"" + oggi.plusDays(1)
                + "\", \"dataScadenza\": \"" + oggi.plusDays(2) + "\"")).andExpect(status().isOk());

        mockMvc.perform(get("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pubb-coord"))
                .andExpect(jsonPath("$.dataPubblicazione").value(oggi.plusDays(1).toString()));
    }

    @Test
    @DisplayName("dataPubblicazione oltre i giorni massimi, o non antecedente alla scadenza: 400; "
            + "futura su una posizione gia' pubblicata: 400")
    void dataPubblicazioneNonValidaRestituisce400() throws Exception {
        String base = corpoBase("pubb", 16.00, "voce-pubb-ko");
        putPendenza("pend-pubb-ko1", conCampi(base, "\"dataPubblicazione\": \""
                + java.time.LocalDate.now().plusDays(30) + "\"")).andExpect(status().isBadRequest());
        putPendenza("pend-pubb-ko2", conCampi(base, "\"dataPubblicazione\": \""
                + java.time.LocalDate.now().plusDays(3) + "\", \"dataScadenza\": \""
                + java.time.LocalDate.now().plusDays(3) + "\"")).andExpect(status().isBadRequest());

        putPendenza("pend-pubb-ko3", base).andExpect(status().isCreated());
        putPendenza("pend-pubb-ko3", conCampi(base, "\"dataPubblicazione\": \""
                + java.time.LocalDate.now().plusDays(2) + "\"")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("creazione senza 'documento': sintetizza un documento e crea un'opzione SOLUZIONE_UNICA (201)")
    void creaSenzaDocumentoSintetizzaSoluzioneUnica() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-su-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("pagamento senza documento", 16.00, "voce-su-1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idDominio").value(ID_DOMINIO))
                .andExpect(jsonPath("$.numeroAvviso").value(not(blankOrNullString())));

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-su-1").orElseThrow();
            OpzionePagamento opzione = pendenza.getOpzionePagamento();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.SOLUZIONE_UNICA,
                    opzione.getTipologia());
            PosizioneDebitoria posizione = opzione.getPosizioneDebitoria();
            // UUID senza trattini (32 hex), nessun prefisso "MIGR-" (riservato alla migrazione).
            org.junit.jupiter.api.Assertions.assertEquals(32, posizione.getCodDocumento().length());
            org.junit.jupiter.api.Assertions.assertFalse(posizione.getCodDocumento().contains("-"));
            return null;
        });
    }

    @Test
    @DisplayName("creazione con soggettoPagatore.cellulare: persistito su Debitore (campo aggiunto, "
            + "2026-10-27 — in precedenza scartato silenziosamente, gap noto)")
    void creaConCellulareDelSoggettoLoPersiste() throws Exception {
        String corpo = """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "test cellulare",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi",
                                         "cellulare": "+39 000-1234567" },
                  "importo": 16.00,
                  "voci": [ { "idVocePendenza": "voce-cellulare", "importo": 16.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-cellulare-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-cellulare-1").orElseThrow();
            Debitore soggetto = pendenza.getOpzionePagamento().getPdDebitore().getDebitore();
            org.junit.jupiter.api.Assertions.assertEquals("+39 000-1234567", soggetto.getCellulare());
            return null;
        });
    }

    @Test
    @DisplayName("creazione con documento+rata=1: crea un'opzione PIANO_RATEALE (201)")
    void creaConDocumentoERataUnoCreaPianoRateale() throws Exception {
        String corpo = corpoConDocumento("pagamento rateale", 10.00, "voce-pr-1", "DOC-PR-1", 1);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pr-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-pr-1").orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.PIANO_RATEALE,
                    pendenza.getOpzionePagamento().getTipologia());
            org.junit.jupiter.api.Assertions.assertEquals(1, pendenza.getNumeroRata());
            org.junit.jupiter.api.Assertions.assertEquals("DOC-PR-1",
                    pendenza.getOpzionePagamento().getPosizioneDebitoria().getCodDocumento());
            return null;
        });
    }

    @Test
    @DisplayName("seconda chiamata con documento+rata=2 sullo stesso documento: si aggiunge alla stessa opzione")
    void secondaRataSiAggiungeAllaStessaOpzione() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pr-2a")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumento("rata 1", 10.00, "voce-pr-2a", "DOC-PR-2", 1)))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-pr-2b")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumento("rata 2", 10.00, "voce-pr-2b", "DOC-PR-2", 2)))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-PR-2")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(1, posizione.getOpzioniPagamento().size());
            OpzionePagamento opzione = posizione.getOpzioniPagamento().get(0);
            org.junit.jupiter.api.Assertions.assertEquals(2, opzione.getPendenze().size());
            return null;
        });
    }

    @Test
    @DisplayName("una seconda rata con 'documento.descrizione' diversa sovrascrive quella della posizione "
            + "esistente (decisione del committente del 2026-10-27: vince l'ultima, non resta piu' fissata alla "
            + "creazione)")
    void secondaRataConDescrizioneDiversaSovrascriveQuellaDellaPosizione() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-descr-1a")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumentoEDescrizione("rata 1", 10.00, "voce-descr-1a", "DOC-DESCR-1",
                        "descrizione originale", 1)))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-descr-1b")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumentoEDescrizione("rata 2", 10.00, "voce-descr-1b", "DOC-DESCR-1",
                        "descrizione aggiornata", 2)))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-DESCR-1")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals("descrizione aggiornata", posizione.getDescrizione());
            return null;
        });
    }

    @Test
    @DisplayName("un secondo PUT sulla STESSA pendenza (aggiornamento) con causale diversa e nessun 'documento' "
            + "sovrascrive la descrizione della posizione (sintetica) con la nuova causale")
    void aggiornamentoStessaPendenzaConCausaleDiversaSovrascriveDescrizionePosizioneSintetica() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-descr-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("causale originale", 10.00, "voce-descr-2")))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-descr-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("causale aggiornata", 10.00, "voce-descr-2")))
                .andExpect(status().isOk());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository
                    .findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(idApplicazione, "pend-descr-2")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals("causale aggiornata",
                    pendenza.getOpzionePagamento().getPosizioneDebitoria().getDescrizione());
            return null;
        });
    }

    /** Stesso corpo di {@link #corpoConDocumento}, con una {@code documento.descrizione} parametrica. */
    private String corpoConDocumentoEDescrizione(String causale, double importo, String idVocePendenza,
            String identificativo, String descrizioneDocumento, int rata) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "documento": { "identificativo": "%s", "descrizione": "%s", "rata": %s },
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, identificativo, descrizioneDocumento, rata,
                idVocePendenza, importo);
    }

    @Test
    @DisplayName("creazione con documento+soglia ENTRO: crea un'opzione SOLUZIONE_UNICA_ENTRO (201), giorni dalla soglia")
    void creaConDocumentoESogliaEntroCreaSoluzioneUnicaEntro() throws Exception {
        String corpo = corpoConSoglia("sanzione ridotta", 70.00, "voce-entro-1", "DOC-ENTRO-1", "ENTRO", 5);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-entro-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-entro-1").orElseThrow();
            OpzionePagamento opzione = pendenza.getOpzionePagamento();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO,
                    opzione.getTipologia());
            org.junit.jupiter.api.Assertions.assertEquals(5, opzione.getGiorni());
            return null;
        });
    }

    @Test
    @DisplayName("creazione con documento+soglia OLTRE: crea un'opzione SOLUZIONE_UNICA_OLTRE (201)")
    void creaConDocumentoESogliaOltreCreaSoluzioneUnicaOltre() throws Exception {
        String corpo = corpoConSoglia("sanzione intera", 100.00, "voce-oltre-1", "DOC-OLTRE-1", "OLTRE", 5);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-oltre-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-oltre-1").orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE,
                    pendenza.getOpzionePagamento().getTipologia());
            return null;
        });
    }

    @Test
    @DisplayName("creazione con documento+soglia RIDOTTO (violazione CdS): crea un'opzione SOLUZIONE_UNICA_RIDOTTO "
            + "(201), 'giorni' ignorato anche se presente nel body")
    void creaConDocumentoESogliaRidottoCreaSoluzioneUnicaRidottoIgnorandoGiorni() throws Exception {
        String corpo = corpoConSoglia("sanzione CdS ridotta", 70.00, "voce-ridotto-1", "DOC-RIDOTTO-1", "RIDOTTO", 5);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-ridotto-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-ridotto-1").orElseThrow();
            OpzionePagamento opzione = pendenza.getOpzionePagamento();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO,
                    opzione.getTipologia());
            org.junit.jupiter.api.Assertions.assertNull(opzione.getGiorni());
            return null;
        });
    }

    @Test
    @DisplayName("creazione con documento+soglia SCONTATO (violazione CdS): crea un'opzione SOLUZIONE_UNICA_SCONTATO "
            + "(201)")
    void creaConDocumentoESogliaScontatoCreaSoluzioneUnicaScontato() throws Exception {
        String corpo = corpoConSoglia("sanzione CdS scontata", 100.00, "voce-scontato-1", "DOC-SCONTATO-1",
                "SCONTATO", 5);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-scontato-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-scontato-1").orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO,
                    pendenza.getOpzionePagamento().getTipologia());
            return null;
        });
    }

    @Test
    @DisplayName("seconda soglia complementare (OLTRE) sullo stesso documento (prima ENTRO): completa la coppia "
            + "aggiungendo una SECONDA opzione, invece di 400")
    void secondaSogliaOltreSuDocumentoEntroCompletaLaCoppia() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-coppia-eo-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConSoglia("sanzione ridotta", 70.00, "voce-coppia-eo-1", "DOC-COPPIA-EO", "ENTRO", 5)))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-coppia-eo-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConSoglia("sanzione intera", 100.00, "voce-coppia-eo-2", "DOC-COPPIA-EO", "OLTRE", 5)))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-COPPIA-EO")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(2, posizione.getOpzioniPagamento().size());
            var tipologie = posizione.getOpzioniPagamento().stream()
                    .map(OpzionePagamento::getTipologia).collect(java.util.stream.Collectors.toSet());
            org.junit.jupiter.api.Assertions.assertEquals(
                    java.util.Set.of(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO,
                            TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE),
                    tipologie);
            posizione.getOpzioniPagamento()
                    .forEach(o -> org.junit.jupiter.api.Assertions.assertEquals(1, o.getPendenze().size()));
            return null;
        });
    }

    @Test
    @DisplayName("una TERZA soglia sullo stesso documento (coppia ENTRO/OLTRE gia' completa): 400")
    void terzaSogliaSuCoppiaGiaCompletaRestituisce400() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-coppia-eo3-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConSoglia("sanzione ridotta", 70.00, "voce-coppia-eo3-1", "DOC-COPPIA-EO3", "ENTRO", 5)))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-coppia-eo3-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConSoglia("sanzione intera", 100.00, "voce-coppia-eo3-2", "DOC-COPPIA-EO3", "OLTRE", 5)))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-coppia-eo3-3")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConSoglia("sanzione in piu'", 50.00, "voce-coppia-eo3-3", "DOC-COPPIA-EO3", "ENTRO", 10)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("un documento con PIU' di un'opzione (creato dalla v3-nativa, non da questo wrapper) accetta "
            + "comunque una nuova pendenza se una sola delle opzioni ha la tipologia richiesta")
    void documentoV3NativoConPiuOpzioniTrovaQuellaCompatibile() throws Exception {
        String creazione = """
                {
                  "codDocumento": "DOC-MULTI-1",
                  "idDominio": "%s",
                  "descrizione": "documento con piu' opzioni",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "RSSMRA80A01H501U" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pend-multi-su",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 10.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-multi-su",
                                  "importo": 10.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """.formatted(ID_DOMINIO);
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", PRINCIPAL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(creazione))
                .andExpect(status().isCreated());

        String secondaOpzione = """
                [ { "identificativoDebitore": "RSSMRA80A01H501U", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA_ENTRO",
                  "giorni": 5,
                  "pendenze": [ {
                    "idPendenza": "pend-multi-entro",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 70.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-multi-entro",
                                "importo": 70.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", PRINCIPAL,
                IdentificatorePosizioneDebitoria.comporre(PRINCIPAL, ID_DOMINIO, "DOC-MULTI-1"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(secondaOpzione))
                .andExpect(status().isCreated());

        // Il documento ha ora 2 opzioni (SOLUZIONE_UNICA, SOLUZIONE_UNICA_ENTRO): una richiesta
        // v2 senza 'rata'/'soglia' (-> SOLUZIONE_UNICA) non e' piu' rifiutata per il solo fatto
        // che il documento ne ha piu' di una, perche' esattamente una corrisponde.
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-multi-nuova")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumentoSenzaRata("terza pendenza sul documento", 10.00, "voce-multi-nuova",
                        "DOC-MULTI-1")))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-MULTI-1")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(2, posizione.getOpzioniPagamento().size());
            OpzionePagamento soluzioneUnica = posizione.getOpzioniPagamento().stream()
                    .filter(o -> o.getTipologia() == TipologiaOpzionePagamento.SOLUZIONE_UNICA).findFirst()
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(2, soluzioneUnica.getPendenze().size());
            OpzionePagamento entro = posizione.getOpzioniPagamento().stream()
                    .filter(o -> o.getTipologia() == TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO).findFirst()
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(1, entro.getPendenze().size());
            return null;
        });
    }

    @Test
    @DisplayName("un documento con DUE opzioni della STESSA tipologia (creato dalla v3-nativa): riferimento "
            + "ambiguo, 400 invece di scegliere arbitrariamente")
    void documentoV3NativoConDueOpzioniDellaStessaTipologiaRestituisce400Ambiguo() throws Exception {
        String creazione = """
                {
                  "codDocumento": "DOC-MULTI-2",
                  "idDominio": "%s",
                  "descrizione": "documento con due opzioni della stessa tipologia",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "RSSMRA80A01H501U" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pend-ambig-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 10.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-ambig-1",
                                  "importo": 10.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """.formatted(ID_DOMINIO);
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", PRINCIPAL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(creazione))
                .andExpect(status().isCreated());

        String secondaOpzione = """
                [ { "identificativoDebitore": "RSSMRA80A01H501U", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pend-ambig-2",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 10.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-ambig-2",
                                "importo": 10.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", PRINCIPAL,
                IdentificatorePosizioneDebitoria.comporre(PRINCIPAL, ID_DOMINIO, "DOC-MULTI-2"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(secondaOpzione))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-ambig-nuova")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumentoSenzaRata("terza pendenza ambigua", 10.00, "voce-ambig-nuova",
                        "DOC-MULTI-2")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("documento.soglia RIDOTTO senza 'giorni' nel body: 201 (non e' un valore ammesso per questa "
            + "tipologia, non e' richiesto)")
    void creaConDocumentoESogliaRidottoSenzaGiorniNelBodyRestituisce201() throws Exception {
        String corpo = corpoConSogliaSenzaGiorni("sanzione CdS ridotta", 70.00, "voce-ridotto-ng-1",
                "DOC-RIDOTTO-NG-1", "RIDOTTO");
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-ridotto-ng-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                    idApplicazione, "pend-ridotto-ng-1").orElseThrow();
            OpzionePagamento opzione = pendenza.getOpzionePagamento();
            org.junit.jupiter.api.Assertions.assertEquals(TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO,
                    opzione.getTipologia());
            org.junit.jupiter.api.Assertions.assertNull(opzione.getGiorni());
            return null;
        });
    }

    @Test
    @DisplayName("documento.soglia ENTRO senza 'giorni' nel body: 400 (obbligatorio per questa tipologia)")
    void creaConDocumentoESogliaEntroSenzaGiorniNelBodyRestituisce400() throws Exception {
        String corpo = corpoConSogliaSenzaGiorni("sanzione ridotta", 70.00, "voce-entro-ng-1", "DOC-ENTRO-NG-1",
                "ENTRO");
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-entro-ng-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("documento.rata e documento.soglia insieme nello stesso body: 400")
    void rataESogliaInsiemeRestituisce400() throws Exception {
        String corpo = corpoConRataESoglia("non valido", 10.00, "voce-rata-soglia", "DOC-RATA-SOGLIA", 1, "ENTRO", 5);
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-rata-soglia")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("update di una pendenza NON_ESEGUITO esistente: 200, non 201")
    void updatePendenzaNonEseguitaRestituisce200() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-upd-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-upd-1")))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-upd-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("aggiornata", 20.00, "voce-upd-1")))
                .andExpect(status().isOk());

        Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                idApplicazione, "pend-upd-1").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(20.00, pendenza.getImporto());
    }

    @Test
    @DisplayName("update su una pendenza gia' ESEGUITA: 409")
    void updatePendenzaEseguitaRestituisce409() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-eseg-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-eseg-1")))
                .andExpect(status().isCreated());

        Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                idApplicazione, "pend-eseg-1").orElseThrow();
        pendenza.setStato(StatoPendenza.ESEGUITO);
        pendenzaRepository.save(pendenza);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-eseg-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("tentativo di aggiornamento", 20.00, "voce-eseg-1")))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("documento a soluzione unica: la rata 1 crea il piano rateale alternativo e la rata 2 vi si accoda")
    void pianoRatealeAggiuntoAllaSoluzioneUnica() throws Exception {
        putPendenza("pend-alt-1u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-1u", "DOC-ALT-1"))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-1a", corpoConDocumento("rata 1", 10.00, "voce-alt-1a", "DOC-ALT-1", 1))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-1b", corpoConDocumento("rata 2", 10.00, "voce-alt-1b", "DOC-ALT-1", 2))
                .andExpect(status().isCreated());

        verificaOpzioni("DOC-ALT-1", java.util.Map.of(TipologiaOpzionePagamento.SOLUZIONE_UNICA, 1,
                TipologiaOpzionePagamento.PIANO_RATEALE, 2));
    }

    @Test
    @DisplayName("documento con piano rateale: una pendenza senza rata crea la soluzione unica alternativa")
    void soluzioneUnicaAggiuntaAlPianoRateale() throws Exception {
        putPendenza("pend-alt-2a", corpoConDocumento("rata 1", 10.00, "voce-alt-2a", "DOC-ALT-2", 1))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-2b", corpoConDocumento("rata 2", 10.00, "voce-alt-2b", "DOC-ALT-2", 2))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-2u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-2u", "DOC-ALT-2"))
                .andExpect(status().isCreated());

        verificaOpzioni("DOC-ALT-2", java.util.Map.of(TipologiaOpzionePagamento.SOLUZIONE_UNICA, 1,
                TipologiaOpzionePagamento.PIANO_RATEALE, 2));
    }

    @Test
    @DisplayName("piano rateale aggiunto a un documento esistente: la prima rata deve essere 1 (400)")
    void pianoRatealeAggiuntoCheNonParteDaUnoRestituisce400() throws Exception {
        putPendenza("pend-alt-3u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-3u", "DOC-ALT-3"))
                .andExpect(status().isCreated());

        putPendenza("pend-alt-3b", corpoConDocumento("rata 2", 10.00, "voce-alt-3b", "DOC-ALT-3", 2))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString(
                        "documento.rata [2] non valida: per un piano rateale nuovo la prima rata deve essere 1")));

        verificaOpzioni("DOC-ALT-3", java.util.Map.of(TipologiaOpzionePagamento.SOLUZIONE_UNICA, 1));
    }

    @Test
    @DisplayName("soglie insieme a soluzione unica o piano rateale: 400, in entrambi gli ordini")
    void soglieMisteAUnicaORateRestituisce400() throws Exception {
        putPendenza("pend-alt-4u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-4u", "DOC-ALT-4"))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-4s", corpoConSoglia("ridotta", 10.00, "voce-alt-4s", "DOC-ALT-4", "ENTRO", 5))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("ne' una a cui affiancarla")));

        putPendenza("pend-alt-5s", corpoConSoglia("ridotta", 10.00, "voce-alt-5s", "DOC-ALT-5", "ENTRO", 5))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-5u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-5u", "DOC-ALT-5"))
                .andExpect(status().isBadRequest());
        putPendenza("pend-alt-5r", corpoConDocumento("rata 1", 10.00, "voce-alt-5r", "DOC-ALT-5", 1))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("soluzione unica pagata: l'aggiunta del piano rateale e' rifiutata (409)")
    void pianoDopoIlPagamentoDellaSoluzioneUnicaRestituisce409() throws Exception {
        putPendenza("pend-alt-6u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-6u", "DOC-ALT-6"))
                .andExpect(status().isCreated());
        registraPagamento("pend-alt-6u");

        putPendenza("pend-alt-6a", corpoConDocumento("rata 1", 10.00, "voce-alt-6a", "DOC-ALT-6", 1))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("ATTIVATA")));
    }

    @Test
    @DisplayName("prima rata pagata: l'aggiunta della soluzione unica e' rifiutata (409)")
    void soluzioneUnicaDopoIlPagamentoDiUnaRataRestituisce409() throws Exception {
        putPendenza("pend-alt-7a", corpoConDocumento("rata 1", 10.00, "voce-alt-7a", "DOC-ALT-7", 1))
                .andExpect(status().isCreated());
        registraPagamento("pend-alt-7a");

        putPendenza("pend-alt-7u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-7u", "DOC-ALT-7"))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("ATTIVATA")));
    }

    @Test
    @DisplayName("il pagamento di un'alternativa annulla l'altra opzione e le sue pendenze")
    void pagamentoDiUnAlternativaAnnullaLAltra() throws Exception {
        putPendenza("pend-alt-8u", corpoConDocumentoSenzaRata("unica", 20.00, "voce-alt-8u", "DOC-ALT-8"))
                .andExpect(status().isCreated());
        putPendenza("pend-alt-8a", corpoConDocumento("rata 1", 10.00, "voce-alt-8a", "DOC-ALT-8", 1))
                .andExpect(status().isCreated());

        registraPagamento("pend-alt-8a");

        inTransazioneDiLettura(() -> {
            org.junit.jupiter.api.Assertions.assertEquals(StatoPendenza.ANNULLATO, pendenzaRepository
                    .findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(idApplicazione, "pend-alt-8u")
                    .orElseThrow().getStato());
            return null;
        });
    }

    private void registraPagamento(String idPendenza) {
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(
                stato -> posizioneDebitoriaService.registraEsitoPendenza(PRINCIPAL, idPendenza, StatoPendenza.ESEGUITO));
    }

    private void verificaOpzioni(String codDocumento,
            java.util.Map<TipologiaOpzionePagamento, Integer> pendenzePerTipologia) {
        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, codDocumento)
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(pendenzePerTipologia, posizione.getOpzioniPagamento().stream()
                    .collect(java.util.stream.Collectors.toMap(OpzionePagamento::getTipologia,
                            o -> o.getPendenze().size())));
            return null;
        });
    }

    @Test
    @DisplayName("update con un idDominio diverso da quello originale: 400, nessun cambio di beneficiario")
    void aggiornamentoConDominioDiversoRifiutato() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-dom-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-dom-1")))
                .andExpect(status().isCreated());

        dominioRepository.save(DominioEntity.builder()
                .codDominio("11111111111")
                .ragioneSociale("Comune Diverso")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .build());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-dom-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-dom-1").replace(ID_DOMINIO, "11111111111")))
                .andExpect(status().isBadRequest());

        Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                idApplicazione, "pend-dom-1").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(idDominio, pendenza.getIdDominio());
    }

    @Test
    @DisplayName("update con un idDominio inesistente: 404, non un 200 con dominio fantasma")
    void aggiornamentoConDominioInesistenteRifiutato() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-dom-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-dom-2")))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-dom-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-dom-2").replace(ID_DOMINIO, "00000000099")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("voce con 'datiAllegati' (v2, senza equivalente v3): 400 invece di un successo con perdita "
            + "silenziosa del dato")
    void voceConDatiAllegatiRifiutata() throws Exception {
        String corpo = """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "test datiAllegati",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": 10.00,
                  "voci": [ { "idVocePendenza": "voce-datiallegati-1", "importo": 10.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA", "datiAllegati": { "qualcosa": "reale" } } ]
                }
                """.formatted(ID_DOMINIO);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-datiallegati-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("voce con 'contabilita.quote' popolata (v2, senza equivalente v3 — la colonna fisica e' "
            + "gia' presa da dettaglioContabile): 400")
    void voceConContabilitaRifiutata() throws Exception {
        String corpo = """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "test contabilita",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": 10.00,
                  "voci": [ { "idVocePendenza": "voce-contabilita-1", "importo": 10.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA",
                              "contabilita": { "quote": [ { "importo": 5.00 } ] } } ]
                }
                """.formatted(ID_DOMINIO);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-contabilita-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("update con un nuovo allegato: REPLACE non APPEND, il precedente viene rimosso")
    void allegatiSuAggiornamentoRimpiazzanoIPrecedenti() throws Exception {
        String conAllegato1 = corpoConAllegato("originale", "primo.pdf", "cHJpbW8=");
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-alleg-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(conAllegato1))
                .andExpect(status().isCreated());

        Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                idApplicazione, "pend-alleg-1").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(1,
                allegatoRepository.findByIdVersamentoOrderByIdAsc(pendenza.getId()).size());

        String conAllegato2 = corpoConAllegato("aggiornata", "secondo.pdf", "c2Vjb25kbw==");
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-alleg-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(conAllegato2))
                .andExpect(status().isOk());

        var allegatiRimasti = allegatoRepository.findByIdVersamentoOrderByIdAsc(pendenza.getId());
        org.junit.jupiter.api.Assertions.assertEquals(1, allegatiRimasti.size());
        org.junit.jupiter.api.Assertions.assertEquals("secondo.pdf", allegatiRimasti.get(0).getNome());
    }

    private String corpoConAllegato(String causale, String nomeAllegato, String contenutoBase64) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": 10.00,
                  "voci": [ { "idVocePendenza": "voce-alleg-1", "importo": 10.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA" } ],
                  "allegati": [ { "nome": "%s", "contenuto": "%s" } ]
                }
                """.formatted(ID_DOMINIO, causale, nomeAllegato, contenutoBase64);
    }

    @Test
    @DisplayName("PUT risponde 403 se l'applicazione non e' trusted e non e' autorizzata su dominio/tipoVersamento")
    void putNonAutorizzataRispondeAccessoNegato() throws Exception {
        ApplicazioneEntity applicazione = applicazioneRepository.findByCodApplicazione(PRINCIPAL).orElseThrow();
        applicazione.setTrusted(false);
        applicazioneRepository.save(applicazione);
        UtenzaEntity utenza = utenzaRepository.findById(applicazione.getIdUtenza()).orElseThrow();
        utenza.setAutorizzazioneDominiStar(false);
        utenza.setAutorizzazioneTipiVersStar(false);
        utenzaRepository.save(utenza);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-403-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("tentativo non autorizzato", 10.00, "voce-403-1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("stampaAvviso=true: la risposta include un pdf non vuoto")
    void stampaAvvisoTrueRestituiscePdfNonVuoto() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}?stampaAvviso=true", PRINCIPAL, "pend-pdf-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("con stampa avviso", 16.00, "voce-pdf-1")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pdf").value(not(blankOrNullString())));
    }

    private ResultActions putConStampa(String idPendenza, String corpo) throws Exception {
        return mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}?stampaAvviso=true", PRINCIPAL, idPendenza)
                .contentType(MediaType.APPLICATION_JSON).content(corpo));
    }

    private static String warningNonPubblicata(java.time.LocalDate data) {
        return "POSIZIONE_NON_PUBBLICATA; dataPubblicazione=" + data;
    }

    @Test
    @DisplayName("stampaAvviso=true in creazione con pubblicazione futura: 201, pendenza salvata, nessun pdf, "
            + "GovPay-Warning con la data, nessuna chiamata a govpay-stampe")
    void stampaAvvisoCreazioneConPubblicazioneFutura() throws Exception {
        java.time.LocalDate futura = java.time.LocalDate.now().plusDays(3);
        CHIAMATE_STAMPE.set(0);

        putConStampa("pend-pdf-fut-1", conCampi(corpoBase("futura", 16.00, "voce-pdf-fut-1"),
                "\"dataPubblicazione\": \"" + futura + "\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pdf").doesNotExist())
                .andExpect(jsonPath("$.numeroAvviso").value(not(blankOrNullString())))
                .andExpect(header().string("GovPay-Warning", warningNonPubblicata(futura)));

        org.junit.jupiter.api.Assertions.assertEquals(0, CHIAMATE_STAMPE.get());
        org.junit.jupiter.api.Assertions.assertEquals(futura, inTransazioneDiLettura(() -> pendenzaRepository
                .findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(idApplicazione, "pend-pdf-fut-1")
                .orElseThrow().getOpzionePagamento().getPosizioneDebitoria().getDataPubblicazione()));
    }

    @Test
    @DisplayName("stampaAvviso=true in aggiornamento senza dataPubblicazione: vale la data futura gia' salvata, "
            + "200 senza pdf e con GovPay-Warning")
    void stampaAvvisoAggiornamentoConDataEreditata() throws Exception {
        java.time.LocalDate futura = java.time.LocalDate.now().plusDays(4);
        putPendenza("pend-pdf-fut-2", conCampi(corpoBase("originale", 16.00, "voce-pdf-fut-2"),
                "\"dataPubblicazione\": \"" + futura + "\"")).andExpect(status().isCreated());
        CHIAMATE_STAMPE.set(0);

        putConStampa("pend-pdf-fut-2", corpoBase("aggiornata", 20.00, "voce-pdf-fut-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pdf").doesNotExist())
                .andExpect(header().string("GovPay-Warning", warningNonPubblicata(futura)));

        org.junit.jupiter.api.Assertions.assertEquals(0, CHIAMATE_STAMPE.get());
        org.junit.jupiter.api.Assertions.assertEquals(20.0, leggi("pend-pdf-fut-2").getImporto());
    }

    @Test
    @DisplayName("stampaAvviso=true in aggiornamento che cambia la dataPubblicazione: si usa la data dopo "
            + "l'aggiornamento (futura: GovPay-Warning con la nuova data; odierna: pdf)")
    void stampaAvvisoAggiornamentoConDataModificata() throws Exception {
        java.time.LocalDate oggi = java.time.LocalDate.now();
        String base = corpoBase("pubb", 16.00, "voce-pdf-fut-3");
        putPendenza("pend-pdf-fut-3", conCampi(base, "\"dataPubblicazione\": \"" + oggi.plusDays(5) + "\""))
                .andExpect(status().isCreated());

        putConStampa("pend-pdf-fut-3", conCampi(base, "\"dataPubblicazione\": \"" + oggi.plusDays(2) + "\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pdf").doesNotExist())
                .andExpect(header().string("GovPay-Warning", warningNonPubblicata(oggi.plusDays(2))));

        CHIAMATE_STAMPE.set(0);
        putConStampa("pend-pdf-fut-3", conCampi(base, "\"dataPubblicazione\": \"" + oggi + "\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pdf").value(not(blankOrNullString())))
                .andExpect(header().doesNotExist("GovPay-Warning"));
        org.junit.jupiter.api.Assertions.assertEquals(1, CHIAMATE_STAMPE.get());
    }

    @Test
    @DisplayName("stampaAvviso=true con dataPubblicazione odierna o assente: pdf e nessun GovPay-Warning")
    void stampaAvvisoConPosizionePubblicata() throws Exception {
        putConStampa("pend-pdf-oggi", conCampi(corpoBase("oggi", 16.00, "voce-pdf-oggi"),
                "\"dataPubblicazione\": \"" + java.time.LocalDate.now() + "\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pdf").value(not(blankOrNullString())))
                .andExpect(header().doesNotExist("GovPay-Warning"));
        putConStampa("pend-pdf-assente", corpoBase("assente", 16.00, "voce-pdf-assente"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pdf").value(not(blankOrNullString())))
                .andExpect(header().doesNotExist("GovPay-Warning"));
    }

    @Test
    @DisplayName("senza stampaAvviso, pubblicazione futura: risposta invariata, nessun GovPay-Warning")
    void senzaStampaAvvisoNessunWarning() throws Exception {
        putPendenza("pend-pdf-fut-4", conCampi(corpoBase("futura", 16.00, "voce-pdf-fut-4"),
                "\"dataPubblicazione\": \"" + java.time.LocalDate.now().plusDays(3) + "\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pdf").doesNotExist())
                .andExpect(header().doesNotExist("GovPay-Warning"));
    }

    @Test
    @DisplayName("pubblicazione futura e anagrafica del debitore assente: il controllo di pubblicazione precede "
            + "quello della stampa, 201 con GovPay-Warning invece di 422")
    void pubblicazioneFuturaPrecedeGliErroriDiStampa() throws Exception {
        java.time.LocalDate futura = java.time.LocalDate.now().plusDays(3);
        String senzaAnagrafica = corpoBase("anonimo", 16.00, "voce-pdf-fut-5")
                .replace(", \"anagrafica\": \"Mario Rossi\"", "");

        putConStampa("pend-pdf-fut-5", conCampi(senzaAnagrafica, "\"dataPubblicazione\": \"" + futura + "\""))
                .andExpect(status().isCreated())
                .andExpect(header().string("GovPay-Warning", warningNonPubblicata(futura)));
        putConStampa("pend-pdf-anon", senzaAnagrafica.replace("voce-pdf-fut-5", "voce-pdf-anon"))
                .andExpect(status().isUnprocessableContent());
    }

    private String corpoConDocumento(String causale, double importo, String idVocePendenza, String identificativo,
            int rata) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "documento": { "identificativo": "%s", "descrizione": "Documento di test", "rata": %s },
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, identificativo, rata, idVocePendenza, importo);
    }

    private String corpoConSoglia(String causale, double importo, String idVocePendenza, String identificativo,
            String tipoSoglia, int giorni) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "documento": { "identificativo": "%s", "descrizione": "Documento di test",
                    "soglia": { "tipo": "%s", "giorni": %s } },
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, identificativo, tipoSoglia, giorni, idVocePendenza,
                importo);
    }

    /** Stesso corpo di {@link #corpoConSoglia}, ma senza il campo {@code giorni} nella soglia. */
    private String corpoConSogliaSenzaGiorni(String causale, double importo, String idVocePendenza,
            String identificativo, String tipoSoglia) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "documento": { "identificativo": "%s", "descrizione": "Documento di test",
                    "soglia": { "tipo": "%s" } },
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, identificativo, tipoSoglia, idVocePendenza, importo);
    }

    /** {@code rata} e {@code soglia} insieme nello stesso body: 400. */
    private String corpoConRataESoglia(String causale, double importo, String idVocePendenza, String identificativo,
            int rata, String tipoSoglia, int giorni) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "documento": { "identificativo": "%s", "descrizione": "Documento di test", "rata": %s,
                    "soglia": { "tipo": "%s", "giorni": %s } },
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, identificativo, rata, tipoSoglia, giorni,
                idVocePendenza, importo);
    }

    private String corpoConDocumentoSenzaRata(String causale, double importo, String idVocePendenza,
            String identificativo) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "documento": { "identificativo": "%s", "descrizione": "Documento di test" },
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, causale, importo, identificativo, idVocePendenza, importo);
    }

    // ── Codici di esito e dati dell'avviso ───────────────────────────────────

    private ResultActions conCodice(ResultActions risposta, int status, String codice) throws Exception {
        return risposta.andExpect(status().is(status))
                .andExpect(jsonPath("$.codice").value(codice))
                .andExpect(jsonPath("$.categoria").value("RICHIESTA"))
                .andExpect(jsonPath("$.descrizione").value("Richiesta non valida"))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.detail").isNotEmpty());
    }

    private ResultActions patchStato(String idPendenza, String stato) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.patch("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, idPendenza)
                .with(httpBasic(PRINCIPAL, PASSWORD))
                .contentType("application/json-patch+json")
                .content("[ { \"op\": \"REPLACE\", \"path\": \"/stato\", \"value\": \"" + stato + "\" } ]"));
    }

    private void segnaEseguita(String idPendenza) {
        Pendenza pendenza = pendenzaRepository
                .findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(idApplicazione, idPendenza)
                .orElseThrow();
        pendenza.setStato(StatoPendenza.ESEGUITO);
        pendenzaRepository.save(pendenza);
    }

    private void modificaDominio(java.util.function.Consumer<DominioEntity> modifica) {
        new TransactionTemplate(transactionManager).executeWithoutResult(
                t -> modifica.accept(dominioRepository.findById(idDominio).orElseThrow()));
    }

    private void modificaTipoVersamento(boolean tipoAbilitato, boolean associazioneAbilitata) {
        new TransactionTemplate(transactionManager).executeWithoutResult(t -> {
            TipoVersamentoDominioEntity associazione = tipoVersamentoDominioRepository.findAll().get(0);
            associazione.getTipoVersamento().setAbilitato(tipoAbilitato);
            associazione.setAbilitato(associazioneAbilitata);
        });
    }

    private void salvaIban(String codIban, boolean abilitato) {
        IbanAccreditoEntity iban = new IbanAccreditoEntity();
        iban.setCodIban(codIban);
        iban.setAbilitato(abilitato);
        iban.setPostale(false);
        iban.setDominio(dominioRepository.findById(idDominio).orElseThrow());
        ibanAccreditoRepository.save(iban);
    }

    private String corpoConIban(String ibanAccredito, String ibanAppoggio) {
        String iban = "\"ibanAccredito\": \"" + ibanAccredito + "\", "
                + (ibanAppoggio == null ? "" : "\"ibanAppoggio\": \"" + ibanAppoggio + "\", ")
                + "\"tipoContabilita\": \"ALTRO\", \"codiceContabilita\": \"X\"";
        return corpoBase("iban", 16.00, "voce-iban").replace("\"codEntrata\": \"DIRITTI_SEGRETERIA\"", iban);
    }

    @Test
    @DisplayName("PUT: dominio inesistente DOM_000, disabilitato DOM_001")
    void codiciDelDominio() throws Exception {
        conCodice(putPendenza("cod-dom", corpoBase("x", 16.00, "v").replace(ID_DOMINIO, "00000000099")),
                404, "DOM_000");
        modificaDominio(d -> d.setAbilitato(false));
        conCodice(putPendenza("cod-dom", corpoBase("x", 16.00, "v")), 400, "DOM_001");
    }

    @Test
    @DisplayName("PUT: unita' operativa inesistente UOP_000, disabilitata UOP_001")
    void codiciDellUnitaOperativa() throws Exception {
        conCodice(putPendenza("cod-uo", corpoConUnitaOperativa("x", 16.00, "v", "NESSUNA")), 404, "UOP_000");
        salvaUnitaOperativa("UO-SPENTA");
        UnitaOperativaEntity spenta = unitaOperativaRepository.findByCodUoAndDominioId("UO-SPENTA", idDominio)
                .orElseThrow();
        spenta.setAbilitato(false);
        unitaOperativaRepository.save(spenta);
        conCodice(putPendenza("cod-uo", corpoConUnitaOperativa("x", 16.00, "v", "UO-SPENTA")), 400, "UOP_001");
    }

    @Test
    @DisplayName("PUT: tipo pendenza inesistente TVR_000, non associato al dominio TVD_000, disabilitato "
            + "TVR_001 o TVD_001")
    void codiciDelTipoPendenza() throws Exception {
        conCodice(putPendenza("cod-tv", corpoBase("x", 16.00, "v")
                .replace("\"idTipoPendenza\": \"DIRITTI_SEGRETERIA\"", "\"idTipoPendenza\": \"NESSUNO\"")),
                404, "TVR_000");
        modificaTipoVersamento(false, true);
        conCodice(putPendenza("cod-tv", corpoBase("x", 16.00, "v")), 400, "TVR_001");
        modificaTipoVersamento(true, false);
        conCodice(putPendenza("cod-tv", corpoBase("x", 16.00, "v")), 400, "TVD_001");
        tipoVersamentoDominioRepository.deleteAll();
        conCodice(putPendenza("cod-tv", corpoBase("x", 16.00, "v")), 404, "TVD_000");
    }

    @Test
    @DisplayName("PUT: entrata inesistente o non configurata per il dominio TRB_000, disabilitata TRB_001")
    void codiciDellEntrata() throws Exception {
        String ignota = corpoBase("x", 16.00, "v")
                .replace("\"codEntrata\": \"DIRITTI_SEGRETERIA\"", "\"codEntrata\": \"NESSUNA\"");
        conCodice(putPendenza("cod-trb", ignota), 404, "TRB_000");
        TributoEntity tributo = tributoRepository.findAll().get(0);
        tributo.setAbilitato(false);
        tributoRepository.save(tributo);
        conCodice(putPendenza("cod-trb", corpoBase("x", 16.00, "v")), 400, "TRB_001");
        tributoRepository.deleteAll();
        conCodice(putPendenza("cod-trb", corpoBase("x", 16.00, "v")), 404, "TRB_000");
    }

    @Test
    @DisplayName("PUT: IBAN di accredito non censito VER_020 o disabilitato VER_032, di appoggio VER_033 o "
            + "VER_034, modificato rispetto all'originale VER_023")
    void codiciDellIban() throws Exception {
        String valido = "IT60X0542811101000000123456";
        String altro = "IT60X0542811101000000123457";
        String spento = "IT60X0542811101000000123458";
        String ignoto = "IT60X0542811101000000123459";
        salvaIban(valido, true);
        salvaIban(altro, true);
        salvaIban(spento, false);

        conCodice(putPendenza("cod-iban", corpoConIban(ignoto, null)), 404, "VER_020");
        conCodice(putPendenza("cod-iban", corpoConIban(spento, null)), 400, "VER_032");
        conCodice(putPendenza("cod-iban", corpoConIban(valido, ignoto)), 404, "VER_033");
        conCodice(putPendenza("cod-iban", corpoConIban(valido, spento)), 400, "VER_034");

        putPendenza("cod-iban", corpoConIban(valido, null)).andExpect(status().isCreated());
        conCodice(putPendenza("cod-iban", corpoConIban(altro, null)), 409, "VER_023");
        conCodice(putPendenza("cod-iban", corpoBase("iban", 16.00, "voce-iban")), 409, "VER_007");
    }

    @Test
    @DisplayName("PUT: voce ripetuta VER_001, importo diverso dalle voci VER_002, NAV SEND VER_040 e VER_041")
    void codiciDelContenuto() throws Exception {
        String voce = "{ \"idVocePendenza\": \"v\", \"importo\": 8.0, \"descrizione\": \"test\", "
                + "\"codEntrata\": \"DIRITTI_SEGRETERIA\" }";
        String doppia = corpoBase("x", 16.00, "v").replaceFirst("\"voci\": \\[.*\\]",
                "\"voci\": [ " + voce + ", " + voce + " ]");
        conCodice(putPendenza("cod-cont", doppia), 400, "VER_001");
        conCodice(putPendenza("cod-cont", corpoBase("x", 16.00, "v").replaceFirst("\"importo\": 16.0,",
                "\"importo\": 17.0,")), 400, "VER_002");
        conCodice(putPendenza("cod-cont", conCampi(corpoBase("x", 16.00, "v"),
                "\"sendNav\": \"999999999999999999\"")), 400, "VER_040");
        conCodice(putPendenza("cod-cont", conCampi(corpoBase("x", 16.00, "v"), "\"sendAbilitato\": true, "
                + "\"numeroAvviso\": \"100000000000000910\", \"sendNav\": \"100000000000000910\"")),
                400, "VER_041");
    }

    @Test
    @DisplayName("PUT: numero avviso non valido VER_017 e VER_039, gia' utilizzato VER_025, modificato VER_024")
    void codiciDelNumeroAvviso() throws Exception {
        conCodice(putPendenza("cod-nav", conCampi(corpoBase("x", 16.00, "v"),
                "\"numeroAvviso\": \"900000000000000000\"")), 400, "VER_017");
        conCodice(putPendenza("cod-nav", conCampi(corpoBase("x", 16.00, "v"),
                "\"numeroAvviso\": \"200000000000000000\"")), 400, "VER_039");

        putPendenza("cod-nav", corpoBase("x", 16.00, "v")).andExpect(status().isCreated());
        putPendenza("cod-nav-altra", corpoBase("x", 16.00, "v")).andExpect(status().isCreated());
        String usato = leggi("cod-nav").getNumeroAvviso();
        String altro = leggi("cod-nav-altra").getNumeroAvviso();
        conCodice(putPendenza("cod-nav-2", conCampi(corpoBase("x", 16.00, "v"),
                "\"numeroAvviso\": \"" + usato + "\"")), 400, "VER_025");
        conCodice(putPendenza("cod-nav", conCampi(corpoBase("x", 16.00, "v"),
                "\"numeroAvviso\": \"" + altro + "\"")), 409, "VER_024");
    }

    @Test
    @DisplayName("PUT: prefisso IUV del dominio non numerico, stato 500 invariato con VER_028")
    void codicePrefissoIuvNonNumerico() throws Exception {
        modificaDominio(d -> d.setIuvPrefix("AB"));
        conCodice(putPendenza("cod-iuv", corpoBase("x", 16.00, "v")), 500, "VER_028")
                .andExpect(jsonPath("$.detail").value("Errore interno del servizio."));
    }

    @Test
    @DisplayName("PUT: data di pubblicazione VER_045, VER_046 e VER_047")
    void codiciDellaDataDiPubblicazione() throws Exception {
        java.time.LocalDate oggi = java.time.LocalDate.now();
        conCodice(putPendenza("cod-pubb", conCampi(corpoBase("x", 16.00, "v"), "\"dataPubblicazione\": \""
                + oggi.plusDays(3) + "\", \"dataScadenza\": \"" + oggi.plusDays(2) + "\"")), 400, "VER_045");
        conCodice(putPendenza("cod-pubb", conCampi(corpoBase("x", 16.00, "v"),
                "\"dataPubblicazione\": \"" + oggi.plusYears(20) + "\"")), 400, "VER_046");
        putPendenza("cod-pubb", corpoBase("x", 16.00, "v")).andExpect(status().isCreated());
        conCodice(putPendenza("cod-pubb", conCampi(corpoBase("x", 16.00, "v"),
                "\"dataPubblicazione\": \"" + oggi.plusDays(2) + "\"")), 400, "VER_047");
    }

    @Test
    @DisplayName("beneficiario modificato VER_004, pendenza eseguita VER_003 in aggiornamento e VER_009 in "
            + "annullamento")
    void codiciDellAggiornamentoEDellAnnullamento() throws Exception {
        putPendenza("cod-agg", corpoBase("x", 16.00, "v")).andExpect(status().isCreated());
        salvaUnitaOperativa("UO-ALTRA");
        conCodice(putPendenza("cod-agg", corpoConUnitaOperativa("x", 16.00, "v", "UO-ALTRA")), 400, "VER_004");
        dominioRepository.save(DominioEntity.builder().codDominio("11111111111").ragioneSociale("Altro")
                .abilitato(true).intermediato(false).scaricaFr(false).auxDigit(1).build());
        conCodice(putPendenza("cod-agg", corpoBase("x", 16.00, "v").replace(ID_DOMINIO, "11111111111")),
                400, "VER_004");

        segnaEseguita("cod-agg");
        conCodice(putPendenza("cod-agg", corpoBase("x", 16.00, "v")), 409, "VER_003");
        conCodice(patchStato("cod-agg", "ANNULLATA"), 409, "VER_009");
    }

    @Test
    @DisplayName("PATCH su una pendenza inesistente: VER_008 solo se chiede l'annullamento")
    void codicePendenzaInesistenteInAnnullamento() throws Exception {
        conCodice(patchStato("nessuna", "ANNULLATA"), 404, "VER_008");
        patchStato("nessuna", "NON_ESEGUITA").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codice").doesNotExist());
    }

    @Test
    @DisplayName("PUT di un'applicazione non autorizzata al tipo pendenza: VER_022")
    void codiceTipoPendenzaNonAutorizzato() throws Exception {
        ApplicazioneEntity applicazione = applicazioneRepository.findByCodApplicazione(PRINCIPAL).orElseThrow();
        applicazione.setTrusted(false);
        applicazioneRepository.save(applicazione);
        UtenzaEntity utenza = utenzaRepository.findById(applicazione.getIdUtenza()).orElseThrow();
        utenza.setAutorizzazioneTipiVersStar(false);
        utenzaRepository.save(utenza);

        conCodice(putPendenza("cod-aut", corpoBase("x", 16.00, "v")), 403, "VER_022");
    }

    @Test
    @DisplayName("un rifiuto senza codice non ha i campi di esito")
    void nessunCampoDiEsitoSenzaCodice() throws Exception {
        putPendenza("cod-no", "{ \"idDominio\": \"" + ID_DOMINIO + "\" }").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codice").doesNotExist())
                .andExpect(jsonPath("$.categoria").doesNotExist())
                .andExpect(jsonPath("$.descrizione").doesNotExist());
    }

    @Test
    @DisplayName("la risposta del PUT contiene i dati dell'avviso, uguali alla lettura dell'avviso, in "
            + "creazione e in aggiornamento")
    void rispostaDelPutConIDatiDellAvviso() throws Exception {
        String scadenza = java.time.LocalDate.now().plusDays(30).toString();
        for (double importo : new double[] { 16.00, 20.00 }) {
            String corpoRisposta = putPendenza("cod-avv",
                    conCampi(corpoBase("causale avviso", importo, "v"), "\"dataScadenza\": \"" + scadenza + "\""))
                    .andExpect(status().is2xxSuccessful())
                    .andExpect(jsonPath("$.stato").value("NON_ESEGUITA"))
                    .andExpect(jsonPath("$.importo").value(importo))
                    .andExpect(jsonPath("$.descrizione").value("causale avviso"))
                    .andExpect(jsonPath("$.dataScadenza").value(scadenza))
                    .andExpect(jsonPath("$.numeroDocumento").doesNotExist())
                    .andReturn().getResponse().getContentAsString();
            String numeroAvviso = com.jayway.jsonpath.JsonPath.read(corpoRisposta, "$.numeroAvviso");
            mockMvc.perform(get("/v2/avvisi/{idDominio}/{numeroAvviso}", ID_DOMINIO, numeroAvviso)
                    .accept(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.qrcode").value((String) com.jayway.jsonpath.JsonPath.read(corpoRisposta,
                            "$.qrcode")))
                    .andExpect(jsonPath("$.barcode").value((String) com.jayway.jsonpath.JsonPath.read(corpoRisposta,
                            "$.barcode")));
        }
    }

    @Test
    @DisplayName("la risposta del PUT riporta il numero documento quando il documento e' nella richiesta")
    void rispostaDelPutConIlNumeroDocumento() throws Exception {
        putPendenza("cod-doc", corpoConDocumentoSenzaRata("x", 10.00, "v", "DOC-AVV"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.numeroDocumento").value("DOC-AVV"));
    }

    private void salvaUnitaOperativa(String codUo) {
        DominioEntity dominio = dominioRepository.findById(idDominio).orElseThrow();
        UnitaOperativaEntity unitaOperativa = new UnitaOperativaEntity();
        unitaOperativa.setCodUo(codUo);
        unitaOperativa.setAbilitato(true);
        unitaOperativa.setDominio(dominio);
        unitaOperativaRepository.save(unitaOperativa);
    }

    private String corpoConUnitaOperativa(String causale, double importo, String idVocePendenza,
            String idUnitaOperativa) {
        return """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "idUnitaOperativa": "%s",
                  "causale": "%s",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": %s,
                  "voci": [ { "idVocePendenza": "%s", "importo": %s, "descrizione": "test", \
                "codEntrata": "DIRITTI_SEGRETERIA" } ]
                }
                """.formatted(ID_DOMINIO, idUnitaOperativa, causale, importo, idVocePendenza, importo);
    }

    @Test
    @DisplayName("creazione senza 'idUnitaOperativa': la posizione salva l'id della unita' operativa EC del dominio")
    void creazioneSenzaUnitaOperativaSalvaLaUnitaOperativaEc() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-def-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumento("default", 16.00, "voce-uo-def-1", "DOC-UO-DEF", 1)))
                .andExpect(status().isCreated());

        Long idEc = unitaOperativaRepository.findByCodUoAndDominioId("EC", idDominio).orElseThrow().getId();
        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-UO-DEF")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(idEc, posizione.getIdUnitaOperativa());
            return null;
        });
    }

    @Test
    @DisplayName("creazione senza 'idUnitaOperativa' con la unita' operativa EC del dominio assente: 404, nessuna posizione")
    void creazioneSenzaUnitaOperativaConEcAssenteRispondeNotFound() throws Exception {
        unitaOperativaRepository.deleteAll();

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-def-2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("default", 16.00, "voce-uo-def-2")))
                .andExpect(status().isNotFound());

        org.junit.jupiter.api.Assertions.assertEquals(0, posizioneDebitoriaRepository.count());
    }

    @Test
    @DisplayName("creazione senza 'idUnitaOperativa' con la unita' operativa EC disabilitata: 400, nessuna posizione")
    void creazioneSenzaUnitaOperativaConEcDisabilitataRispondeBadRequest() throws Exception {
        UnitaOperativaEntity ec = unitaOperativaRepository.findByCodUoAndDominioId("EC", idDominio).orElseThrow();
        ec.setAbilitato(false);
        unitaOperativaRepository.save(ec);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-def-3")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("default", 16.00, "voce-uo-def-3")))
                .andExpect(status().isBadRequest());

        org.junit.jupiter.api.Assertions.assertEquals(0, posizioneDebitoriaRepository.count());
    }

    @Test
    @DisplayName("creazione con 'idUnitaOperativa' esplicito non richiede la unita' operativa EC del dominio")
    void creazioneConUnitaOperativaEsplicitaNonRichiedeEc() throws Exception {
        UnitaOperativaEntity ec = unitaOperativaRepository.findByCodUoAndDominioId("EC", idDominio).orElseThrow();
        unitaOperativaRepository.delete(ec);
        salvaUnitaOperativa("UO1");

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-esp-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConUnitaOperativa("esplicita", 16.00, "voce-uo-esp-1", "UO1")))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("update che omette 'idUnitaOperativa' su una posizione creata senza unita' operativa (salvata come EC): 200")
    void aggiornamentoSenzaUnitaOperativaSuPosizioneCreataConDefaultNonRifiutato() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-def-4")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("originale", 16.00, "voce-uo-def-4")))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-def-4")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("aggiornata", 20.00, "voce-uo-def-4")))
                .andExpect(status().isOk());

        Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                idApplicazione, "pend-uo-def-4").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(20.00, pendenza.getImporto());
    }

    @Test
    @DisplayName("update che omette 'idUnitaOperativa' su una pendenza associata a EC: 200, non un 400 per un "
            + "falso cambio di beneficiario (il legacy interpreta l'omissione come EC)")
    void aggiornamentoSenzaUnitaOperativaSuPendenzaEcNonRifiutato() throws Exception {
        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-ec-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConUnitaOperativa("originale", 16.00, "voce-ec-1", "EC")))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-ec-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("aggiornata", 20.00, "voce-ec-1")))
                .andExpect(status().isOk());

        Pendenza pendenza = pendenzaRepository.findByIdApplicazioneAndIdPendenzaAndOpzionePagamentoIsNotNull(
                idApplicazione, "pend-ec-1").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals(20.00, pendenza.getImporto());
    }

    @Test
    @DisplayName("update che cambia davvero l'unita' operativa (non EC): 400, il rifiuto resta")
    void aggiornamentoConUnitaOperativaDiversaRifiutato() throws Exception {
        salvaUnitaOperativa("UO1");
        salvaUnitaOperativa("UO2");

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConUnitaOperativa("originale", 16.00, "voce-uo-1", "UO1")))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-uo-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConUnitaOperativa("tentativo", 16.00, "voce-uo-1", "UO2")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("voce con 'contabilita.quote' esplicitamente null: trattata come assente (201), non una "
            + "NullPointerException/500")
    void voceConContabilitaQuoteNullNonLanciaNpe() throws Exception {
        String corpo = """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "test contabilita.quote null",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": 10.00,
                  "voci": [ { "idVocePendenza": "voce-contabilita-null-1", "importo": 10.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA",
                              "contabilita": { "quote": null } } ]
                }
                """.formatted(ID_DOMINIO);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-contabilita-null-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("voce con 'metadata.mapEntries' esplicitamente null: trattata come assente (201), non una "
            + "NullPointerException/500")
    void voceConMetadataMapEntriesNullNonLanciaNpe() throws Exception {
        String corpo = """
                {
                  "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "idDominio": "%s",
                  "causale": "test metadata.mapEntries null",
                  "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U", "anagrafica": "Mario Rossi" },
                  "importo": 10.00,
                  "voci": [ { "idVocePendenza": "voce-metadata-null-1", "importo": 10.00, "descrizione": "test",
                              "codEntrata": "DIRITTI_SEGRETERIA",
                              "metadata": { "mapEntries": null } } ]
                }
                """.formatted(ID_DOMINIO);

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "pend-metadata-null-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpo))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("documento con un solo debitore: una rata con un soggettoPagatore diverso e' rifiutata (400) e la "
            + "posizione resta invariata")
    void rataConPagatoreDiversoSuDocumentoConUnSoloDebitoreRestituisce400() throws Exception {
        putPendenza("pend-deb-1a", corpoConDocumentoEDescrizione("rata 1", 10.00, "voce-deb-1a", "DOC-DEB-1",
                "descrizione originale", 1)).andExpect(status().isCreated());

        putPendenza("pend-deb-1b", corpoConDocumentoEDescrizione("rata 2", 10.00, "voce-deb-1b", "DOC-DEB-1",
                "descrizione rifiutata", 2).replace("RSSMRA80A01H501U", "BNCLRA85M41F205Z"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString(
                        "soggettoPagatore [BNCLRA85M41F205Z] non e' un debitore del documento [DOC-DEB-1]")));

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-DEB-1")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals("descrizione originale", posizione.getDescrizione());
            org.junit.jupiter.api.Assertions.assertEquals(1, posizione.getPdDebitori().size());
            org.junit.jupiter.api.Assertions.assertEquals(1, posizione.getOpzioniPagamento().get(0).getPendenze().size());
            return null;
        });
    }

    @Test
    @DisplayName("documento con un solo debitore: il soggettoPagatore si confronta senza distinzione tra maiuscole "
            + "e minuscole")
    void rataConPagatoreInMinuscoloSuDocumentoConUnSoloDebitoreRestituisce201() throws Exception {
        putPendenza("pend-deb-2a", corpoConDocumento("rata 1", 10.00, "voce-deb-2a", "DOC-DEB-2", 1))
                .andExpect(status().isCreated());

        putPendenza("pend-deb-2b", corpoConDocumento("rata 2", 10.00, "voce-deb-2b", "DOC-DEB-2", 2)
                .replace("RSSMRA80A01H501U", "rssmra80a01h501u")).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("documento con un solo debitore: una seconda soglia con un soggettoPagatore diverso e' rifiutata "
            + "(400)")
    void secondaSogliaConPagatoreDiversoSuDocumentoConUnSoloDebitoreRestituisce400() throws Exception {
        putPendenza("pend-deb-3a", corpoConSoglia("ridotta", 70.00, "voce-deb-3a", "DOC-DEB-3", "ENTRO", 5))
                .andExpect(status().isCreated());

        putPendenza("pend-deb-3b", corpoConSoglia("intera", 100.00, "voce-deb-3b", "DOC-DEB-3", "OLTRE", 5)
                .replace("RSSMRA80A01H501U", "BNCLRA85M41F205Z")).andExpect(status().isBadRequest());

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-DEB-3")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(1, posizione.getOpzioniPagamento().size());
            return null;
        });
    }

    // ── Documento con piu' debitori (creato dalla v3) ────────────────────────────────

    private void creaDocumentoV3ConDueDebitori(String codDocumento, String tipologia, String giorni) throws Exception {
        String pendenza = """
                { "idPendenza": "%s-%s-r%d", "idTipoPendenza": "DIRITTI_SEGRETERIA", %s "importo": 10.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "%s-%s-v%d",
                              "importo": 10.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                """;
        boolean rateale = "PIANO_RATEALE".equals(tipologia);
        StringBuilder debitori = new StringBuilder();
        String[][] soggetti = {{"RSSMRA80A01H501U", "m"}, {"VRDGNN80A01H501W", "g"}};
        for (int i = 0; i < soggetti.length; i++) {
            String sig = soggetti[i][1];
            String pendenze = pendenza.formatted(codDocumento, sig, 1, rateale ? "\"rata\": 1," : "",
                    codDocumento, sig, 1);
            if (rateale) {
                pendenze += "," + pendenza.formatted(codDocumento, sig, 2, "\"rata\": 2,", codDocumento, sig, 2);
            }
            if (i > 0) {
                debitori.append(',');
            }
            debitori.append("""
                    { "soggetto": { "tipo": "F", "identificativo": "%s", "anagrafica": "Debitore" },
                      "opzioniPagamento": [ { "tipologia": "%s", %s "pendenze": [ %s ] } ] }
                    """.formatted(soggetti[i][0], tipologia, giorni, pendenze));
        }
        String body = """
                { "codDocumento": "%s", "idDominio": "%s", "descrizione": "due debitori",
                  "debitori": [ %s ] }
                """.formatted(codDocumento, ID_DOMINIO, debitori);
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", PRINCIPAL)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("documento con due debitori: la rata successiva si aggiunge al piano del debitore indicato da "
            + "soggettoPagatore, non a quello dell'altro")
    void aggiuntaPendenzaSuDocumentoMultiDebitoreRisolveIlDebitore() throws Exception {
        creaDocumentoV3ConDueDebitori("DOC-DUE-DEB-1", "PIANO_RATEALE", "");

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "DOC-DUE-DEB-1-g-r3")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumentoEDescrizione("terza rata", 10.00, "DOC-DUE-DEB-1-g-v3", "DOC-DUE-DEB-1",
                        "due debitori", 3).replace("RSSMRA80A01H501U", "VRDGNN80A01H501W")))
                .andExpect(status().isCreated());

        inTransazioneDiLettura(() -> {
            PosizioneDebitoria posizione = posizioneDebitoriaRepository
                    .findByIdApplicazioneAndIdDominioAndCodDocumento(idApplicazione, idDominio, "DOC-DUE-DEB-1")
                    .orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(2,
                    posizione.getPdDebitori().get(0).getOpzioniPagamento().get(0).getPendenze().size());
            org.junit.jupiter.api.Assertions.assertEquals(3,
                    posizione.getPdDebitori().get(1).getOpzioniPagamento().get(0).getPendenze().size());
            return null;
        });
    }

    @Test
    @DisplayName("documento con due debitori: un soggettoPagatore che non e' uno di essi e' rifiutato (400)")
    void aggiuntaPendenzaSuDocumentoMultiDebitoreConPagatoreSconosciuto() throws Exception {
        creaDocumentoV3ConDueDebitori("DOC-DUE-DEB-2", "PIANO_RATEALE", "");

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "DOC-DUE-DEB-2-x-r3")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConDocumentoEDescrizione("terza rata", 10.00, "DOC-DUE-DEB-2-x-v3", "DOC-DUE-DEB-2",
                        "due debitori", 3).replace("RSSMRA80A01H501U", "BNCLRA85M41F205Z")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("documento con due debitori: una nuova opzione (seconda soglia) non si aggiunge dal wrapper v2 (400)")
    void nuovaOpzioneSuDocumentoMultiDebitoreRestituisce400() throws Exception {
        creaDocumentoV3ConDueDebitori("DOC-DUE-DEB-3", "SOLUZIONE_UNICA_ENTRO", "\"giorni\": 5,");

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "DOC-DUE-DEB-3-m-oltre")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoConSoglia("oltre", 100.00, "DOC-DUE-DEB-3-m-vo", "DOC-DUE-DEB-3", "OLTRE", 5)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("documento con due debitori a piano rateale: la soluzione unica alternativa non si aggiunge dal "
            + "wrapper v2 (400)")
    void soluzioneUnicaSuDocumentoMultiDebitoreRestituisce400() throws Exception {
        creaDocumentoV3ConDueDebitori("DOC-DUE-DEB-4", "PIANO_RATEALE", "");

        putPendenza("DOC-DUE-DEB-4-m-u", corpoConDocumentoSenzaRata("unica", 20.00, "DOC-DUE-DEB-4-m-vu",
                "DOC-DUE-DEB-4"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("ha piu' debitori")));
    }

    @Test
    @DisplayName("PUT /v2/pendenze su una pendenza di un debitore rimosso: 409")
    void aggiornamentoPendenzaDiDebitoreRimossoRestituisce409() throws Exception {
        creaDocumentoV3ConDueDebitori("DOC-DUE-DEB-4", "PIANO_RATEALE", "");
        mockMvc.perform(delete("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/debitori/{identificativo}",
                PRINCIPAL, IdentificatorePosizioneDebitoria.comporre(PRINCIPAL, ID_DOMINIO, "DOC-DUE-DEB-4"),
                "VRDGNN80A01H501W")).andExpect(status().isNoContent());

        mockMvc.perform(put("/v2/pendenze/{idA2A}/{idPendenza}", PRINCIPAL, "DOC-DUE-DEB-4-g-r1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoBase("aggiornamento", 10.00, "DOC-DUE-DEB-4-g-v1")))
                .andExpect(status().isConflict());
    }
}
