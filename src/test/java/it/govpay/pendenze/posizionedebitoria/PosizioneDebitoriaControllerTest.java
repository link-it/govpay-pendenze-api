package it.govpay.pendenze.posizionedebitoria;

import org.springframework.test.web.servlet.ResultActions;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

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
import it.govpay.pendenze.identificativo.IdentificatorePosizioneDebitoria;
import it.govpay.pendenze.model.StatoPendenza;
import it.govpay.pendenze.repository.PosizioneDebitoriaRepository;
import it.govpay.pendenze.security.AclEntity;
import it.govpay.pendenze.security.AclRepository;
import it.govpay.pendenze.security.UtenzaEntity;
import it.govpay.pendenze.security.UtenzaRepository;
import it.govpay.pendenze.security.UtenzaTipoVersamentoEntity;
import it.govpay.pendenze.security.UtenzaTipoVersamentoRepository;
import it.govpay.pendenze.service.PosizioneDebitoriaService;

/**
 * Verifica {@code POST /posizioni-debitorie/{idA2A}} a livello di integrazione (contesto
 * Spring completo, DB H2 con lo schema reale — vedi {@code application-test.properties}):
 * il percorso felice e le risoluzioni di anagrafica (idA2A/idDominio/idTipoPendenza) che
 * questo endpoint introduce per primo in questo progetto.
 *
 * <p>{@code GeneratoreIuvStandard} (registrato automaticamente da
 * {@code PendenzeAutoConfiguration}, vedi il suo Javadoc) genera IUV/numeroAvviso reali:
 * nessuno stub di test necessario, a differenza di quanto inizialmente ipotizzato — il
 * dominio di test ha comunque bisogno di {@code auxDigit} valorizzato (colonna NOT NULL).</p>
 *
 * <p><b>Niente {@code @Transactional} sulla classe</b> (bug del lead, 2026-09-27, trovato
 * proprio rimuovendolo): {@code crea()} e' {@code @Transactional} di suo — se il test stesso
 * fosse anche transazionale, la propria transazione (propagazione REQUIRED) si limiterebbe
 * ad aderire a quella del test, che resta aperta per l'intera chiamata MockMvc e non commita
 * mai realmente finche' il test non finisce (rollback). Questo maschererebbe esattamente la
 * classe di bug per cui questo endpoint e' stato controllato in revisione (es. una relazione
 * LAZY letta dal converter dopo che {@code crea()} e' davvero tornato, con la sessione
 * Hibernate ormai chiusa — riproducibile solo se la transazione di {@code crea()} chiude
 * per davvero al suo ritorno, non se resta annidata in quella del test). La pulizia tra i
 * test avviene quindi esplicitamente in {@link #pulisci()}, non per rollback.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PosizioneDebitoriaControllerTest.BasicAuthDiDefaultConfig.class)
class PosizioneDebitoriaControllerTest {

    private static final String PRINCIPAL = "A2A-TEST";
    private static final String PASSWORD = "test-password";

    /**
     * Applica di default le credenziali dell'applicazione "A2A-TEST" a ogni richiesta
     * {@code mockMvc.perform(...)} di questa classe (bug del lead, 2026-09-29: senza
     * autenticazione ogni richiesta tornerebbe 401 prima di raggiungere il controller —
     * {@code verificaIdA2A} e' ora chiamata a inizio di ogni metodo). I pochi test che
     * impersonano un'applicazione diversa (es. {@code A2A-DOMINIO-IGNOTO}) sovrascrivono
     * queste credenziali con {@code .with(httpBasic(...))} sulla singola richiesta.
     */
    @TestConfiguration
    static class BasicAuthDiDefaultConfig {
        @Bean
        MockMvcBuilderCustomizer basicAuthDiDefaultCustomizer() {
            return builder -> builder.defaultRequest(
                    MockMvcRequestBuilders.get("/").with(httpBasic(PRINCIPAL, PASSWORD)));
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
    private UtenzaTipoVersamentoRepository utenzaTipoVersamentoRepository;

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
    private IbanAccreditoRepository ibanAccreditoRepository;

    @Autowired
    private UnitaOperativaRepository unitaOperativaRepository;

    @Autowired
    private PosizioneDebitoriaRepository posizioneDebitoriaRepository;

    @Autowired
    private PosizioneDebitoriaService posizioneDebitoriaService;

    private Long idDominio;

    @BeforeEach
    void creaAnagrafiche() {
        UtenzaEntity utenza = creaUtenza(PRINCIPAL, PASSWORD);
        utenza.setAutorizzazioneTipiVersStar(true);
        utenza = utenzaRepository.save(utenza);

        ApplicazioneEntity applicazione = ApplicazioneEntity.builder()
                .codApplicazione("A2A-TEST")
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(utenza.getId())
                .build();
        applicazioneRepository.save(applicazione);

        DominioEntity dominio = DominioEntity.builder()
                .codDominio("12345678901")
                .ragioneSociale("Comune di Test")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                // auxDigit 1 (EC monointermediato, IUV numerico di 17 cifre): a differenza di
                // 0 non richiede l'application code della stazione del dominio, che qui non
                // configuriamo (fuori scopo di questo test).
                .auxDigit(1)
                .build();
        dominio = dominioRepository.save(dominio);
        idDominio = dominio.getId();
        UnitaOperativaFixtures.salvaEc(unitaOperativaRepository, dominio);

        TipoVersamentoEntity tipoVersamento = nuovoTipoVersamento("DIRITTI_SEGRETERIA", "Diritti di segreteria");
        tipoVersamentoRepository.save(tipoVersamento);

        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipoVersamento);
        override.setDominio(dominioRepository.findById(idDominio).orElseThrow());
        tipoVersamentoDominioRepository.save(override);

        configuraTributoPerDominio("DIRITTI_SEGRETERIA", dominio);
    }

    /**
     * {@code codEntrata} di una voce RIFERIMENTO_ENTRATA va risolto contro {@code tipi_tributo}
     * (catalogo globale)/{@code tributi} (override per questo dominio) — bug del lead,
     * 2026-09-28: {@code VocePendenza} non aveva mai questa risoluzione, {@code codEntrata}
     * era una colonna aggiunta senza legame con l'anagrafica reale.
     */
    private void configuraTributoPerDominio(String codEntrata, DominioEntity dominio) {
        configuraTributoPerDominio(codEntrata, dominio, true);
    }

    private void configuraTributoPerDominio(String codEntrata, DominioEntity dominio, boolean abilitato) {
        TipoTributoEntity tipoTributo = new TipoTributoEntity();
        tipoTributo.setCodTributo(codEntrata);
        tipoTributo.setDescrizione(codEntrata);
        tipoTributoRepository.save(tipoTributo);

        TributoEntity tributo = new TributoEntity();
        tributo.setAbilitato(abilitato);
        tributo.setDominio(dominio);
        tributo.setTipoTributo(tipoTributo);
        tributoRepository.save(tributo);
    }

    /**
     * {@code tipi_versamento} ha 9 colonne {@code NOT NULL DEFAULT false} (configurazione
     * BO/PAG/avvisatura mail/AppIO, mai {@code null} su una riga reale) — valorizzate qui
     * esplicitamente a {@code false} ("nessuna integrazione attiva"), altrimenti l'INSERT
     * fallisce (il default SQL non si applica: Hibernate invia sempre un valore esplicito,
     * {@code NULL} se il campo Java non e' stato impostato).
     */
    private TipoVersamentoEntity nuovoTipoVersamento(String codTipoVersamento, String descrizione) {
        TipoVersamentoEntity tipoVersamento = new TipoVersamentoEntity();
        tipoVersamento.setCodTipoVersamento(codTipoVersamento);
        tipoVersamento.setDescrizione(descrizione);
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

    /**
     * Sostituisce il rollback automatico che avrebbe dato {@code @Transactional} — vedi
     * Javadoc di classe sul perche' non lo usiamo qui. Ordine: prima l'aggregato pendenza
     * (cascade su opzioni/pendenze/voci/soggetti), poi le anagrafiche — {@code tipi_vers_domini}
     * ha una FK reale verso {@code tipi_versamento} nello schema di test, va rimossa prima.
     */
    @AfterEach
    void pulisci() {
        posizioneDebitoriaRepository.deleteAll();
        utenzaTipoVersamentoRepository.deleteAll();
        tipoVersamentoDominioRepository.deleteAll();
        tipoVersamentoRepository.deleteAll();
        tributoRepository.deleteAll();
        tipoTributoRepository.deleteAll();
        ibanAccreditoRepository.deleteAll();
        unitaOperativaRepository.deleteAll();
        dominioRepository.deleteAll();
        applicazioneRepository.deleteAll();
        aclRepository.deleteAll();
        utenzaRepository.deleteAll();
    }

    /**
     * Nuova utenza per l'autenticazione Basic (verificata dal filter di govpay-common-auth
     * tramite {@code PendenzeGovpayPrincipalLoader}) — password codificata con lo stesso
     * {@link GovpayPasswordEncoder} usato dalla libreria per la verifica. Diritti pieni
     * ("RW", lettura+scrittura) sul servizio "API Pendenze": i pochi test che devono
     * verificare il rifiuto per diritti insufficienti usano
     * {@link #creaUtenza(String, String, String)} con diritti espliciti.
     */
    private UtenzaEntity creaUtenza(String principal, String password) {
        return creaUtenza(principal, password, "RW");
    }

    /**
     * Vedi Javadoc di {@link #creaUtenza(String, String)}. {@code diritti} e' la stringa
     * grezza della colonna {@code acl.diritti} ("R"/"W"/"RW"/"" — vuoto o {@code null} per
     * non creare affatto la riga ACL, come un'applicazione mai abilitata al servizio).
     */
    private UtenzaEntity creaUtenza(String principal, String password, String diritti) {
        UtenzaEntity utenza = new UtenzaEntity();
        utenza.setPrincipal(principal);
        utenza.setPrincipalOriginale(principal);
        utenza.setAbilitato(true);
        // false di default (nessun'utenza di questa classe ha in realta' un'autorizzazione
        // "star" ai tipi versamento): le applicazioni "trusted" bypassano comunque il
        // controllo, vedi AutorizzazioneAmbiti#verificaTipiPendenza.
        utenza.setAutorizzazioneTipiVersStar(false);
        // Autorizzazione su tutti i domini: i rifiuti per dominio e unita' operativa sono
        // verificati in AutorizzazioneAmbitiIntegrationTest.
        utenza.setAutorizzazioneDominiStar(true);
        utenza.setPassword(passwordEncoder.encode(password));
        utenza = utenzaRepository.save(utenza);

        if (diritti != null && !diritti.isBlank()) {
            AclEntity acl = new AclEntity();
            acl.setServizio("API Pendenze");
            acl.setDiritti(diritti);
            acl.setIdUtenza(utenza.getId());
            aclRepository.save(acl);
        }

        return utenza;
    }

    /**
     * Sovrascrive per una singola richiesta le credenziali di default applicate da
     * {@link BasicAuthDiDefaultConfig} (bug del lead, 2026-09-29: {@code .with(httpBasic(...))}
     * da solo AGGIUNGE un secondo header {@code Authorization} invece di sostituirlo —
     * {@code defaultRequest} lo ha gia' impostato prima che i {@code RequestPostProcessor}
     * vengano applicati — e il server autentica con il primo dei due, quello di default).
     */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor comeApplicazione(
            String principal, String password) {
        return request -> {
            request.removeHeader(org.springframework.http.HttpHeaders.AUTHORIZATION);
            return httpBasic(principal, password).postProcessRequest(request);
        };
    }

    @Test
    void creaUnaPosizioneDebitoriaConUnaPendenzaInUnicaSoluzione() throws Exception {
        String body = """
                {
                  "codDocumento": "CERT2026-000058",
                  "idDominio": "12345678901",
                  "descrizione": "Diritti di segreteria - certificato di residenza",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y", "anagrafica": "Paola Ferrari" },
                                  "opzioniPagamento": [
                    {
                      "tipologia": "SOLUZIONE_UNICA",
                      "pendenze": [
                        {
                          "idPendenza": "CERT2026-000058-UNICA",
                          "idTipoPendenza": "DIRITTI_SEGRETERIA",
                          "importo": 16.00,
                          "voci": [
                            {
                              "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "CERT2026-000058-UNICA_1",
                              "importo": 16.00,
                              "descrizione": "Diritti di segreteria - certificato di residenza",
                              "codEntrata": "DIRITTI_SEGRETERIA"
                            }
                          ]
                        }
                      ]
                    }
                  ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.valueOf("application/json;charset=UTF-8")))
                .andExpect(jsonPath("$.idA2A").value("A2A-TEST"))
                .andExpect(jsonPath("$.idPosizioneDebitoria")
                        .value(IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "CERT2026-000058")))
                .andExpect(jsonPath("$.idDominio").value("12345678901"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].tipologia").value("SOLUZIONE_UNICA"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].stato").value("DISPONIBILE"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].idOpzionePagamento").value(notNullValue()))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].idPendenza")
                        .value("CERT2026-000058-UNICA"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].idTipoPendenza")
                        .value("DIRITTI_SEGRETERIA"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].numeroAvviso").value(notNullValue()))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].iuv").value(notNullValue()))
                // Bug del lead, 2026-09-27: toDto() non copiava soggettiDebitori — una
                // richiesta con un debitore tornava con "soggettiDebitori":[].
                .andExpect(jsonPath("$.debitori.length()").value(1))
                .andExpect(jsonPath("$.debitori[0].soggetto.identificativo").value("FRRPLA90C41H501Y"))
                .andExpect(jsonPath("$.debitori[0].soggetto.anagrafica").value("Paola Ferrari"));
    }

    @Test
    @DisplayName("crea con successo una voce ENTRATA, risolvendo ibanAccredito/ibanAppoggio contro "
            + "l'anagrafica censita (bug del lead, 2026-09-28: prima erano stringhe libere, mai validate)")
    void creaUnaVoceEntrataRisolveIbanAccreditoEAppoggio() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        salvaIban("IT60X0542811101000000123456", dominio);
        salvaIban("IT60X0542811101000000999999", dominio);

        String body = """
                {
                  "codDocumento": "pos-entrata-1",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-entrata-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "ENTRATA", "idVocePendenza": "voce-entrata-1", "importo": 16.00,
                                  "descrizione": "test", "ibanAccredito": "IT60X0542811101000000123456",
                                  "ibanAppoggio": "IT60X0542811101000000999999", "tassonomia": "9/0101002IM/" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("crea con successo una voce ENTRATA con tassonomia comprensiva del MotivoGiuridico libero "
            + "che alcuni clienti accodano con un ulteriore '/' (chiarimento del lead, 2026-09-28)")
    void creaUnaVoceEntrataConTassonomiaEMotivoGiuridicoLibero() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        salvaIban("IT60X0542811101000000123456", dominio);

        String body = """
                {
                  "codDocumento": "pos-entrata-motivo",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-entrata-motivo",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "ENTRATA", "idVocePendenza": "voce-entrata-motivo", "importo": 16.00,
                                  "descrizione": "test", "ibanAccredito": "IT60X0542811101000000123456",
                                  "tassonomia": "9/0101002IM//rif.pratica123" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    private void salvaIban(String codIban, DominioEntity dominio) {
        salvaIban(codIban, dominio, true);
    }

    private void salvaIban(String codIban, DominioEntity dominio, boolean abilitato) {
        IbanAccreditoEntity iban = new IbanAccreditoEntity();
        iban.setCodIban(codIban);
        iban.setPostale(false);
        iban.setAbilitato(abilitato);
        iban.setDominio(dominio);
        ibanAccreditoRepository.save(iban);
    }

    private void salvaUnitaOperativa(String codUo, DominioEntity dominio, boolean abilitato) {
        UnitaOperativaEntity unitaOperativa = new UnitaOperativaEntity();
        unitaOperativa.setCodUo(codUo);
        unitaOperativa.setAbilitato(abilitato);
        unitaOperativa.setDominio(dominio);
        unitaOperativaRepository.save(unitaOperativa);
    }

    /**
     * Bug riscontrato: un elemento {@code null} nell'array {@code voci} superava la bean
     * validation (che cascata solo sugli elementi non null) e falliva con un 500 non gestito
     * dentro {@code PosizioneDebitoriaMapper#toVocePendenza} — condiviso dal path di
     * creazione e da quello di aggiornamento ({@code PUT .../pendenze/{idA2A}/{idPendenza}}).
     */
    @Test
    @DisplayName("rifiuta con 400 (non 500) un elemento null in 'voci' anche in creazione")
    void rifiutaConBadRequestSeVoceNulla() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-voce-null",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ null ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("rifiuta con 400 (non 201) un tributo disabilitato per il dominio (bug del lead, "
            + "2026-09-29: il mapper verificava solo che il tributo fosse censito, non abilitato — "
            + "v2 lo rifiuta, TRB_001)")
    void rifiutaConBadRequestSeTributoDisabilitato() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        configuraTributoPerDominio("TRIBUTO-DISABILITATO", dominio, false);

        String body = """
                {
                  "codDocumento": "pos-tributo-disabilitato",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "TRIBUTO-DISABILITATO" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("rifiuta con 400 (non 201) un ibanAccredito disabilitato per il dominio (bug del "
            + "lead, 2026-09-29 — v2 lo rifiuta, VER_032)")
    void rifiutaConBadRequestSeIbanAccreditoDisabilitato() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        salvaIban("IT60X0542811101000000123456", dominio, false);

        String body = """
                {
                  "codDocumento": "pos-iban-accredito-disabilitato",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                  "descrizione": "test", "ibanAccredito": "IT60X0542811101000000123456",
                                  "tassonomia": "9/0101002IM/" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("rifiuta con 400 (non 201) un ibanAppoggio disabilitato per il dominio (bug del "
            + "lead, 2026-09-29 — v2 lo rifiuta, VER_034)")
    void rifiutaConBadRequestSeIbanAppoggioDisabilitato() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        salvaIban("IT60X0542811101000000123456", dominio, true);
        salvaIban("IT60X0542811101000000999999", dominio, false);

        String body = """
                {
                  "codDocumento": "pos-iban-appoggio-disabilitato",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                  "descrizione": "test", "ibanAccredito": "IT60X0542811101000000123456",
                                  "ibanAppoggio": "IT60X0542811101000000999999",
                                  "tassonomia": "9/0101002IM/" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("rifiuta con 400 (non 201) un'unita' operativa disabilitata per il dominio (stesso "
            + "bug di tributo/IBAN, trovato per analogia il 2026-09-29 — v2 lo rifiuta, UOP_001)")
    void rifiutaConBadRequestSeUnitaOperativaDisabilitata() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        salvaUnitaOperativa("UO-DISABILITATA", dominio, false);

        String body = """
                {
                  "codDocumento": "pos-uo-disabilitata",
                  "idDominio": "12345678901",
                  "idUnitaOperativa": "UO-DISABILITATA",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("rifiuta con 404 (non 500) una voce RIFERIMENTO_ENTRATA con codEntrata non configurato "
            + "per il dominio")
    void rifiutaConNotFoundSeCodEntrataNonConfiguratoPerIlDominio() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-entrata-ignota",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "TRIBUTO-INESISTENTE" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("rifiuta con 404 (non 500) una voce ENTRATA con un IBAN non censito per il dominio")
    void rifiutaConNotFoundSeIbanAccreditoNonCensito() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-iban-ignoto",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                  "descrizione": "test", "ibanAccredito": "IT00Z0000000000000000000000",
                                  "tassonomia": "9/0101002IM/" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("crea con successo (201, non 500) per un dominio il cui prefisso IUV usa %(p): bug del "
            + "lead, 2026-09-27 — il converter non valorizzava codificaIuvTipoPendenza e le entita' "
            + "TipoVersamento/TipoVersamentoDominio non mappavano affatto codifica_iuv")
    void creaConPrefissoIuvCheUsaCodificaTipoPendenza() throws Exception {
        DominioEntity dominioConPrefisso = DominioEntity.builder()
                .codDominio("11111111111")
                .ragioneSociale("Comune con prefisso IUV")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .iuvPrefix("%(p)")
                .build();
        dominioConPrefisso = dominioRepository.save(dominioConPrefisso);
        UnitaOperativaFixtures.salvaEc(unitaOperativaRepository, dominioConPrefisso);

        TipoVersamentoEntity tipoVersamento = nuovoTipoVersamento("IMU", "Imposta Municipale Unica");
        tipoVersamento.setCodificaIuv("9902"); // deve risolvere in un prefisso numerico
        tipoVersamentoRepository.save(tipoVersamento);

        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipoVersamento);
        override.setDominio(dominioConPrefisso);
        tipoVersamentoDominioRepository.save(override);

        configuraTributoPerDominio("IMU", dominioConPrefisso);

        String body = """
                {
                  "codDocumento": "pos-prefisso-iuv",
                  "idDominio": "11111111111",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-prefisso-iuv",
                      "idTipoPendenza": "IMU",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "IMU" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                // Non l'IUV esatto (dipende da progressivo/check digit, non l'oggetto di questo
                // test): basta che il prefisso %(p) risolto in "9902" sia comparso davvero.
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].iuv", startsWith("9902")));
    }

    @Test
    @DisplayName("rifiuta con 400 (non troncamento silenzioso) un giorni non intero — bug del lead, "
            + "2026-09-27: lo YAML ammetteva number, il converter usava intValue()")
    void rifiutaGiorniNonIntero() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-giorni-frazionario",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA_ENTRO",
                    "giorni": 1.9,
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("rifiuta con 400 un giorni superiore al limite (3650) — non un troncamento, ma il "
            + "vincolo esplicito aggiunto insieme al fix sul tipo intero")
    void rifiutaGiorniOltreIlLimite() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-giorni-eccessivo",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA_ENTRO",
                    "giorni": 999999999,
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    /**
     * Con l'autenticazione reale (govpay-common-auth) uno chiamante non puo' autenticarsi
     * come un'applicazione che non esiste: {@code verificaIdA2A} confronta idA2A col codice
     * dell'applicazione autenticata (qui "A2A-TEST", vedi {@link #BasicAuthDiDefaultConfig})
     * PRIMA di qualunque ricerca — lo scenario originale ("idA2A non censito", 404) e' quindi
     * ora irraggiungibile per un chiamante autenticato; il caso reale e' un mismatch di
     * identita' (403), come in v2 (bug del lead, 2026-09-29).
     */
    @Test
    void rifiutaConForbiddenSeIdA2ANonCorrispondeAllApplicazioneAutenticata() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-1",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-INESISTENTE")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void rifiutaConNotFoundSeIdDominioNonEsiste() throws Exception {
        String principal = "A2A-DOMINIO-IGNOTO";
        String password = "altra-password";
        UtenzaEntity altraUtenza = creaUtenza(principal, password);
        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(principal)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(altraUtenza.getId())
                .build());

        String body = """
                {
                  "codDocumento": "pos-1",
                  "idDominio": "00000000000",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", principal)
                        .with(comeApplicazione(principal, password))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    /**
     * Bug del lead, 2026-09-29: {@code verificaIdA2A} da solo verifica solo l'identita', non
     * i diritti ACL sul servizio "API Pendenze" (tabella condivisa {@code acl}) — in v2 questo
     * controllo era presente su ogni endpoint ({@code AuthorizationManager.isAuthorized(...,
     * Servizio.API_PENDENZE, Diritti.LETTURA/SCRITTURA)}, verificato PRIMA del controllo
     * idA2A). Qui l'applicazione autentica correttamente come se stessa ma non ha ALCUNA riga
     * ACL per "API Pendenze": deve essere rifiutata comunque.
     */
    @Test
    void rifiutaConForbiddenSeApplicazioneNonHaDirittoDiScritturaSuApiPendenze() throws Exception {
        String principal = "A2A-SENZA-ACL";
        String password = "senza-acl-password";
        UtenzaEntity utenzaSenzaAcl = creaUtenza(principal, password, null);
        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(principal)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(utenzaSenzaAcl.getId())
                .build());

        String body = """
                {
                  "codDocumento": "pos-1",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", principal)
                        .with(comeApplicazione(principal, password))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(403));
    }

    /**
     * Come sopra, ma per il diritto di LETTURA: un'applicazione con SOLA scrittura ("W", senza
     * "R") deve essere rifiutata su un GET. Diverso dal caso precedente: qui l'ACL esiste, ma
     * non copre il diritto richiesto da questo endpoint.
     */
    @Test
    void rifiutaConForbiddenSeApplicazioneNonHaDirittoDiLetturaSuApiPendenze() throws Exception {
        String principal = "A2A-SOLA-SCRITTURA";
        String password = "sola-scrittura-password";
        UtenzaEntity utenzaSolaScrittura = creaUtenza(principal, password, "W");
        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(principal)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(utenzaSolaScrittura.getId())
                .build());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/pos-qualsiasi", principal)
                        .with(comeApplicazione(principal, password)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(403));
    }

    /**
     * Un'applicazione non {@code trusted}, senza autorizzazione "star" ne' una riga in
     * {@code utenze_tipo_vers}, e' rifiutata anche se il tipo pendenza e' censito e abilitato
     * per il dominio.
     */
    @Test
    void rifiutaConAccessoNegatoSeApplicazioneNonTrustedENonAutorizzataAlTipoPendenza() throws Exception {
        String principal = "A2A-NON-TRUSTED";
        String password = "non-trusted-password";
        UtenzaEntity utenzaNonTrusted = creaUtenza(principal, password);
        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(principal)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(false)
                .idUtenza(utenzaNonTrusted.getId())
                .build());

        String body = """
                {
                  "codDocumento": "pos-non-trusted",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", principal)
                        .with(comeApplicazione(principal, password))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
    }

    /**
     * Come sopra, ma l'utenza ha l'autorizzazione "star" ({@code
     * utenze.autorizzazione_tipi_vers_star}): nessuna riga esplicita in
     * {@code utenze_tipo_vers} necessaria, la richiesta va a buon fine.
     */
    @Test
    void accettaSeApplicazioneNonTrustedHaAutorizzazioneStarAiTipiVersamento() throws Exception {
        String principal = "A2A-NON-TRUSTED-STAR";
        String password = "non-trusted-star-password";
        UtenzaEntity utenza = creaUtenza(principal, password);
        utenza.setAutorizzazioneTipiVersStar(true);
        utenzaRepository.save(utenza);
        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(principal)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(false)
                .idUtenza(utenza.getId())
                .build());

        String body = """
                {
                  "codDocumento": "pos-non-trusted-star",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", principal)
                        .with(comeApplicazione(principal, password))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    /**
     * Come sopra, ma senza "star": l'autorizzazione arriva da una riga esplicita in
     * {@code utenze_tipo_vers} per il solo tipo pendenza usato dalla richiesta.
     */
    @Test
    void accettaSeApplicazioneNonTrustedHaAutorizzazioneEsplicitaAlTipoPendenza() throws Exception {
        String principal = "A2A-NON-TRUSTED-GRANT";
        String password = "non-trusted-grant-password";
        UtenzaEntity utenza = creaUtenza(principal, password);
        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(principal)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(false)
                .idUtenza(utenza.getId())
                .build());

        Long idTipoVersamento = tipoVersamentoRepository.findByCodTipoVersamento("DIRITTI_SEGRETERIA")
                .orElseThrow().getId();
        UtenzaTipoVersamentoEntity grant = new UtenzaTipoVersamentoEntity();
        grant.setIdUtenza(utenza.getId());
        grant.setIdTipoVersamento(idTipoVersamento);
        utenzaTipoVersamentoRepository.save(grant);

        String body = """
                {
                  "codDocumento": "pos-non-trusted-grant",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", principal)
                        .with(comeApplicazione(principal, password))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    /**
     * Bug del lead, 2026-09-29: la creazione accettava (201) sia un dominio disabilitato sia
     * un tipo pendenza disabilitato (globale o per il dominio) — {@link #risolviIdDominioAbilitato}/
     * {@link PosizioneDebitoriaMapper#risolviTipoVersamentoDominio} in
     * {@code PosizioneDebitoriaMapper} controllavano solo che l'anagrafica fosse CENSITA, mai
     * che fosse ABILITATA (a differenza dei controlli gia' presenti per UO/tributo/IBAN, che
     * non coprono questi tre casi). v2 lo fa in {@code VersamentoUtils}: {@code DOM_001}
     * (dominio), {@code TVR_001} (tipo pendenza globale), {@code TVD_001} (override per
     * dominio).
     */
    @Test
    void rifiutaConBadRequestSeDominioDisabilitato() throws Exception {
        dominioRepository.save(DominioEntity.builder()
                .codDominio("99999999999")
                .ragioneSociale("Comune disabilitato")
                .abilitato(false)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .build());

        String body = """
                {
                  "codDocumento": "pos-dominio-disabilitato",
                  "idDominio": "99999999999",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rifiutaConBadRequestSeTipoPendenzaGlobaleDisabilitato() throws Exception {
        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();

        TipoVersamentoEntity tipoVersamentoDisabilitato = nuovoTipoVersamento("TIPO-DISABILITATO", "Tipo disabilitato a livello globale");
        tipoVersamentoDisabilitato.setAbilitato(false);
        tipoVersamentoRepository.save(tipoVersamentoDisabilitato);

        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipoVersamentoDisabilitato);
        override.setDominio(dominio);
        tipoVersamentoDominioRepository.save(override);

        String body = """
                {
                  "codDocumento": "pos-tipo-globale-disabilitato",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "TIPO-DISABILITATO",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    /**
     * A differenza del test precedente, qui il tipo pendenza e' abilitato a livello globale:
     * la disabilitazione e' solo nell'override per QUESTO dominio ({@code tipi_vers_domini.abilitato
     * = false} esplicito, non {@code null}).
     */
    @Test
    void rifiutaConBadRequestSeTipoPendenzaDisabilitatoPerIlDominio() throws Exception {
        DominioEntity altroDominio = dominioRepository.save(DominioEntity.builder()
                .codDominio("88888888888")
                .ragioneSociale("Comune con tipo pendenza disabilitato")
                .abilitato(true)
                .intermediato(false)
                .scaricaFr(false)
                .auxDigit(1)
                .build());
        UnitaOperativaFixtures.salvaEc(unitaOperativaRepository, altroDominio);

        TipoVersamentoEntity tipoVersamentoGlobale = tipoVersamentoRepository.findByCodTipoVersamento("DIRITTI_SEGRETERIA")
                .orElseThrow();
        TipoVersamentoDominioEntity overrideDisabilitato = new TipoVersamentoDominioEntity();
        overrideDisabilitato.setTipoVersamento(tipoVersamentoGlobale);
        overrideDisabilitato.setDominio(altroDominio);
        overrideDisabilitato.setAbilitato(false);
        tipoVersamentoDominioRepository.save(overrideDisabilitato);

        // "DIRITTI_SEGRETERIA" e' un cod_tributo GLOBALE (unique) gia' censito da
        // creaAnagrafiche(): qui si aggiunge solo l'override per il NUOVO dominio, non un
        // secondo TipoTributoEntity (violerebbe unique_tipi_tributo_1).
        TipoTributoEntity tipoTributoGlobale = tipoTributoRepository.findByCodTributo("DIRITTI_SEGRETERIA")
                .orElseThrow();
        TributoEntity tributo = new TributoEntity();
        tributo.setAbilitato(true);
        tributo.setDominio(altroDominio);
        tributo.setTipoTributo(tipoTributoGlobale);
        tributoRepository.save(tributo);

        String body = """
                {
                  "codDocumento": "pos-tipo-dominio-disabilitato",
                  "idDominio": "88888888888",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rifiutaConConflictSeIdPosizioneDebitoriaGiaEsistente() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-duplicata",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "%s",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "%s", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted("pendenza-a", "voce-a")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted("pendenza-b", "voce-b")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    @DisplayName("GET restituisce la posizione appena creata, stesso contenuto della risposta del POST "
            + "(promessa esplicita dello YAML: \"risposta 201 = stesso payload di una GET\")")
    void getPosizioneDebitoriaTrovaLaPosizioneAppenaCreata() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-get-1",
                  "idDominio": "12345678901",
                  "descrizione": "test GET",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y", "anagrafica": "Paola Ferrari" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-get-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-get-1", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-get-1")))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.valueOf("application/json;charset=UTF-8")))
                .andExpect(jsonPath("$.idA2A").value("A2A-TEST"))
                .andExpect(jsonPath("$.idPosizioneDebitoria")
                        .value(IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-get-1")))
                .andExpect(jsonPath("$.descrizione").value("test GET"))
                .andExpect(jsonPath("$.debitori.length()").value(1))
                .andExpect(jsonPath("$.debitori[0].soggetto.identificativo").value("FRRPLA90C41H501Y"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].idPendenza").value("pendenza-get-1"));
    }

    @Test
    @DisplayName("idUnitaOperativa non appare in risposta se e' l'unita' operativa sintetica \"EC\" (bug trovato "
            + "il 2026-10-16: ogni superficie REST del legacy la sospende, qui non ancora)")
    void nonRestituisceIdUnitaOperativaSeECSintetica() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-uo-ec",
                  "idDominio": "12345678901",
                  "idUnitaOperativa": "EC",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-uo-ec",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-uo-ec", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idUnitaOperativa").doesNotExist());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-uo-ec")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUnitaOperativa").doesNotExist());
    }

    private String corpoSenzaUnitaOperativa(String codDocumento, String idPendenza, String idVocePendenza) {
        return """
                {
                  "codDocumento": "%s",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "%s",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "%s", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """.formatted(codDocumento, idPendenza, idVocePendenza);
    }

    @Test
    @DisplayName("crea senza idUnitaOperativa: la posizione salva l'id della unita' operativa EC del dominio, "
            + "che non appare in risposta")
    void creaSenzaUnitaOperativaSalvaLaUnitaOperativaEc() throws Exception {
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoSenzaUnitaOperativa("pos-uo-default", "pendenza-uo-default", "voce-uo-default")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idUnitaOperativa").doesNotExist());

        Long idEc = unitaOperativaRepository.findByCodUoAndDominioId("EC", idDominio).orElseThrow().getId();
        java.util.List<it.govpay.pendenze.entity.PosizioneDebitoria> posizioni = posizioneDebitoriaRepository.findAll();
        assertEquals(1, posizioni.size());
        assertEquals(idEc, posizioni.get(0).getIdUnitaOperativa());
    }

    @Test
    @DisplayName("crea senza idUnitaOperativa con la unita' operativa EC del dominio assente: 404, nessuna posizione")
    void creaSenzaUnitaOperativaConEcAssenteRispondeNotFound() throws Exception {
        unitaOperativaRepository.deleteAll();

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoSenzaUnitaOperativa("pos-uo-ec-assente", "pendenza-uo-ec-assente", "voce-uo-ec-assente")))
                .andExpect(status().isNotFound());

        assertEquals(0, posizioneDebitoriaRepository.count());
    }

    @Test
    @DisplayName("crea senza idUnitaOperativa con la unita' operativa EC disabilitata: 400, nessuna posizione")
    void creaSenzaUnitaOperativaConEcDisabilitataRispondeBadRequest() throws Exception {
        UnitaOperativaEntity ec = unitaOperativaRepository.findByCodUoAndDominioId("EC", idDominio).orElseThrow();
        ec.setAbilitato(false);
        unitaOperativaRepository.save(ec);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(corpoSenzaUnitaOperativa("pos-uo-ec-disab", "pendenza-uo-ec-disab", "voce-uo-ec-disab")))
                .andExpect(status().isBadRequest());

        assertEquals(0, posizioneDebitoriaRepository.count());
    }

    @Test
    @DisplayName("GET restituisce 404 se la posizione non esiste")
    void getPosizioneDebitoriaRestituisce404SeNonEsiste() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", "pos-inesistente"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(404));
    }

    private void creaPosizioneMinimaConDebitore(String idPosizioneDebitoria, String idDebitore) throws Exception {
        String body = """
                {
                  "codDocumento": "%s",
                  "idDominio": "12345678901",
                  "descrizione": "test ricerca",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "%s" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-%s",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-%s", "importo": 16.00,
                                  "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """.formatted(idPosizioneDebitoria, idDebitore, idPosizioneDebitoria, idPosizioneDebitoria);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} trova le posizioni del debitore indicato, non altre; "
            + "con total=true riporta anche il conteggio")
    void findPosizioniDebitorieTrovaLePosizioniDelDebitore() throws Exception {
        creaPosizioneMinimaConDebitore("pos-find-1", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-find-2", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-find-altro-debitore", "VRDGNN80A01H501W");

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("total", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.offset").value(0))
                .andExpect(jsonPath("$.pagination.limit").value(25))
                .andExpect(jsonPath("$.pagination.hasNextPage").value(false))
                .andExpect(jsonPath("$.pagination.totalResults").value(2))
                .andExpect(jsonPath("$.pagination.totalPages").value(1))
                .andExpect(jsonPath("$.results.length()").value(2))
                .andExpect(jsonPath("$.results[*].idPosizioneDebitoria",
                        org.hamcrest.Matchers.containsInAnyOrder(
                                IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-find-1"),
                                IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-find-2"))));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} pagina a offset (total=false, default): hasNextPage=true "
            + "quando ce ne sono altri e nessun totale, offset=2 restituisce il resto")
    void findPosizioniDebitoriePaginaAOffsetSegnalaHasNextPage() throws Exception {
        creaPosizioneMinimaConDebitore("pos-pagina-1", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-pagina-2", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-pagina-3", "FRRPLA90C41H501Y");

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.offset").value(0))
                .andExpect(jsonPath("$.pagination.limit").value(2))
                .andExpect(jsonPath("$.pagination.hasNextPage").value(true))
                .andExpect(jsonPath("$.pagination.totalResults").doesNotExist())
                .andExpect(jsonPath("$.results.length()").value(2));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("limit", "2")
                        .param("offset", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.offset").value(2))
                .andExpect(jsonPath("$.pagination.hasNextPage").value(false))
                .andExpect(jsonPath("$.results.length()").value(1));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} restituisce 400 (non 500) se manca idDebitore, obbligatorio")
    void findPosizioniDebitorieRestituisce400SeMancaIdDebitoreObbligatorio() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} restituisce 400 (non 500) se offset non e' un numero")
    void findPosizioniDebitorieRestituisce400SeOffsetNonENumerico() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("offset", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} restituisce 400 se offset e' negativo")
    void findPosizioniDebitorieRestituisce400SeOffsetNegativo() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("offset", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} applica fields: restituisce solo i campi richiesti")
    void findPosizioniDebitorieApplicaFields() throws Exception {
        creaPosizioneMinimaConDebitore("pos-fields-1", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-fields-2", "FRRPLA90C41H501Y");

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("limit", "1")
                        .param("fields", "idPosizioneDebitoria"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].idPosizioneDebitoria").exists())
                .andExpect(jsonPath("$.results[0].descrizione").doesNotExist())
                .andExpect(jsonPath("$.results[0].soggettiDebitori").doesNotExist())
                .andExpect(jsonPath("$.results[0].idA2A").doesNotExist());
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} paginazione a cursore: nextCursor porta al resto dei "
            + "risultati senza sovrapposizioni, ordinamento fisso dataCreazione desc/id desc")
    void findPosizioniDebitorieCursoreScorreSenzaSovrapposizioni() throws Exception {
        creaPosizioneMinimaConDebitore("pos-cursore-1", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-cursore-2", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-cursore-3", "FRRPLA90C41H501Y");

        MvcResult primaPagina = mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("cursor", "")
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").exists())
                .andExpect(jsonPath("$.results.length()").value(2))
                .andReturn();

        String nextCursor = com.jayway.jsonpath.JsonPath.read(
                primaPagina.getResponse().getContentAsString(), "$.nextCursor");

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("cursor", nextCursor)
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].idPosizioneDebitoria")
                        .value(IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-cursore-1")));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} rifiuta con 400 'offset' e 'cursor' insieme")
    void findPosizioniDebitorieRifiutaOffsetECursoreInsieme() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("offset", "0")
                        .param("cursor", ""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} rifiuta con 400 'sort' in modalita' cursore")
    void findPosizioniDebitorieRifiutaSortInModalitaCursore() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("cursor", "")
                        .param("sort", "dataCreazione:asc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} rifiuta con 400 'total=true' in modalita' cursore")
    void findPosizioniDebitorieRifiutaTotalInModalitaCursore() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("cursor", "")
                        .param("total", "true"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("GET /posizioni-debitorie/{idA2A} rifiuta con 400 un cursore malformato")
    void findPosizioniDebitorieRifiutaCursoreMalformato() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .param("idDebitore", "FRRPLA90C41H501Y")
                        .param("cursor", "non-e-un-cursore-valido"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    // ── PATCH /posizioni-debitorie/{idA2A}/{idPosizioneDebitoria} ──────────────────────────

    private static final String PATCH_MEDIA_TYPE = "application/json-patch+json";

    @Test
    @DisplayName("PATCH replace /descrizione aggiorna il campo, leggibile dalla GET successiva")
    void patchReplaceDescrizione() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-descrizione", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-descrizione"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/descrizione", "value": "nuova descrizione" } ]
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-descrizione")))
                .andExpect(jsonPath("$.descrizione").value("nuova descrizione"));
    }

    @Test
    @DisplayName("PATCH replace /dataPubblicazione, poi remove: rispettivamente valorizza e azzera il campo")
    void patchReplaceERemoveDataPubblicazione() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-datapub", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-datapub"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/dataPubblicazione", "value": "2026-06-15" } ]
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-datapub")))
                .andExpect(jsonPath("$.dataPubblicazione").value("2026-06-15"));

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-datapub"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "remove", "path": "/dataPubblicazione" } ]
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-datapub")))
                .andExpect(jsonPath("$.dataPubblicazione").doesNotExist());
    }

    @Test
    @DisplayName("PATCH rifiuta con 400 'remove' su /descrizione (obbligatoria)")
    void patchRifiutaRemoveSuDescrizione() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-remove-vietato", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-remove-vietato"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "remove", "path": "/descrizione" } ]
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/notificaSend", "/navNotifica", "/soggettiDebitori", "/debitori"})
    @DisplayName("PATCH rifiuta con 400 i campi che non appartengono piu' alla posizione: la notifica SEND e i "
            + "debitori non si aggiornano da qui")
    void patchRifiutaCampiDeiDebitori(String path) throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-campi-debitori", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-campi-debitori"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("[ { \"op\": \"replace\", \"path\": \"" + path + "\", \"value\": true } ]"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("PATCH rifiuta con 400 un path non supportato (es. opzioniPagamento non si aggiorna da qui)")
    void patchRifiutaPathNonSupportato() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-path-ignoto", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-path-ignoto"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/opzioniPagamento", "value": [] } ]
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("PATCH rifiuta con 400 un'operazione 'replace' senza 'value'")
    void patchRifiutaValueAssente() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-value-assente", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-value-assente"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/descrizione" } ]
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("PATCH rifiuta con 404 una posizione inesistente")
    void patchRifiutaPosizioneInesistente() throws Exception {
        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", "pos-inesistente")
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/descrizione", "value": "x" } ]
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("PATCH rifiuta con 400 un body assente")
    void patchRifiutaBodyAssente() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-body-assente", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-body-assente"))
                        .contentType(PATCH_MEDIA_TYPE))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("PATCH rifiuta con 400 (non 500) un body il cui array contiene un elemento null: [null]")
    void patchRifiutaElementoNulloNellArrayDiOperazioni() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-op-null", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-op-null"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("[ null ]"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("PATCH rifiuta con 400 (non 200) una descrizione di 141 caratteri, come in creazione (maxLength 140)")
    void patchRifiutaDescrizioneTroppoLunga() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-descr-lunga", "FRRPLA90C41H501Y");
        String descrizione141 = "x".repeat(141);

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-patch-descr-lunga"))
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/descrizione", "value": "%s" } ]
                                """.formatted(descrizione141)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    /**
     * Bug del lead, 2026-09-29: {@code CurrentApplicazioneService#get} lanciava
     * {@code IllegalStateException} (500) se il principal autenticato (credenziali VALIDE,
     * verificate dal filtro — {@code abilitato=true}) non risolveva a nessuna
     * {@link ApplicazioneEntity}: una condizione di dato reale (utenza censita senza
     * applicazione associata), non un errore di programmazione — deve essere 403
     * ({@link it.govpay.pendenze.web.AccessoNegatoException}), non un errore interno. La
     * stessa correzione si applica a {@code AclAuthorizer#utenzaAutenticata}, ma il diritto
     * ACL "RW" e' concesso qui apposta perche' il fallimento sotto test sia specificamente
     * quello di {@code CurrentApplicazioneService}, non quello (precedente, gia' testato) di
     * {@code AclAuthorizer}.
     */
    @Test
    void rifiutaConForbiddenSeUtenzaAutenticataNonHaApplicazioneAssociata() throws Exception {
        String principal = "A2A-SENZA-APPLICAZIONE";
        String password = "senza-applicazione-password";
        creaUtenza(principal, password, "RW");
        // Nessuna ApplicazioneEntity con idUtenza = questa utenza: deliberatamente orfana.

        String body = """
                {
                  "codDocumento": "pos-1",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA",
                    "pendenze": [ {
                      "idPendenza": "pendenza-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00, "descrizione": "test",
                                  "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", principal)
                        .with(comeApplicazione(principal, password))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento aggiunge una nuova opzione a una posizione esistente, "
            + "generando numeroAvviso/iuv per la nuova pendenza")
    void addOpzionePagamentoCreaConSuccesso() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-opzione", "FRRPLA90C41H501Y");

        String body = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pos-add-opzione-seconda",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-seconda", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-opzione"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.valueOf("application/json;charset=UTF-8")))
                .andExpect(jsonPath("$[0].idOpzionePagamento").value(notNullValue()))
                .andExpect(jsonPath("$[0].tipologia").value("SOLUZIONE_UNICA"))
                .andExpect(jsonPath("$[0].stato").value("DISPONIBILE"))
                .andExpect(jsonPath("$[0].pendenze.length()").value(1))
                .andExpect(jsonPath("$[0].pendenze[0].idPendenza").value("pos-add-opzione-seconda"))
                .andExpect(jsonPath("$[0].pendenze[0].numeroAvviso").value(notNullValue()))
                .andExpect(jsonPath("$[0].pendenze[0].iuv").value(notNullValue()));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-opzione")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento.length()").value(2));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento restituisce 404 se la posizione non esiste")
    void addOpzionePagamentoRestituisce404SeLaPosizioneNonEsiste() throws Exception {
        String body = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pendenza-1",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento",
                        "A2A-TEST", "pos-inesistente")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento rifiuta con 400 un body assente")
    void addOpzionePagamentoRifiutaConBadRequestSeBodyAssente() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-body-assente", "FRRPLA90C41H501Y");

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-body-assente"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    /**
     * Conferma che il controllo "tipo pendenza disabilitato per il dominio" (gap del lead,
     * 2026-09-29, {@link PosizioneDebitoriaMapper#risolviTipoVersamentoDominio}) si applica
     * anche a questo endpoint: e' riusato dallo stesso {@code toOpzionePagamento}, non
     * duplicato.
     */
    @Test
    @DisplayName("POST .../opzioni-pagamento rifiuta con 400 un tipo pendenza disabilitato per il dominio")
    void addOpzionePagamentoRifiutaConBadRequestSeTipoPendenzaDisabilitatoPerIlDominio() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-tipo-disab", "FRRPLA90C41H501Y");

        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        TipoVersamentoEntity tipoVersamentoDisabilitato = nuovoTipoVersamento("TIPO-DISABILITATO-OPZIONE",
                "Tipo disabilitato a livello globale, per questo test");
        tipoVersamentoDisabilitato.setAbilitato(false);
        tipoVersamentoRepository.save(tipoVersamentoDisabilitato);
        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipoVersamentoDisabilitato);
        override.setDominio(dominio);
        tipoVersamentoDominioRepository.save(override);

        String body = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pendenza-tipo-disabilitato",
                    "idTipoPendenza": "TIPO-DISABILITATO-OPZIONE",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-tipo-disab"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    /**
     * Bug del lead, 2026-09-29: la POST restituiva 201 (opzione DISPONIBILE creata) anche
     * quando la posizione aveva gia' un'opzione ATTIVATA — contraddice la regola dello YAML
     * secondo cui, dopo un pagamento, le alternative non sono piu' applicabili. Nessun
     * endpoint REST attiva ancora un'opzione direttamente: l'attivazione e' sempre un
     * EFFETTO della registrazione di un pagamento su una pendenza, mai un'azione
     * indipendente (vedi Javadoc di {@code PosizioneDebitoriaService#attiva}, privato) —
     * simulata qui chiamando {@code PosizioneDebitoriaService#registraEsitoPendenza}, come
     * farebbe il futuro motore di registrazione pagamenti.
     */
    @Test
    @DisplayName("POST .../opzioni-pagamento rifiuta con 409 se la posizione ha gia' un'opzione ATTIVATA")
    void addOpzionePagamentoRifiutaConConflictSeEsisteGiaUnaOpzioneAttivata() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-attivata", "FRRPLA90C41H501Y");
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pendenza-pos-opz-attivata",
                StatoPendenza.ESEGUITO);

        String body = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pos-opz-attivata-seconda",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-seconda", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-attivata"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    /**
     * Bug del lead, 2026-09-29: il dominio disabilitato DOPO la creazione della posizione non
     * impediva di aggiungerle una nuova opzione di pagamento — il nuovo mapper riusa i
     * controlli sui tipi pendenza ma non ricontrollava l'abilitazione del dominio (a
     * differenza della creazione).
     */
    @Test
    @DisplayName("POST .../opzioni-pagamento rifiuta con 400 se il dominio e' stato disabilitato dopo la creazione")
    void addOpzionePagamentoRifiutaConBadRequestSeDominioDisabilitatoDopoLaCreazione() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-dominio-disab", "FRRPLA90C41H501Y");

        DominioEntity dominio = dominioRepository.findByCodDominio("12345678901").orElseThrow();
        dominio.setAbilitato(false);
        dominioRepository.save(dominio);

        String body = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pos-opz-dominio-disab-2",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-seconda", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-dominio-disab"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    /**
     * Bug del lead, 2026-09-29: riusare l'idPendenza di una pendenza gia' esistente della
     * stessa applicazione falliva con 500 (vincolo UNIQUE {@code unique_versamenti_1} mai
     * tradotto), non con una risposta applicativa 4xx.
     */
    @Test
    @DisplayName("POST .../opzioni-pagamento rifiuta con 409 (non 500) un idPendenza gia' usato dalla stessa applicazione")
    void addOpzionePagamentoRifiutaConConflictSeIdPendenzaGiaUsato() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-id-dup", "FRRPLA90C41H501Y");

        String body = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pendenza-pos-opz-id-dup",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-x", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-id-dup"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    private String idOpzioneDi(String codDocumento) throws Exception {
        // Tutti i chiamanti creano la posizione con creaPosizioneMinimaConDebitore, sempre
        // sul dominio "12345678901" — vedi il suo corpo.
        String idPosizioneDebitoria = IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901",
                codDocumento);
        String risposta = mockMvc
                .perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", idPosizioneDebitoria))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(risposta, "$.debitori[0].opzioniPagamento[0].idOpzionePagamento");
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento/{id}/pendenze aggiunge una pendenza a un'opzione "
            + "SOLUZIONE_UNICA esistente, leggibile dalla GET successiva")
    void addPendenzaAggiungeAOpzioneSoluzioneUnicaEsistente() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-pendenza", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-add-pendenza");

        String body = """
                { "idPendenza": "pos-add-pendenza-seconda", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "importo": 16.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-seconda-add",
                              "importo": 16.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                """;

        mockMvc.perform(post(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}/pendenze", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pendenza"), idOpzione)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.valueOf("application/json;charset=UTF-8")))
                .andExpect(jsonPath("$.idPendenza").value("pos-add-pendenza-seconda"))
                .andExpect(jsonPath("$.numeroAvviso").value(notNullValue()))
                .andExpect(jsonPath("$.iuv").value(notNullValue()));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pendenza")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze.length()").value(2))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[1].idPendenza")
                        .value("pos-add-pendenza-seconda"));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento/{id}/pendenze restituisce 404 se l'opzione non esiste")
    void addPendenzaRestituisce404SeOpzioneNonEsiste() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-pendenza-404", "FRRPLA90C41H501Y");

        String body = """
                { "idPendenza": "pos-add-pendenza-404-x", "idTipoPendenza": "DIRITTI_SEGRETERIA", "importo": 16.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-x", "importo": 16.00,
                              "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                """;

        mockMvc.perform(post(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}/pendenze", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pendenza-404"), java.util.UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento/{id}/pendenze rifiuta con 400 un body assente")
    void addPendenzaRifiutaConBadRequestSeBodyAssente() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-pend-body", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-add-pend-body");

        mockMvc.perform(post(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}/pendenze", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pend-body"), idOpzione)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento/{id}/pendenze restituisce 409 se l'opzione non e' DISPONIBILE")
    void addPendenzaRestituisce409SeOpzioneNonDisponibile() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-pendenza-non-disp", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-add-pendenza-non-disp");
        mockMvc.perform(patch(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pendenza-non-disp"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" } ]
                                """))
                .andExpect(status().isOk());

        String body = """
                { "idPendenza": "pos-add-pendenza-non-disp-x", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "importo": 16.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-x", "importo": 16.00,
                              "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                """;

        mockMvc.perform(post(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}/pendenze", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pendenza-non-disp"), idOpzione)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento/{id}/pendenze rifiuta con 400 su un'opzione "
            + "SOLUZIONE_UNICA_ENTRO: ammette al massimo una pendenza (cardinalita' verificata "
            + "dal validatore di libreria, non da un controllo duplicato nel controller)")
    void addPendenzaRifiutaConBadRequestSeSuperaLaCardinalitaMassima() throws Exception {
        String body = """
                {
                  "codDocumento": "pos-add-pend-card",
                  "idDominio": "12345678901",
                  "descrizione": "test",
                  "debitori": [ { "soggetto": { "tipo": "F", "identificativo": "FRRPLA90C41H501Y" },
                                  "opzioniPagamento": [ {
                    "tipologia": "SOLUZIONE_UNICA_ENTRO",
                    "giorni": 30,
                    "pendenze": [ {
                      "idPendenza": "pendenza-card-1",
                      "idTipoPendenza": "DIRITTI_SEGRETERIA",
                      "importo": 16.00,
                      "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-1",
                                  "importo": 16.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                    } ]
                  } ] } ]
                }
                """;
        mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
        String idOpzione = idOpzioneDi("pos-add-pend-card");

        String bodyNuovaPendenza = """
                { "idPendenza": "pendenza-card-2", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "importo": 16.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-2", "importo": 16.00,
                              "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                """;

        mockMvc.perform(post(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}/pendenze", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pend-card"), idOpzione)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyNuovaPendenza))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento/{id}/pendenze rifiuta con 409 (non 500) un idPendenza "
            + "gia' usato dalla stessa applicazione")
    void addPendenzaRifiutaConConflictSeIdPendenzaGiaUsato() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-pendenza-id-dup", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-add-pendenza-id-dup");

        String body = """
                { "idPendenza": "pendenza-pos-add-pendenza-id-dup", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                  "importo": 16.00,
                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-x", "importo": 16.00,
                              "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                """;

        mockMvc.perform(post(
                        "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}/pendenze", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-add-pendenza-id-dup"), idOpzione)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} annulla l'opzione, leggibile dalla GET successiva")
    void updateOpzionePagamentoAnnullaConSuccesso() throws Exception {
        creaPosizioneMinimaConDebitore("pos-annulla-opz", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-annulla-opz");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-annulla-opz"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" } ]
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-annulla-opz")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].stato").value("ANNULLATA"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].stato").value("ANNULLATO"));
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} ripristina l'opzione annullata, con cascata NON_ESEGUITO "
            + "sulle sue pendenze")
    void updateOpzionePagamentoRipristinaConSuccesso() throws Exception {
        creaPosizioneMinimaConDebitore("pos-ripristina-opz", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-ripristina-opz");
        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-ripristina-opz"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" } ]
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-ripristina-opz"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "DISPONIBILE" } ]
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-ripristina-opz")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].stato").value("DISPONIBILE"))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].stato").value("NON_ESEGUITO"));
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} restituisce 409 se si tenta di ripristinare un'opzione gia' ATTIVATA")
    void updateOpzionePagamentoRipristinaRestituisceConflictSeGiaAttivata() throws Exception {
        creaPosizioneMinimaConDebitore("pos-ripristina-attivata", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-ripristina-attivata");
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pendenza-pos-ripristina-attivata",
                StatoPendenza.ESEGUITO);

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-ripristina-attivata"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "DISPONIBILE" } ]
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    /**
     * Bug riprodotto in revisione: attiva(A) annulla automaticamente B (ancora DISPONIBILE) e
     * le sue pendenze; senza il controllo sull'assenza di un'altra opzione ATTIVATA,
     * ripristina(B) la riportava DISPONIBILE anche con A ancora ATTIVATA, vanificando
     * l'esclusione reciproca (vedi Javadoc di {@code PosizioneDebitoriaService#ripristina}).
     */
    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} restituisce 409 se si tenta di ripristinare un'alternativa "
            + "gia' esclusa da un'altra opzione ormai ATTIVATA")
    void updateOpzionePagamentoRipristinaRestituisceConflictSeAltraOpzioneAttivata() throws Exception {
        creaPosizioneMinimaConDebitore("pos-rip-altb", "FRRPLA90C41H501Y");

        String bodyB = """
                [ { "identificativoDebitore": "FRRPLA90C41H501Y", "opzionePagamento":
                {
                  "tipologia": "SOLUZIONE_UNICA",
                  "pendenze": [ {
                    "idPendenza": "pos-rip-altb-b",
                    "idTipoPendenza": "DIRITTI_SEGRETERIA",
                    "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-b", "importo": 16.00,
                                "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ]
                }
                } ]
                """;
        String rispostaB = mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-rip-altb"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyB))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String idB = JsonPath.read(rispostaB, "$[0].idOpzionePagamento");

        // cascata: B -> ANNULLATA
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pendenza-pos-rip-altb", StatoPendenza.ESEGUITO);

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-rip-altb"), idB)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "DISPONIBILE" } ]
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} rifiuta con 400 un path diverso da /stato")
    void updateOpzionePagamentoRifiutaConBadRequestSePathNonSupportato() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-path-ignoto", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-opz-path-ignoto");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-path-ignoto"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/tipologia", "value": "PIANO_RATEALE" } ]
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400));
    }

    /**
     * L'attivazione e' innescata da un pagamento reale, mai da un PATCH del chiamante (vedi
     * Javadoc di {@code PosizioneDebitoriaMapper#validaPatchStatoOpzione}): rifiutata con lo
     * stesso 400 di qualunque altro valore non supportato.
     */
    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} rifiuta con 400 value=ATTIVATA: non raggiungibile da questo endpoint")
    void updateOpzionePagamentoRifiutaConBadRequestSeValoreAttivata() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-value-attivata", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-opz-value-attivata");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-value-attivata"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ATTIVATA" } ]
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} rifiuta con 400 un body assente")
    void updateOpzionePagamentoRifiutaConBadRequestSeBodyAssente() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-body-assente-2", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-opz-body-assente-2");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-body-assente-2"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("null"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} restituisce 404 se l'opzione non esiste")
    void updateOpzionePagamentoRestituisce404SeOpzioneNonEsiste() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-inesistente", "FRRPLA90C41H501Y");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-inesistente"), java.util.UUID.randomUUID().toString())
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" } ]
                                """))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(404));
    }

    /**
     * Bug potenziale verificato esplicitamente: {@code idOpzionePagamento} da solo non e'
     * legato a nessun controllo di appartenenza — deve essere il servizio a verificare che
     * appartenga davvero alla posizione indicata nel path, non solo che esista da qualche
     * parte (vedi Javadoc di {@code PosizioneDebitoriaService#annulla(String, String, UUID)}).
     */
    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} restituisce 404 se l'opzione esiste ma appartiene a un'altra posizione")
    void updateOpzionePagamentoRestituisce404SeOpzioneAppartieneAdAltraPosizione() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-altra-1", "FRRPLA90C41H501Y");
        creaPosizioneMinimaConDebitore("pos-opz-altra-2", "FRRPLA90C41H501Y");
        String idOpzioneDellAltra = idOpzioneDi("pos-opz-altra-2");

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-altra-1"), idOpzioneDellAltra)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" } ]
                                """))
                .andExpect(status().isNotFound());

        // L'opzione dell'ALTRA posizione non deve essere stata toccata dal tentativo rifiutato.
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-altra-2")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].stato").value("DISPONIBILE"));
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id} restituisce 409 se l'opzione e' gia' ATTIVATA")
    void updateOpzionePagamentoRestituisceConflictSeGiaAttivata() throws Exception {
        creaPosizioneMinimaConDebitore("pos-opz-gia-attivata", "FRRPLA90C41H501Y");
        String idOpzione = idOpzioneDi("pos-opz-gia-attivata");
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pendenza-pos-opz-gia-attivata",
                StatoPendenza.ESEGUITO);

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}", "A2A-TEST", IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-opz-gia-attivata"), idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("""
                                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" } ]
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(409));
    }

    // ── Piu' debitori, ciascuno con le proprie opzioni ───────────────────────────────

    private static final String DEBITORE_1 = "FRRPLA90C41H501Y";
    private static final String DEBITORE_2 = "BNCLRA85M41F205Z";

    private static String debitoreJson(String identificativo, String idPendenza, String extra) {
        return """
                { "soggetto": { "tipo": "F", "identificativo": "%s", "anagrafica": "Debitore %s" }, %s
                  "opzioniPagamento": [ { "tipologia": "SOLUZIONE_UNICA", "pendenze": [ {
                    "idPendenza": "%s", "idTipoPendenza": "DIRITTI_SEGRETERIA", "importo": 16.00,
                    "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA", "idVocePendenza": "voce-%s",
                                "importo": 16.00, "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ]
                  } ] } ] }
                """.formatted(identificativo, identificativo, extra, idPendenza, idPendenza);
    }

    private ResultActions postPosizione(String codDocumento, String debitori) throws Exception {
        String body = """
                { "codDocumento": "%s", "idDominio": "12345678901", "descrizione": "piu' debitori",
                  "debitori": [ %s ] }
                """.formatted(codDocumento, debitori);
        return mockMvc.perform(post("/posizioni-debitorie/{idA2A}", "A2A-TEST")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String creaPosizioneConDueDebitori(String codDocumento) throws Exception {
        postPosizione(codDocumento, debitoreJson(DEBITORE_1, codDocumento + "-d1", "") + ","
                + debitoreJson(DEBITORE_2, codDocumento + "-d2", "")).andExpect(status().isCreated());
        return IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", codDocumento);
    }

    @Test
    @DisplayName("creazione con due debitori: la lettura riporta ciascun debitore con le proprie opzioni e i propri "
            + "NAV, e l'anagrafica compare solo nei debitori")
    void creaConDueDebitoriLeggeOgniDebitoreConLeProprieOpzioni() throws Exception {
        String id = creaPosizioneConDueDebitori("pos-due-deb-lettura");

        String risposta = mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debitori.length()").value(2))
                .andExpect(jsonPath("$.debitori[0].soggetto.identificativo").value(DEBITORE_1))
                .andExpect(jsonPath("$.debitori[1].soggetto.identificativo").value(DEBITORE_2))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento.length()").value(1))
                .andExpect(jsonPath("$.debitori[1].opzioniPagamento.length()").value(1))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].pendenze[0].idPendenza")
                        .value("pos-due-deb-lettura-d1"))
                .andExpect(jsonPath("$.debitori[1].opzioniPagamento[0].pendenze[0].idPendenza")
                        .value("pos-due-deb-lettura-d2"))
                .andExpect(jsonPath("$.soggettiDebitori").doesNotExist())
                .andExpect(jsonPath("$.opzioniPagamento").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String nav1 = JsonPath.read(risposta, "$.debitori[0].opzioniPagamento[0].pendenze[0].numeroAvviso");
        String nav2 = JsonPath.read(risposta, "$.debitori[1].opzioniPagamento[0].pendenze[0].numeroAvviso");
        org.junit.jupiter.api.Assertions.assertNotEquals(nav1, nav2);
    }

    @Test
    @DisplayName("GET /pendenze/{idA2A}/{idPendenza}: la pendenza riporta il riferimento al debitore della propria "
            + "opzione (tipo e identificativo), non l'elenco dei debitori della posizione")
    void pendenzaRiportaIlDebitoreDellaPropriaOpzione() throws Exception {
        creaPosizioneConDueDebitori("pos-due-deb-pendenza");

        mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", "A2A-TEST", "pos-due-deb-pendenza-d2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debitore.tipo").value("F"))
                .andExpect(jsonPath("$.debitore.identificativo").value(DEBITORE_2))
                .andExpect(jsonPath("$.posizioneDebitoria.soggettiDebitori").doesNotExist())
                .andExpect(jsonPath("$.posizioneDebitoria.debitori").doesNotExist());
    }

    // ── Causale della pendenza: testo in chiaro, al massimo 140 caratteri ───────────

    private static String debitoreConCausale(String identificativo, String idPendenza, String causale) {
        return debitoreJson(identificativo, idPendenza, "").replace("\"idTipoPendenza\": \"DIRITTI_SEGRETERIA\",",
                "\"idTipoPendenza\": \"DIRITTI_SEGRETERIA\", \"causale\": \"" + causale + "\",");
    }

    @Test
    @DisplayName("la causale della pendenza si salva e si rilegge in chiaro, invariata, anche con accenti, simboli "
            + "e un testo simile al vecchio formato codificato")
    void causaleInChiaroSiRileggeInvariata() throws Exception {
        String[][] casi = {
                { "pos-causale-accenti", "Più però perché città" },
                { "pos-causale-simboli", "Diritti € 10,00 «saldo»" },
                { "pos-causale-01", "01 VEFSSSAyMDI2" } };
        for (String[] caso : casi) {
            postPosizione(caso[0], debitoreConCausale(DEBITORE_1, caso[0] + "-d1", caso[1]))
                    .andExpect(status().isCreated());

            mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", "A2A-TEST", caso[0] + "-d1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.causale").value(caso[1]));
        }
    }

    @Test
    @DisplayName("una causale di 140 caratteri e' accettata (maxLength 140)")
    void causaleDi140CaratteriAccettata() throws Exception {
        String causale140 = "Più € «saldo» " + "x".repeat(140 - "Più € «saldo» ".length());

        postPosizione("pos-causale-140", debitoreConCausale(DEBITORE_1, "pos-causale-140-d1", causale140))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", "A2A-TEST", "pos-causale-140-d1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.causale").value(causale140));
    }

    @Test
    @DisplayName("rifiuta con 400 (problem+json) una causale di 141 caratteri (maxLength 140)")
    void causaleDi141CaratteriRifiutata() throws Exception {
        postPosizione("pos-causale-141", debitoreConCausale(DEBITORE_1, "pos-causale-141-d1", "x".repeat(141)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.valueOf("application/problem+json;charset=UTF-8")))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("causale")));
    }

    @Test
    @DisplayName("la ricerca per idDebitore trova la posizione se corrisponde un qualunque debitore")
    void ricercaPerQualunqueDebitoreTrovaLaPosizione() throws Exception {
        creaPosizioneConDueDebitori("pos-due-deb-ricerca");

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST").queryParam("idDebitore", DEBITORE_2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].descrizione").value("piu' debitori"));
    }

    private static String debitoreConSend(String identificativo, String idPendenza, String campiOpzione) {
        return debitoreJson(identificativo, idPendenza, "").replace("\"tipologia\": \"SOLUZIONE_UNICA\",",
                "\"tipologia\": \"SOLUZIONE_UNICA\", " + campiOpzione);
    }

    @Test
    @DisplayName("sendNav senza sendAbilitato su un'opzione: 400")
    void sendNavSenzaSendAbilitatoRestituisce400() throws Exception {
        postPosizione("pos-send-senza-abilitato", debitoreConSend(DEBITORE_1, "pos-send-senza-abilitato-d1",
                "\"sendNav\": \"999999999999999999\","))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("sendNav di formato errato o uguale al numero avviso della pendenza che porta la notifica: 400")
    void sendNavNonValidoRestituisce400() throws Exception {
        postPosizione("pos-send-formato", debitoreConSend(DEBITORE_1, "pos-send-formato-d1",
                "\"sendAbilitato\": true, \"sendNav\": \"1234\","))
                .andExpect(status().isBadRequest());

        String uguale = debitoreConSend(DEBITORE_1, "pos-send-uguale-d1",
                "\"sendAbilitato\": true, \"sendNav\": \"100000000000000910\",")
                .replace("\"importo\": 16.00,", "\"numeroAvviso\": \"100000000000000910\", \"importo\": 16.00,");
        postPosizione("pos-send-uguale", uguale).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("numeroAvviso con check digit non valido per il dominio: 400, non un errore interno")
    void numeroAvvisoNonValidoRestituisce400() throws Exception {
        String d1 = debitoreJson(DEBITORE_1, "pos-nav-invalido-d1", "")
                .replace("\"importo\": 16.00,", "\"numeroAvviso\": \"100000000000000901\", \"importo\": 16.00,");
        postPosizione("pos-nav-invalido", d1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("sendAbilitato e sendNav sull'opzione: la posizione e' creata e la lettura li riporta, "
            + "mentre le altre opzioni restano senza notifica")
    void sendAbilitatoESendNavSullOpzione() throws Exception {
        String d1 = debitoreConSend(DEBITORE_1, "pos-send-ok-d1",
                "\"sendAbilitato\": true, \"sendNav\": \"999999999999999999\",");
        postPosizione("pos-send-ok", d1 + "," + debitoreJson(DEBITORE_2, "pos-send-ok-d2", ""))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", "pos-send-ok")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].sendAbilitato").value(true))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].sendNav").value("999999999999999999"))
                .andExpect(jsonPath("$.debitori[1].opzioniPagamento[0].sendAbilitato").value(false))
                .andExpect(jsonPath("$.debitori[0].notificaSend").doesNotExist());
    }

    private ResultActions patchOpzione(String codDocumento, String operazioni) throws Exception {
        return mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{id}",
                "A2A-TEST", idPosizione(codDocumento), idOpzioneDi(codDocumento))
                .contentType("application/json-patch+json").content(operazioni));
    }

    @Test
    @DisplayName("PATCH opzione: /sendAbilitato e /sendNav aggiornano la notifica SEND; senza /sendNav resta il salvato")
    void patchOpzioneAggiornaLaNotificaSend() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-send", DEBITORE_1);

        patchOpzione("pos-patch-send", """
                [ { "op": "replace", "path": "/sendAbilitato", "value": true },
                  { "op": "replace", "path": "/sendNav", "value": "999999999999999999" } ]
                """).andExpect(status().isOk());
        patchOpzione("pos-patch-send", """
                [ { "op": "replace", "path": "/sendAbilitato", "value": true } ]
                """).andExpect(status().isOk());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        idPosizione("pos-patch-send")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].sendAbilitato").value(true))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].sendNav").value("999999999999999999"));

        patchOpzione("pos-patch-send", """
                [ { "op": "replace", "path": "/sendAbilitato", "value": false } ]
                """).andExpect(status().isOk());
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        idPosizione("pos-patch-send")))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].sendAbilitato").value(false))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[0].sendNav").doesNotExist());
    }

    @Test
    @DisplayName("PATCH opzione: stato e notifica SEND nella stessa richiesta, sendNav senza sendAbilitato e "
            + "sendAbilitato rimosso sono 400")
    void patchOpzioneRifiutaRichiesteNonValide() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-send-ko", DEBITORE_1);

        patchOpzione("pos-patch-send-ko", """
                [ { "op": "replace", "path": "/stato", "value": "ANNULLATA" },
                  { "op": "replace", "path": "/sendAbilitato", "value": true } ]
                """).andExpect(status().isBadRequest());
        patchOpzione("pos-patch-send-ko", """
                [ { "op": "replace", "path": "/sendNav", "value": "999999999999999999" } ]
                """).andExpect(status().isBadRequest());
        patchOpzione("pos-patch-send-ko", """
                [ { "op": "remove", "path": "/sendAbilitato" } ]
                """).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PATCH opzione: la notifica SEND non si aggiorna se una pendenza dell'opzione e' pagata: 409")
    void patchOpzioneSendRifiutataSeUnaPendenzaEPagata() throws Exception {
        creaPosizioneMinimaConDebitore("pos-patch-send-pagata", DEBITORE_1);
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pendenza-pos-patch-send-pagata",
                StatoPendenza.ESEGUITO);

        patchOpzione("pos-patch-send-pagata", """
                [ { "op": "replace", "path": "/sendAbilitato", "value": true } ]
                """).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento aggiunge un'opzione a ciascun debitore, abbinata per identificativo")
    void addOpzioniPerOgniDebitore() throws Exception {
        String id = creaPosizioneConDueDebitori("pos-due-deb-add");
        String body = """
                [ { "identificativoDebitore": "%s", "opzionePagamento": { "tipologia": "PIANO_RATEALE",
                      "pendenze": [ { "idPendenza": "pos-due-deb-add-d2-r1", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                        "importo": 8.00, "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA",
                        "idVocePendenza": "v-d2-r1", "importo": 8.00, "descrizione": "t",
                        "codEntrata": "DIRITTI_SEGRETERIA" } ] },
                        { "idPendenza": "pos-due-deb-add-d2-r2", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                        "importo": 8.00, "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA",
                        "idVocePendenza": "v-d2-r2", "importo": 8.00, "descrizione": "t",
                        "codEntrata": "DIRITTI_SEGRETERIA" } ] } ] } },
                  { "identificativoDebitore": "%s", "opzionePagamento": { "tipologia": "PIANO_RATEALE",
                      "pendenze": [ { "idPendenza": "pos-due-deb-add-d1-r1", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                        "importo": 8.00, "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA",
                        "idVocePendenza": "v-d1-r1", "importo": 8.00, "descrizione": "t",
                        "codEntrata": "DIRITTI_SEGRETERIA" } ] },
                        { "idPendenza": "pos-due-deb-add-d1-r2", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                        "importo": 8.00, "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA",
                        "idVocePendenza": "v-d1-r2", "importo": 8.00, "descrizione": "t",
                        "codEntrata": "DIRITTI_SEGRETERIA" } ] } ] } } ]
                """.formatted(DEBITORE_2, DEBITORE_1);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", id)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", id))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento.length()").value(2))
                .andExpect(jsonPath("$.debitori[1].opzioniPagamento.length()").value(2))
                .andExpect(jsonPath("$.debitori[0].opzioniPagamento[1].pendenze[0].idPendenza")
                        .value("pos-due-deb-add-d1-r1"))
                .andExpect(jsonPath("$.debitori[1].opzioniPagamento[1].pendenze[0].idPendenza")
                        .value("pos-due-deb-add-d2-r1"));
    }

    @Test
    @DisplayName("POST .../opzioni-pagamento rifiuta con 400 una richiesta che non copre tutti i debitori")
    void addOpzioniRifiutaSeNonCopreTuttiIDebitori() throws Exception {
        String id = creaPosizioneConDueDebitori("pos-due-deb-add-parziale");
        String body = """
                [ { "identificativoDebitore": "%s", "opzionePagamento": { "tipologia": "SOLUZIONE_UNICA",
                      "pendenze": [ { "idPendenza": "pos-due-deb-add-parziale-x", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                        "importo": 8.00, "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA",
                        "idVocePendenza": "v-x", "importo": 8.00, "descrizione": "t",
                        "codEntrata": "DIRITTI_SEGRETERIA" } ] } ] } } ]
                """.formatted(DEBITORE_1);

        mockMvc.perform(post("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento", "A2A-TEST", id)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    // ── Aggiunta, modifica e rimozione di un debitore ────────────────────────────────

    private static final String DEBITORI_PATH = "/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/debitori";
    private static final String DEBITORE_PATH = DEBITORI_PATH + "/{identificativoDebitore}";

    private String idPosizione(String codDocumento) {
        return IdentificatorePosizioneDebitoria.comporre("A2A-TEST", "12345678901", codDocumento);
    }

    private ResultActions patchDebitore(String codDocumento, String identificativo, String operazioni)
            throws Exception {
        return mockMvc.perform(patch(DEBITORE_PATH, "A2A-TEST", idPosizione(codDocumento), identificativo)
                .contentType(PATCH_MEDIA_TYPE).content(operazioni));
    }

    @Test
    @DisplayName("POST .../debitori aggiunge un debitore con le sue opzioni (201); la posizione ne riporta due")
    void addDebitoreAggiungeIlDebitore() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-deb", DEBITORE_1);

        mockMvc.perform(post(DEBITORI_PATH, "A2A-TEST", idPosizione("pos-add-deb"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(debitoreJson(DEBITORE_2, "pos-add-deb-d2", "")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.soggetto.identificativo").value(DEBITORE_2))
                .andExpect(jsonPath("$.opzioniPagamento.length()").value(1))
                .andExpect(jsonPath("$.opzioniPagamento[0].pendenze[0].numeroAvviso").value(notNullValue()));

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        idPosizione("pos-add-deb")))
                .andExpect(jsonPath("$.debitori.length()").value(2))
                .andExpect(jsonPath("$.debitori[1].soggetto.identificativo").value(DEBITORE_2));
    }

    @Test
    @DisplayName("POST .../debitori rifiuta con 400 un identificativo gia' presente nella posizione")
    void addDebitoreRifiutaIdentificativoDuplicato() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-deb-dup", DEBITORE_1);

        mockMvc.perform(post(DEBITORI_PATH, "A2A-TEST", idPosizione("pos-add-deb-dup"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(debitoreJson(DEBITORE_1, "pos-add-deb-dup-x", "")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST .../debitori con un'opzione che ha sendNav senza sendAbilitato: 400")
    void addDebitoreSendNavSenzaSendAbilitato() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-deb-nav", DEBITORE_1);

        mockMvc.perform(post(DEBITORI_PATH, "A2A-TEST", idPosizione("pos-add-deb-nav"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(debitoreConSend(DEBITORE_2, "pos-add-deb-nav-d2",
                                "\"sendNav\": \"999999999999999999\",")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST .../debitori su una posizione con un'opzione ATTIVATA: 409")
    void addDebitoreRifiutaSeCePagamento() throws Exception {
        creaPosizioneMinimaConDebitore("pos-add-deb-pag", DEBITORE_1);
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pendenza-pos-add-deb-pag", StatoPendenza.ESEGUITO);

        mockMvc.perform(post(DEBITORI_PATH, "A2A-TEST", idPosizione("pos-add-deb-pag"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(debitoreJson(DEBITORE_2, "pos-add-deb-pag-d2", "")))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("PATCH .../debitori/{identificativo} modifica anagrafica e identificativo e restituisce il debitore")
    void updateDebitoreModificaAnagraficaEIdentificativo() throws Exception {
        creaPosizioneConDueDebitori("pos-upd-deb");

        patchDebitore("pos-upd-deb", DEBITORE_2, """
                [ { "op": "replace", "path": "/soggetto/anagrafica", "value": "Laura Bianchi" },
                  { "op": "replace", "path": "/soggetto/email", "value": "laura@example.org" },
                  { "op": "replace", "path": "/soggetto/identificativo", "value": "RSSMRA80A01H501U" } ]
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.soggetto.identificativo").value("RSSMRA80A01H501U"))
                .andExpect(jsonPath("$.soggetto.anagrafica").value("Laura Bianchi"))
                .andExpect(jsonPath("$.soggetto.email").value("laura@example.org"));

        // il vecchio identificativo non esiste piu'; il campo facoltativo si azzera con remove
        patchDebitore("pos-upd-deb", DEBITORE_2, "[ { \"op\": \"remove\", \"path\": \"/soggetto/email\" } ]")
                .andExpect(status().isNotFound());
        patchDebitore("pos-upd-deb", "RSSMRA80A01H501U",
                "[ { \"op\": \"remove\", \"path\": \"/soggetto/email\" } ]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.soggetto.email").doesNotExist());
    }

    @Test
    @DisplayName("PATCH .../debitori/{identificativo}: identificativo gia' usato da un altro debitore, path non supportato, "
            + "remove di un campo obbligatorio, tipo non valido, notificaSend senza nav: 400")
    void updateDebitoreRifiuti() throws Exception {
        creaPosizioneConDueDebitori("pos-upd-deb-ko");

        patchDebitore("pos-upd-deb-ko", DEBITORE_2,
                "[ { \"op\": \"replace\", \"path\": \"/soggetto/identificativo\", \"value\": \"" + DEBITORE_1 + "\" } ]")
                .andExpect(status().isBadRequest());
        patchDebitore("pos-upd-deb-ko", DEBITORE_2,
                "[ { \"op\": \"replace\", \"path\": \"/opzioniPagamento\", \"value\": [] } ]")
                .andExpect(status().isBadRequest());
        patchDebitore("pos-upd-deb-ko", DEBITORE_2,
                "[ { \"op\": \"remove\", \"path\": \"/soggetto/identificativo\" } ]")
                .andExpect(status().isBadRequest());
        patchDebitore("pos-upd-deb-ko", DEBITORE_2,
                "[ { \"op\": \"replace\", \"path\": \"/soggetto/tipo\", \"value\": \"X\" } ]")
                .andExpect(status().isBadRequest());
        patchDebitore("pos-upd-deb-ko", DEBITORE_2,
                "[ { \"op\": \"replace\", \"path\": \"/notificaSend\", \"value\": true } ]")
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/soggetto/nazione|12",
            "/soggetto/nazione|ita",
            "/soggetto/cellulare|3331234567",
            "/soggetto/identificativo|X",
            "/soggetto/anagrafica|{71}",
            "/soggetto/civico|{17}" })
    @DisplayName("PATCH .../debitori/{identificativo} applica i vincoli del contratto Soggetto ai valori modificati "
            + "(pattern e lunghezze): 400, non 200 e non un errore del database")
    void updateDebitoreApplicaIVincoliDelSoggetto(String path, String valore) throws Exception {
        creaPosizioneConDueDebitori("pos-upd-deb-vincoli");
        if (valore.startsWith("{")) {
            valore = "A".repeat(Integer.parseInt(valore.substring(1, valore.length() - 1)));
        }

        patchDebitore("pos-upd-deb-vincoli", DEBITORE_2,
                "[ { \"op\": \"replace\", \"path\": \"" + path + "\", \"value\": \"" + valore + "\" } ]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("PATCH .../debitori/{identificativo} accetta valori conformi al contratto Soggetto")
    void updateDebitoreAccettaValoriConformi() throws Exception {
        creaPosizioneConDueDebitori("pos-upd-deb-conformi");

        patchDebitore("pos-upd-deb-conformi", DEBITORE_2, """
                [ { "op": "replace", "path": "/soggetto/nazione", "value": "IT" },
                  { "op": "replace", "path": "/soggetto/cellulare", "value": "+39 333-1234567" } ]
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.soggetto.nazione").value("IT"))
                .andExpect(jsonPath("$.soggetto.cellulare").value("+39 333-1234567"));
    }

    @Test
    @DisplayName("PATCH .../opzioni-pagamento/{id}: un'opzione di un debitore rimosso non si ripristina (409)")
    void ripristinoOpzioneDiDebitoreRimossoRestituisce409() throws Exception {
        String id = creaPosizioneConDueDebitori("pos-rip-deb-rimosso");
        String idOpzione = JsonPath.read(
                mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST", id))
                        .andReturn().getResponse().getContentAsString(),
                "$.debitori[1].opzioniPagamento[0].idOpzionePagamento");
        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", id, DEBITORE_2)).andExpect(status().isNoContent());

        mockMvc.perform(patch("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/opzioni-pagamento/{idOpzionePagamento}",
                        "A2A-TEST", id, idOpzione)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("[ { \"op\": \"replace\", \"path\": \"/stato\", \"value\": \"DISPONIBILE\" } ]"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("DELETE .../debitori/{identificativo} rimuove logicamente il debitore: 204, sparisce dalla posizione "
            + "e dalle ricerche, la pendenza resta leggibile come ANNULLATO")
    void deleteDebitoreRimuoveLogicamente() throws Exception {
        creaPosizioneConDueDebitori("pos-del-deb");

        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-del-deb"), DEBITORE_2))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}", "A2A-TEST",
                        idPosizione("pos-del-deb")))
                .andExpect(jsonPath("$.debitori.length()").value(1))
                .andExpect(jsonPath("$.debitori[0].soggetto.identificativo").value(DEBITORE_1));
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}", "A2A-TEST").queryParam("idDebitore", DEBITORE_2))
                .andExpect(jsonPath("$.results.length()").value(0));
        mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", "A2A-TEST", "pos-del-deb-d2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stato").value("ANNULLATO"));

        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-del-deb"), DEBITORE_2))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-del-deb"), DEBITORE_2)
                        .contentType(PATCH_MEDIA_TYPE)
                        .content("[ { \"op\": \"replace\", \"path\": \"/soggetto/anagrafica\", \"value\": \"x\" } ]"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("PUT /pendenze/{idA2A}/{idPendenza} su una pendenza di un debitore rimosso: 409; la lettura resta "
            + "possibile come ANNULLATO")
    void updatePendenzaDiDebitoreRimossoRestituisce409() throws Exception {
        creaPosizioneConDueDebitori("pos-upd-pend-rimossa");
        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-upd-pend-rimossa"), DEBITORE_2))
                .andExpect(status().isNoContent());

        mockMvc.perform(put("/pendenze/{idA2A}/{idPendenza}", "A2A-TEST", "pos-upd-pend-rimossa-d2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "idPendenza": "pos-upd-pend-rimossa-d2", "idTipoPendenza": "DIRITTI_SEGRETERIA",
                                  "importo": 16.00,
                                  "voci": [ { "tipoRiferimento": "RIFERIMENTO_ENTRATA",
                                              "idVocePendenza": "voce-pos-upd-pend-rimossa-d2", "importo": 16.00,
                                              "descrizione": "test", "codEntrata": "DIRITTI_SEGRETERIA" } ] }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
        mockMvc.perform(get("/pendenze/{idA2A}/{idPendenza}", "A2A-TEST", "pos-upd-pend-rimossa-d2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stato").value("ANNULLATO"));
    }

    @Test
    @DisplayName("DELETE .../debitori/{identificativo}: l'unico debitore non si rimuove (409)")
    void deleteDebitoreUnicoRestituisce409() throws Exception {
        creaPosizioneMinimaConDebitore("pos-del-deb-unico", DEBITORE_1);

        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-del-deb-unico"), DEBITORE_1))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("DELETE .../debitori/{identificativo}: con un pagamento registrato nella posizione non si rimuove (409)")
    void deleteDebitoreConPagamentoRestituisce409() throws Exception {
        creaPosizioneConDueDebitori("pos-del-deb-pag");
        posizioneDebitoriaService.registraEsitoPendenza("A2A-TEST", "pos-del-deb-pag-d1", StatoPendenza.ESEGUITO);

        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-del-deb-pag"), DEBITORE_2))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("DELETE .../debitori/{identificativo}: un debitore sconosciuto: 404")
    void deleteDebitoreSconosciutoRestituisce404() throws Exception {
        creaPosizioneConDueDebitori("pos-del-deb-ignoto");

        mockMvc.perform(delete(DEBITORE_PATH, "A2A-TEST", idPosizione("pos-del-deb-ignoto"), "RSSMRA80A01H501U"))
                .andExpect(status().isNotFound());
    }
}
