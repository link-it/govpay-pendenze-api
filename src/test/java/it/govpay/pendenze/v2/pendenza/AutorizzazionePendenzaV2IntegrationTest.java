package it.govpay.pendenze.v2.pendenza;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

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
import it.govpay.pendenze.repository.PosizioneDebitoriaRepository;
import it.govpay.pendenze.security.AclEntity;
import it.govpay.pendenze.security.AclRepository;
import it.govpay.pendenze.security.UtenzaDominioEntity;
import it.govpay.pendenze.security.UtenzaDominioRepository;
import it.govpay.pendenze.security.UtenzaEntity;
import it.govpay.pendenze.security.UtenzaRepository;
import it.govpay.pendenze.security.UtenzaTipoVersamentoEntity;
import it.govpay.pendenze.security.UtenzaTipoVersamentoRepository;

/**
 * Autorizzazione su dominio, unita' operativa e tipo pendenza nelle scritture della v2. I casi sul
 * PUT si eseguono in creazione e in aggiornamento; ogni rifiuto lascia il database invariato.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AutorizzazionePendenzaV2IntegrationTest {

    private static final String APP = "A2A-AUTORIZZAZIONI-V2";
    private static final String PASSWORD = "test-password";
    private static final String COD_DOMINIO = "12345678901";
    private static final String PENDENZA = "pend-aut-1";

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

    private Long idUtenza;
    private Long idDominio;
    private Long idUoEc;
    private Long idUoA;
    private Long idUoB;
    private Long idTipo;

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

        TipoVersamentoEntity tipo = new TipoVersamentoEntity();
        tipo.setCodTipoVersamento("DIRITTI");
        tipo.setDescrizione("Diritti");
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
        idTipo = tipoVersamentoRepository.save(tipo).getId();
        TipoVersamentoDominioEntity override = new TipoVersamentoDominioEntity();
        override.setTipoVersamento(tipo);
        override.setDominio(dominio);
        tipoVersamentoDominioRepository.save(override);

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

    // ── PUT ──────────────────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: trusted senza autorizzazione sul dominio riceve 403")
    void putTrustedSenzaDominio(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, null);
        autorizza(true, false, true);

        rifiutataSenzaModifiche(putPendenza(COD_DOMINIO, null));
    }

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: UO indicata, la riga su un'altra UO dello stesso dominio non basta")
    void putUnitaIndicata(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, "UO-A");

        autorizza(true, false, true, riga(null, idUoB), riga(null, idUoEc));
        rifiutataSenzaModifiche(putPendenza(COD_DOMINIO, "UO-A"));

        autorizza(true, false, true, riga(null, idUoA));
        accettata(putPendenza(COD_DOMINIO, "UO-A"), aggiornamento);
    }

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: la riga sul dominio intero autorizza una UO indicata")
    void putRigaSulDominio(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, "UO-A");
        autorizza(true, false, true, riga(idDominio, null));

        accettata(putPendenza(COD_DOMINIO, "UO-A"), aggiornamento);
    }

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: UO omessa, basta una riga su una qualsiasi UO del dominio")
    void putUnitaOmessa(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, null);
        autorizza(true, false, true, riga(null, idUoB));

        accettata(putPendenza(COD_DOMINIO, null), aggiornamento);
    }

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: EC indicata richiede la riga su EC o sul dominio")
    void putEcIndicata(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, "EC");

        autorizza(true, false, true, riga(null, idUoA));
        rifiutataSenzaModifiche(putPendenza(COD_DOMINIO, "EC"));

        autorizza(true, false, true, riga(null, idUoEc));
        accettata(putPendenza(COD_DOMINIO, "EC"), aggiornamento);
    }

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: sul tipo pendenza trusted e' esente, le altre applicazioni no")
    void putTipo(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, null);

        autorizza(false, true, false);
        rifiutataSenzaModifiche(putPendenza(COD_DOMINIO, null));

        autorizza(true, true, false);
        accettata(putPendenza(COD_DOMINIO, null), aggiornamento);
    }

    @ParameterizedTest(name = "aggiornamento={0}")
    @ValueSource(booleans = { false, true })
    @DisplayName("PUT: senza il flag, dominio o UO inesistenti ricevono 403")
    void putDominioOUnitaInesistenti(boolean aggiornamento) throws Exception {
        prepara(aggiornamento, null);
        autorizza(true, false, true, riga(null, idUoA));

        rifiutataSenzaModifiche(putPendenza("99999999999", null));
        rifiutataSenzaModifiche(putPendenza(COD_DOMINIO, "UO-INESISTENTE"));
    }

    // ── PATCH ────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("PATCH: trusted senza autorizzazione sul dominio o sul tipo riceve 403")
    void patchTrustedSenzaAutorizzazioni() throws Exception {
        prepara(true, null);

        autorizza(true, false, true);
        rifiutataSenzaModifiche(patchAck());

        autorizza(true, true, false);
        rifiutataSenzaModifiche(patchAck());
    }

    @Test
    @DisplayName("PATCH: l'UO non si verifica, basta una riga su una qualsiasi UO del dominio")
    void patchRigaSuUnaUnitaQualsiasi() throws Exception {
        prepara(true, "UO-A");
        autorizza(true, false, false, riga(null, idUoB));
        autorizzaTipo();

        mockMvc.perform(patchAck()).andExpect(status().isOk());
    }

    // ── Supporto ─────────────────────────────────────────────────────────────────────

    /** Con {@code aggiornamento} la pendenza esiste gia', creata con autorizzazioni piene. */
    private void prepara(boolean aggiornamento, String unitaOperativa) throws Exception {
        if (aggiornamento) {
            mockMvc.perform(putPendenza(COD_DOMINIO, unitaOperativa)).andExpect(status().isCreated());
        }
    }

    private static UtenzaDominioEntity riga(Long dominio, Long unita) {
        UtenzaDominioEntity riga = new UtenzaDominioEntity();
        riga.setIdDominio(dominio);
        riga.setIdUo(unita);
        return riga;
    }

    private void autorizza(boolean trusted, boolean tuttiIDomini, boolean tuttiITipi,
            UtenzaDominioEntity... righe) {
        UtenzaEntity utenza = utenzaRepository.findById(idUtenza).orElseThrow();
        utenza.setAutorizzazioneDominiStar(tuttiIDomini);
        utenza.setAutorizzazioneTipiVersStar(tuttiITipi);
        utenzaRepository.save(utenza);

        ApplicazioneEntity applicazione = applicazioneRepository.findByCodApplicazione(APP).orElseThrow();
        applicazione.setTrusted(trusted);
        applicazioneRepository.save(applicazione);

        utenzaDominioRepository.deleteAll();
        for (UtenzaDominioEntity riga : righe) {
            riga.setIdUtenza(idUtenza);
            utenzaDominioRepository.save(riga);
        }
    }

    private void autorizzaTipo() {
        UtenzaTipoVersamentoEntity riga = new UtenzaTipoVersamentoEntity();
        riga.setIdUtenza(idUtenza);
        riga.setIdTipoVersamento(idTipo);
        utenzaTipoVersamentoRepository.save(riga);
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

    private void accettata(MockHttpServletRequestBuilder richiesta, boolean aggiornamento) throws Exception {
        ResultMatcher esito = aggiornamento ? status().isOk() : status().isCreated();
        mockMvc.perform(richiesta).andExpect(esito);
    }

    private MockHttpServletRequestBuilder putPendenza(String codDominio, String unitaOperativa) {
        String campoUnita = unitaOperativa == null ? "" : "\"idUnitaOperativa\": \"" + unitaOperativa + "\",";
        return put("/v2/pendenze/{idA2A}/{idPendenza}", APP, PENDENZA)
                .with(httpBasic(APP, PASSWORD))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "idTipoPendenza": "DIRITTI", "idDominio": "%s", %s "causale": "causale di prova",
                          "soggettoPagatore": { "tipo": "F", "identificativo": "RSSMRA80A01H501U",
                                                "anagrafica": "Mario Rossi" },
                          "importo": 10.00,
                          "voci": [ { "idVocePendenza": "voce-1", "importo": 10.00, "descrizione": "test",
                                      "codEntrata": "DIRITTI" } ] }
                        """.formatted(codDominio, campoUnita));
    }

    private MockHttpServletRequestBuilder patchAck() {
        return patch("/v2/pendenze/{idA2A}/{idPendenza}", APP, PENDENZA)
                .with(httpBasic(APP, PASSWORD))
                .contentType("application/json-patch+json")
                .content("[ { \"op\": \"REPLACE\", \"path\": \"/ack\", \"value\": false } ]");
    }
}
