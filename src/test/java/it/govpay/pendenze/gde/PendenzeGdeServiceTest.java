package it.govpay.pendenze.gde;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import it.govpay.common.configurazione.service.ConfigurazioneService;
import it.govpay.common.gde.GdeEventInfo;

class PendenzeGdeServiceTest {

    @Test
    void l_applicazione_destinataria_e_copiata_nell_evento() {
        PendenzeGdeService service = new PendenzeGdeService(mock(ObjectMapper.class), Runnable::run,
                mock(ConfigurazioneService.class));

        var evento = service.convertToGdeEvent(GdeEventInfo.builder().idA2A("A2A-DESTINATARIA")
                .principal("BATCH").utente("mario.rossi").build());

        assertThat(evento.getIdA2A()).isEqualTo("A2A-DESTINATARIA");
        assertThat(evento.getParametriRichiesta().getPrincipal()).isEqualTo("BATCH");
        assertThat(evento.getParametriRichiesta().getUtente()).isEqualTo("mario.rossi");
    }
}
