package it.govpay.pendenze.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import it.govpay.common.auth.GovpayPasswordEncoder;
import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.repository.ApplicazioneRepository;

/**
 * Senza configurazione (elenco vuoto, valore predefinito) nessuna delega e' attiva: nemmeno
 * un'applicazione con diritti pieni opera per conto di un'altra.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DelegaDisattivataIntegrationTest {

    private static final String PASSWORD = "test-password";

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

    @BeforeEach
    void creaApplicazioni() {
        creaApplicazione("BATCH-TRACCIATI");
        creaApplicazione("A2A-DESTINATARIA");
    }

    @AfterEach
    void pulisci() {
        applicazioneRepository.deleteAll();
        aclRepository.deleteAll();
        utenzaRepository.deleteAll();
    }

    @Test
    @DisplayName("con elenco vuoto un'applicazione non opera per conto di un'altra")
    void nessunaDelegaSenzaConfigurazione() throws Exception {
        mockMvc.perform(get("/posizioni-debitorie/{idA2A}/{id}", "A2A-DESTINATARIA", "qualsiasi")
                        .with(httpBasic("BATCH-TRACCIATI", PASSWORD)))
                .andExpect(status().isForbidden());
    }

    private void creaApplicazione(String codApplicazione) {
        UtenzaEntity utenza = new UtenzaEntity();
        utenza.setPrincipal(codApplicazione);
        utenza.setPrincipalOriginale(codApplicazione);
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

        applicazioneRepository.save(ApplicazioneEntity.builder()
                .codApplicazione(codApplicazione)
                .autoIuv(true)
                .firmaRicevuta("N")
                .trusted(true)
                .idUtenza(utenza.getId())
                .build());
    }
}
