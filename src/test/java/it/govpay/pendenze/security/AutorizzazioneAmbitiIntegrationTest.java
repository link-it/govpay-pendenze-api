package it.govpay.pendenze.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.jayway.jsonpath.JsonPath;

import it.govpay.common.auth.GovpayPasswordEncoder;
import it.govpay.common.entity.ApplicazioneEntity;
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
import it.govpay.pendenze.identificativo.IdentificatorePosizioneDebitoria;
import it.govpay.pendenze.repository.PosizioneDebitoriaRepository;
import jakarta.persistence.EntityManager;

/**
 * Autorizzazione su dominio, unita' operativa e tipo pendenza nelle scritture della v3.
 *
 * <p>La posizione di prova ha l'unita' operativa {@code UO-A} e due debitori: il primo con un
 * piano di due rate di tipo diverso ({@code TIPO-A} e {@code TIPO-B}), il secondo con una rata
 * unica {@code TIPO-A}. Si crea con autorizzazioni piene, che poi ogni test restringe.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AutorizzazioneAmbitiIntegrationTest {

    private static final String APP = "A2A-AMBITI";
    private static final String PASSWORD = "test-password";
    private static final String COD_DOMINIO = "12345678901";
    private static final String DEBITORE_1 = "FRRPLA90C41H501Y";
    private static final String DEBITORE_2 = "RSSMRA80A01H501U";
    private static final String DEBITORE_3 = "BNCLGU70A01H501X";
    private static final String PATCH_MEDIA_TYPE = "application/json-patch+json";

    private static final String POSIZIONI = "/posizioni-debitorie/{idA2A}";
    private static final String POSIZIONE = POSIZIONI + "/{id}";
    private static final String OPZIONI = POSIZIONE + "/opzioni-pagamento";
    private static final String OPZIONE = OPZIONI + "/{idOpzione}";
    private static final String DEBITORI = POSIZIONE + "/debitori";
    private static final String DEBITORE = DEBITORI + "/{identificativo}";

    /** Le scritture su una posizione esistente. */
    private enum Operazione {
        AGGIUNTA_OPZIONE(false), AGGIUNTA_DEBITORE(false), AGGIUNTA_PENDENZA(false), PUT_PENDENZA(false),
        PATCH_POSIZIONE(false), PATCH_DEBITORE(false), NOTIFICA_SEND(false), ANNULLAMENTO(true),
        RIPRISTINO(true), CANCELLAZIONE_DEBITORE(true);

        private final boolean cambioDiStato;

        Operazione(boolean cambioDiStato) {
            this.cambioDiStato = cambioDiStato;
        }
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
    private UtenzaDominioRepository utenzaDominioRepository;
    @Autowired
    private UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository;
    @Autowired
    private GovpayPasswordEncoder passwordEncoder;
    @Autowired
    private DominioRepository dominioRepository;
    @Autowired
    private UnitaOperativaRepository unitaOperativaRepository;
    @Autowired
    private TipoVersamentoRepository tipoVersamentoRepository;
    @Autowired
    private TipoVersamentoDominioRepository tipoVersamentoDominioRepository;
    @Autowired
    private TipoTributoRepository tipoTributoRepository;
    @Autowired
    private TributoRepository tributoRepository;
    @Autowired
    private PosizioneDebitoriaRepository posizioneDebitoriaRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private Long idUtenza;
    private Long idDominio;
    private Long idUoEc;
    private Long idUoA;
    private Long idUoB;
    private Long idTipoA;
    private Long idTipoB;

    private String idPosizione;
    private String idOpzionePiano;

    @BeforeEach
    void creaAnagrafiche() {
        UtenzaEntity utenza = new UtenzaEntity();
        utenza.setPrincipal(APP);
        utenza.setPrincipalOriginale(APP);
        utenza.setAbilitato(true);
        utenza.setAutorizzazioneDominiStar(true);
        utenza.setAutorizzazioneTipiVersStar(true);
        utenza.setPassword(passwordEncoder.encode(PASSWORD));
        idUtenza = utenzaRepository.save(utenza).getId();

        AclEntity acl = new AclEntity();
        acl.setServizio("API Pendenze");
        acl.setDiritti("RW");
        acl.setIdUtenza(idUtenza);
        aclRepository.save(acl);

        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(APP)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(idUtenza)
                .build());

        DominioEntity dominio = dominioRepository.save(DominioEntity.builder()
                .codDominio(COD_DOMINIO)
                .ragioneSociale("Comune di Test")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .build());
        idDominio = dominio.getId();
        idUoEc = UnitaOperativaFixtures.salvaEc(unitaOperativaRepository, dominio).getId();
        idUoA = UnitaOperativaFixtures.salva(unitaOperativaRepository, dominio, "UO-A", true).getId();
        idUoB = UnitaOperativaFixtures.salva(unitaOperativaRepository, dominio, "UO-B", true).getId();

        idTipoA = creaTipoPendenza("TIPO-A", dominio);
        idTipoB = creaTipoPendenza("TIPO-B", dominio);

        TipoTributoEntity tipoTributo = new TipoTributoEntity();
        tipoTributo.setCodTributo("DIRITTI");
        tipoTributo.setDescrizione("Diritti");
        tipoTributoRepository.save(tipoTributo);
        TributoEntity tributo = new TributoEntity();
        tributo.setAbilitato(true);
        tributo.setDominio(dominio);
        tributo.setTipoTributo(tipoTributo);
        tributoRepository.save(tributo);
    }

    @AfterEach
    void pulisci() {
        posizioneDebitoriaRepository.deleteAll();
        utenzaDominioRepository.deleteAll();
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

    // ── Dominio e unita' operativa ───────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(Operazione.class)
    @DisplayName("unita' operativa non autorizzata: 403 anche per un'applicazione trusted, senza modifiche")
    void unitaOperativaNonAutorizzata(Operazione operazione) throws Exception {
        preparaPosizione(operazione);
        limita(new Autorizzazioni().trusted().unita(idUoB, idUoEc).tuttiITipi());

        rifiutataSenzaModifiche(richiesta(operazione));
    }

    @ParameterizedTest
    @EnumSource(Operazione.class)
    @DisplayName("riga sull'unita' operativa della posizione e righe sui tipi: operazione consentita")
    void autorizzazioniEsplicite(Operazione operazione) throws Exception {
        preparaPosizione(operazione);
        limita(new Autorizzazioni().unita(idUoA).tipi(idTipoA, idTipoB));

        mockMvc.perform(richiesta(operazione)).andExpect(status().is2xxSuccessful());
    }

    @ParameterizedTest
    @EnumSource(Operazione.class)
    @DisplayName("riga sul dominio intero: operazione consentita su qualsiasi unita' operativa")
    void rigaSulDominio(Operazione operazione) throws Exception {
        preparaPosizione(operazione);
        limita(new Autorizzazioni().dominio(idDominio).tuttiITipi());

        mockMvc.perform(richiesta(operazione)).andExpect(status().is2xxSuccessful());
    }

    // ── Tipo pendenza ────────────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(Operazione.class)
    @DisplayName("un solo tipo coinvolto non autorizzato: rifiuto integrale, senza modifiche")
    void tipoNonAutorizzato(Operazione operazione) throws Exception {
        preparaPosizione(operazione);
        limita(new Autorizzazioni().tuttiIDomini().tipi(idTipoA));

        rifiutataSenzaModifiche(richiesta(operazione));
    }

    @ParameterizedTest
    @EnumSource(Operazione.class)
    @DisplayName("trusted senza tipi autorizzati: esente per i dati, rifiutata per i cambi di stato")
    void trustedEsenteDalTipoSoloPerIDati(Operazione operazione) throws Exception {
        preparaPosizione(operazione);
        limita(new Autorizzazioni().trusted().tuttiIDomini());

        if (operazione.cambioDiStato) {
            rifiutataSenzaModifiche(richiesta(operazione));
        } else {
            mockMvc.perform(richiesta(operazione)).andExpect(status().is2xxSuccessful());
        }
    }

    @Test
    @DisplayName("PUT: il tipo richiesto va autorizzato anche quando quello salvato lo e'")
    void putConTipoRichiestoNonAutorizzato() throws Exception {
        creaPosizione();
        limita(new Autorizzazioni().tuttiIDomini().tipi(idTipoA));

        rifiutataSenzaModifiche(putPendenza("unica", "TIPO-B"));
        mockMvc.perform(putPendenza("unica", "TIPO-A")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("le pendenze non coinvolte non contano: il debitore con il solo tipo autorizzato si modifica")
    void tipiDelleSolePendenzeCoinvolte() throws Exception {
        creaPosizione();
        limita(new Autorizzazioni().tuttiIDomini().tipi(idTipoA));

        mockMvc.perform(patchDebitore(DEBITORE_2)).andExpect(status().isOk());
        rifiutataSenzaModifiche(patchDebitore(DEBITORE_1));
    }

    // ── Creazione della posizione ────────────────────────────────────────────────────

    @Test
    @DisplayName("creazione: UO omessa richiede l'autorizzazione sull'ente creditore")
    void creazioneConUnitaOmessa() throws Exception {
        limita(new Autorizzazioni().trusted().unita(idUoA));
        rifiutataSenzaModifiche(creazione(null));

        limita(new Autorizzazioni().trusted().unita(idUoEc));
        mockMvc.perform(creazione(null)).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("creazione: UO indicata richiede l'autorizzazione su quella, anche per trusted")
    void creazioneConUnitaIndicata() throws Exception {
        limita(new Autorizzazioni().trusted().unita(idUoB, idUoEc).tuttiITipi());
        rifiutataSenzaModifiche(creazione("UO-A"));

        limita(new Autorizzazioni().trusted().unita(idUoA));
        mockMvc.perform(creazione("UO-A")).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("creazione: un solo tipo non autorizzato rifiuta l'intera posizione")
    void creazioneConUnTipoNonAutorizzato() throws Exception {
        limita(new Autorizzazioni().tuttiIDomini().tipi(idTipoA));
        rifiutataSenzaModifiche(creazione("UO-A"));

        limita(new Autorizzazioni().tuttiIDomini().tipi(idTipoA, idTipoB));
        mockMvc.perform(creazione("UO-A")).andExpect(status().isCreated());
    }

    // ── Unita' operativa salvata assente ─────────────────────────────────────────────

    @Test
    @DisplayName("UO salvata assente: vale l'ente creditore")
    void unitaSalvataAssente() throws Exception {
        creaPosizione();
        azzeraUnitaOperativaSalvata();

        limita(new Autorizzazioni().unita(idUoA).tuttiITipi());
        rifiutataSenzaModifiche(patchPosizione());

        limita(new Autorizzazioni().unita(idUoEc).tuttiITipi());
        mockMvc.perform(patchPosizione()).andExpect(status().isOk());
    }

    @Test
    @DisplayName("UO salvata assente in un dominio senza EC: serve il dominio intero o il flag")
    void unitaSalvataAssenteSenzaEc() throws Exception {
        creaPosizione();
        azzeraUnitaOperativaSalvata();
        unitaOperativaRepository.deleteById(idUoEc);

        limita(new Autorizzazioni().unita(idUoA, idUoB).tuttiITipi());
        rifiutataSenzaModifiche(patchPosizione());

        limita(new Autorizzazioni().dominio(idDominio).tuttiITipi());
        mockMvc.perform(patchPosizione()).andExpect(status().isOk());

        limita(new Autorizzazioni().tuttiIDomini().tuttiITipi());
        mockMvc.perform(patchPosizione()).andExpect(status().isOk());
    }

    // ── Precedenze e appartenenza ────────────────────────────────────────────────────

    @Test
    @DisplayName("non autorizzata e in conflitto di stato: 403; con autorizzazioni: 409")
    void autorizzazionePrimaDelConflitto() throws Exception {
        creaPosizione();
        mockMvc.perform(cancellazioneDebitore(DEBITORE_2)).andExpect(status().isNoContent());

        limita(new Autorizzazioni().tuttiIDomini());
        rifiutataSenzaModifiche(cancellazioneDebitore(DEBITORE_1));

        limita(new Autorizzazioni().tuttiIDomini().tuttiITipi());
        mockMvc.perform(cancellazioneDebitore(DEBITORE_1)).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("un corpo non valido resta 400 anche senza autorizzazioni")
    void corpoNonValido() throws Exception {
        creaPosizione();
        limita(new Autorizzazioni());

        mockMvc.perform(patchOpzione(idOpzionePiano,
                "[ { \"op\": \"replace\", \"path\": \"/tipologia\", \"value\": \"x\" } ]"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("debitore e opzione devono appartenere alla posizione richiesta: 404")
    void risorseDiUnAltraPosizione() throws Exception {
        creaPosizione();
        String altraOpzione = "00000000-0000-0000-0000-000000000001";

        mockMvc.perform(patchOpzione(altraOpzione, ANNULLA)).andExpect(status().isNotFound());
        mockMvc.perform(aggiuntaPendenza(altraOpzione)).andExpect(status().isNotFound());
        mockMvc.perform(patchDebitore(DEBITORE_3)).andExpect(status().isNotFound());
        mockMvc.perform(cancellazioneDebitore(DEBITORE_3)).andExpect(status().isNotFound());
    }

    // ── Supporto ─────────────────────────────────────────────────────────────────────

    private static final String ANNULLA = "[ { \"op\": \"replace\", \"path\": \"/stato\", \"value\": \"ANNULLATA\" } ]";

    private final class Autorizzazioni {
        private boolean trusted;
        private boolean tuttiIDomini;
        private boolean tuttiITipi;
        private final List<Long> domini = new ArrayList<>();
        private final List<Long> unita = new ArrayList<>();
        private final List<Long> tipi = new ArrayList<>();

        Autorizzazioni trusted() {
            trusted = true;
            return this;
        }

        Autorizzazioni tuttiIDomini() {
            tuttiIDomini = true;
            return this;
        }

        Autorizzazioni tuttiITipi() {
            tuttiITipi = true;
            return this;
        }

        Autorizzazioni dominio(Long id) {
            domini.add(id);
            return this;
        }

        Autorizzazioni unita(Long... id) {
            unita.addAll(List.of(id));
            return this;
        }

        Autorizzazioni tipi(Long... id) {
            tipi.addAll(List.of(id));
            return this;
        }
    }

    private void limita(Autorizzazioni autorizzazioni) {
        UtenzaEntity utenza = utenzaRepository.findById(idUtenza).orElseThrow();
        utenza.setAutorizzazioneDominiStar(autorizzazioni.tuttiIDomini);
        utenza.setAutorizzazioneTipiVersStar(autorizzazioni.tuttiITipi);
        utenzaRepository.save(utenza);

        ApplicazioneEntity applicazione = applicazioneRepository.findByCodApplicazione(APP).orElseThrow();
        applicazione.setTrusted(autorizzazioni.trusted);
        applicazioneRepository.save(applicazione);

        utenzaDominioRepository.deleteAll();
        autorizzazioni.domini.forEach(id -> salvaRigaDominio(id, null));
        autorizzazioni.unita.forEach(id -> salvaRigaDominio(null, id));

        utenzaTipoVersamentoRepository.deleteAll();
        for (Long idTipo : autorizzazioni.tipi) {
            UtenzaTipoVersamentoEntity riga = new UtenzaTipoVersamentoEntity();
            riga.setIdUtenza(idUtenza);
            riga.setIdTipoVersamento(idTipo);
            utenzaTipoVersamentoRepository.save(riga);
        }
    }

    private void salvaRigaDominio(Long dominio, Long unita) {
        UtenzaDominioEntity riga = new UtenzaDominioEntity();
        riga.setIdUtenza(idUtenza);
        riga.setIdDominio(dominio);
        riga.setIdUo(unita);
        utenzaDominioRepository.save(riga);
    }

    private Long creaTipoPendenza(String codice, DominioEntity dominio) {
        TipoVersamentoEntity tipo = new TipoVersamentoEntity();
        tipo.setCodTipoVersamento(codice);
        tipo.setDescrizione(codice);
        tipo.setAbilitato(true);
        tipo.setPagaTerzi(false);
        tipo.setBoAbilitato(false);
        tipo.setPagAbilitato(false);
        tipo.setAvvMailPromAvvAbilitato(false);
        tipo.setAvvMailPromRicAbilitato(false);
        tipo.setAvvMailPromScadAbilitato(false);
        tipo.setAvvAppIoPromAvvAbilitato(false);
        tipo.setAvvAppIoPromRicAbilitato(false);
        tipo.setAvvAppIoPromScadAbilitato(false);
        tipo = tipoVersamentoRepository.save(tipo);
        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipo);
        override.setDominio(dominio);
        tipoVersamentoDominioRepository.save(override);
        return tipo.getId();
    }

    private void creaPosizione() throws Exception {
        String risposta = mockMvc.perform(creazione("UO-A"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        idPosizione = IdentificatorePosizioneDebitoria.comporre(APP, COD_DOMINIO, "DOC-1");
        idOpzionePiano = JsonPath.read(risposta, "$.debitori[0].opzioniPagamento[0].idOpzionePagamento");
    }

    /** La posizione di prova, portata nello stato richiesto dall'operazione. */
    private void preparaPosizione(Operazione operazione) throws Exception {
        creaPosizione();
        if (operazione == Operazione.RIPRISTINO) {
            mockMvc.perform(patchOpzione(idOpzionePiano, ANNULLA)).andExpect(status().isOk());
        }
    }

    private void azzeraUnitaOperativaSalvata() {
        new TransactionTemplate(transactionManager).executeWithoutResult(stato -> entityManager
                .createQuery("update PosizioneDebitoria p set p.idUnitaOperativa = null")
                .executeUpdate());
    }

    private List<String> contenutoDelDatabase() {
        return List.of("documenti", "pd_debitori", "debitori", "opzioni_pagamento", "versamenti",
                "singoli_versamenti").stream()
                .map(tabella -> tabella + jdbcTemplate.queryForList("select * from " + tabella + " order by id"))
                .toList();
    }

    private void rifiutataSenzaModifiche(MockHttpServletRequestBuilder richiesta) throws Exception {
        List<String> prima = contenutoDelDatabase();
        mockMvc.perform(richiesta).andExpect(status().isForbidden());
        assertThat(contenutoDelDatabase()).isEqualTo(prima);
    }

    private MockHttpServletRequestBuilder richiesta(Operazione operazione) {
        return switch (operazione) {
            case AGGIUNTA_OPZIONE -> autenticata(post(OPZIONI, APP, idPosizione))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("[ { \"identificativoDebitore\": \"%s\", \"opzionePagamento\": %s },"
                            .formatted(DEBITORE_1, rataUnica("nuova-1", "TIPO-A"))
                            + " { \"identificativoDebitore\": \"%s\", \"opzionePagamento\": %s } ]"
                                    .formatted(DEBITORE_2, rataUnica("nuova-2", "TIPO-B")));
            case AGGIUNTA_DEBITORE -> autenticata(post(DEBITORI, APP, idPosizione))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(debitore(DEBITORE_3, rataUnica("terzo", "TIPO-B")));
            case AGGIUNTA_PENDENZA -> aggiuntaPendenza(idOpzionePiano);
            // Il tipo salvato della rata e' TIPO-B, quello richiesto TIPO-A.
            case PUT_PENDENZA -> putPendenza("rata-b", "TIPO-A");
            case PATCH_POSIZIONE -> patchPosizione();
            case PATCH_DEBITORE -> patchDebitore(DEBITORE_1);
            case NOTIFICA_SEND -> patchOpzione(idOpzionePiano,
                    "[ { \"op\": \"replace\", \"path\": \"/sendAbilitato\", \"value\": true } ]");
            case ANNULLAMENTO -> patchOpzione(idOpzionePiano, ANNULLA);
            case RIPRISTINO -> patchOpzione(idOpzionePiano,
                    "[ { \"op\": \"replace\", \"path\": \"/stato\", \"value\": \"DISPONIBILE\" } ]");
            case CANCELLAZIONE_DEBITORE -> cancellazioneDebitore(DEBITORE_1);
        };
    }

    private MockHttpServletRequestBuilder creazione(String unitaOperativa) {
        String campoUnita = unitaOperativa == null ? "" : "\"idUnitaOperativa\": \"" + unitaOperativa + "\",";
        String piano = "{ \"tipologia\": \"PIANO_RATEALE\", \"pendenze\": [ %s, %s ] }"
                .formatted(pendenza("rata-a", "TIPO-A"), pendenza("rata-b", "TIPO-B"));
        return autenticata(post(POSIZIONI, APP))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "codDocumento": "DOC-1", "idDominio": "%s", %s "descrizione": "test",
                          "debitori": [ %s, %s ] }
                        """.formatted(COD_DOMINIO, campoUnita, debitore(DEBITORE_1, piano),
                        debitore(DEBITORE_2, rataUnica("unica", "TIPO-A"))));
    }

    private MockHttpServletRequestBuilder aggiuntaPendenza(String idOpzione) {
        return autenticata(post(OPZIONE + "/pendenze", APP, idPosizione, idOpzione))
                .contentType(MediaType.APPLICATION_JSON)
                .content(pendenza("rata-nuova", "TIPO-B"));
    }

    private MockHttpServletRequestBuilder putPendenza(String idPendenza, String tipo) {
        return autenticata(put("/pendenze/{idA2A}/{idPendenza}", APP, idPendenza))
                .contentType(MediaType.APPLICATION_JSON)
                .content(pendenza(idPendenza, tipo));
    }

    private MockHttpServletRequestBuilder patchPosizione() {
        return autenticata(patch(POSIZIONE, APP, idPosizione))
                .contentType(PATCH_MEDIA_TYPE)
                .content("[ { \"op\": \"replace\", \"path\": \"/descrizione\", \"value\": \"modificata\" } ]");
    }

    private MockHttpServletRequestBuilder patchDebitore(String identificativo) {
        return autenticata(patch(DEBITORE, APP, idPosizione, identificativo))
                .contentType(PATCH_MEDIA_TYPE)
                .content("[ { \"op\": \"replace\", \"path\": \"/soggetto/anagrafica\", \"value\": \"Nuovo Nome\" } ]");
    }

    private MockHttpServletRequestBuilder patchOpzione(String idOpzione, String corpo) {
        return autenticata(patch(OPZIONE, APP, idPosizione, idOpzione))
                .contentType(PATCH_MEDIA_TYPE)
                .content(corpo);
    }

    private MockHttpServletRequestBuilder cancellazioneDebitore(String identificativo) {
        return autenticata(delete(DEBITORE, APP, idPosizione, identificativo));
    }

    private static MockHttpServletRequestBuilder autenticata(MockHttpServletRequestBuilder richiesta) {
        return richiesta.with(httpBasic(APP, PASSWORD));
    }

    private static String debitore(String identificativo, String opzione) {
        return """
                { "soggetto": { "tipo": "F", "identificativo": "%s", "anagrafica": "Debitore di Prova" },
                  "opzioniPagamento": [ %s ] }
                """.formatted(identificativo, opzione);
    }

    private static String rataUnica(String idPendenza, String tipo) {
        return "{ \"tipologia\": \"SOLUZIONE_UNICA\", \"pendenze\": [ %s ] }".formatted(pendenza(idPendenza, tipo));
    }

    private static String pendenza(String idPendenza, String tipo) {
        return """
                { "idPendenza": "%s", "idTipoPendenza": "%s", "importo": 10.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "%s_1", "importo": 10.00,
                              "descrizione": "test", "codEntrata": "DIRITTI" } ] }
                """.formatted(idPendenza, tipo, idPendenza);
    }
}
