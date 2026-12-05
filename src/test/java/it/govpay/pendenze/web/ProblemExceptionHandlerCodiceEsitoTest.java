package it.govpay.pendenze.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletRequest;

import it.govpay.pendenze.api.model.Problem;
import it.govpay.pendenze.exception.CasoRifiuto;
import it.govpay.pendenze.exception.ValidazioneNonSuperataException;

class ProblemExceptionHandlerCodiceEsitoTest {

    private final ProblemExceptionHandler handler = new ProblemExceptionHandler();

    private Problem rispostaA(String path, CasoRifiuto caso) {
        return handler.handleValidazioneNonSuperata(new ValidazioneNonSuperataException("rifiuto", caso),
                new MockHttpServletRequest("PUT", path)).getBody();
    }

    @ParameterizedTest
    @EnumSource(CasoRifiuto.class)
    @DisplayName("ogni caso di rifiuto della libreria ha il suo codice nella v2")
    void ogniCasoHaIlSuoCodiceNellaV2(CasoRifiuto caso) {
        assertThat(rispostaA("/v2/pendenze/A/1", caso)).isInstanceOfSatisfying(ProblemEsito.class,
                p -> assertThat(p.getCodice()).isEqualTo(CodiceEsito.da(caso).name()));
    }

    @Test
    @DisplayName("la risposta della v3 non ha i campi di esito")
    void nessunCampoDiEsitoNellaV3() {
        assertThat(rispostaA("/v3/pendenze/A/1", CasoRifiuto.VOCE_DUPLICATA)).isExactlyInstanceOf(Problem.class);
    }
}
