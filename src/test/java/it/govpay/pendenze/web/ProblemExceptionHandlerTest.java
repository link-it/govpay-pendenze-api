package it.govpay.pendenze.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import it.govpay.pendenze.api.model.Problem;
import it.govpay.pendenze.avviso.StampeNotConfiguredException;
import it.govpay.pendenze.stato.ServizioNonDisponibileException;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Verifica isolata (nessun contesto Spring): riprodurre un vero conflitto di lock
 * ottimistico attraverso l'intero stack REST richiederebbe due transazioni davvero
 * concorrenti (thread reali) — fragile/flaky in una suite automatica. Qui si verifica solo
 * che l'handler traduca correttamente il tipo di eccezione nel {@code Problem} atteso,
 * chiamandolo direttamente.
 */
class ProblemExceptionHandlerTest {

    private final ProblemExceptionHandler handler = new ProblemExceptionHandler();

    /**
     * Un {@code OptimisticLockingFailureException} non tradotto dal chiamante (es.
     * {@code PosizioneDebitoriaService#attiva}/{@code annulla}, che la lasciano propagare
     * cosi' come arriva dal commit implicito di fine transazione) deve comunque diventare un
     * 409 applicativo, non cadere nel gestore generico (500).
     */
    @Test
    @DisplayName("un conflitto di lock ottimistico non tradotto dal chiamante diventa comunque 409, non 500")
    void optimisticLockingFailureDiventa409() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("PATCH");
        when(request.getRequestURI()).thenReturn("/posizioni-debitorie/A2A-TEST/pos-1/opzioni-pagamento/"
                + "3fa85f64-5717-4562-b3fc-2c963f66afa6");

        ResponseEntity<Problem> risposta = handler.handleOptimisticLockingFailure(
                new OptimisticLockingFailureException("conflitto simulato"), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(risposta.getBody().getStatus()).isEqualTo(409);
        assertThat(risposta.getBody().getDetail()).contains("modificata concorrentemente");
    }

    @Test
    @DisplayName("un fallimento di blocco sul database (attesa scaduta o deadlock) diventa 409, non 500")
    void fallimentoDiBloccoDiventa409() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("PUT");
        when(request.getRequestURI()).thenReturn("/pendenze/A2A-TEST/pendenza-1");

        ResponseEntity<Problem> risposta = handler.handleOptimisticLockingFailure(
                new CannotAcquireLockException("deadlock simulato"), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(risposta.getBody().getDetail()).doesNotContain("deadlock simulato");
    }

    @Test
    @DisplayName("NoResourceFoundException (URL inesistente) diventa 404, non 500")
    void noResourceFoundDiventa404() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/percorso-inesistente");

        ResponseEntity<Problem> risposta = handler.handleNotFound(
                new NoResourceFoundException(HttpMethod.GET, "/percorso-inesistente", null), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(risposta.getBody().getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("NoHandlerFoundException (URL inesistente) diventa 404, non 500")
    void noHandlerFoundDiventa404() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/percorso-inesistente");

        ResponseEntity<Problem> risposta = handler.handleNotFound(
                new NoHandlerFoundException("GET", "/percorso-inesistente", new HttpHeaders()), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(risposta.getBody().getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("Content-Type non supportato diventa 415, non 500, con dettaglio dei tipi ammessi")
    void mediaTypeNotSupportedDiventa415() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/posizioni-debitorie/A2A-TEST");

        ResponseEntity<Problem> risposta = handler.handleMediaTypeNotSupported(
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of(MediaType.APPLICATION_JSON)),
                request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(risposta.getBody().getStatus()).isEqualTo(415);
        assertThat(risposta.getBody().getDetail()).contains("text/plain").contains("application/json");
    }

    @Test
    @DisplayName("Accept incompatibile diventa 406, non 500")
    void mediaTypeNotAcceptableDiventa406() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/posizioni-debitorie/A2A-TEST");

        ResponseEntity<Problem> risposta = handler.handleMediaTypeNotAcceptable(
                new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON)), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.NOT_ACCEPTABLE);
        assertThat(risposta.getBody().getStatus()).isEqualTo(406);
    }

    @Test
    @DisplayName("metodo HTTP non ammesso diventa 405, non 500, con header Allow")
    void metodoNonAmmessoDiventa405() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/pendenze/A2A-TEST/pend-1/stampa");

        ResponseEntity<Problem> risposta = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("GET", Set.of("POST")), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(risposta.getBody().getStatus()).isEqualTo(405);
        assertThat(risposta.getHeaders().getAllow()).containsExactly(HttpMethod.POST);
        assertThat(risposta.getBody().getDetail()).contains("GET").contains("POST");
    }

    @Test
    @DisplayName("un errore del client di Spring MVC senza gestore dedicato mantiene il suo 4xx, non 500")
    void erroreClientSpringMvcMantieneLoStatus() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/pendenze/A2A-TEST");

        ResponseEntity<Problem> header = handler.handleGeneric(
                new ServletRequestBindingException("Header obbligatorio mancante: X-Test"), request);
        assertThat(header.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(header.getBody().getStatus()).isEqualTo(400);

        ResponseEntity<Problem> upload = handler.handleGeneric(new MaxUploadSizeExceededException(1024), request);
        assertThat(upload.getStatusCode().value()).isEqualTo(413);
    }

    @Test
    @DisplayName("un'eccezione applicativa non prevista resta 500, senza dettagli interni")
    void eccezioneNonPrevistaResta500() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/pendenze/A2A-TEST");

        ResponseEntity<Problem> risposta = handler.handleGeneric(new IllegalStateException("dettaglio interno"),
                request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(risposta.getBody().getDetail()).doesNotContain("dettaglio interno");
    }

    @Test
    @DisplayName("le risposte 503 riportano Retry-After (RAC_ROBUSTEZZA_002)")
    void servizioNonDisponibileDiventa503ConRetryAfter() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/v3/status");

        ResponseEntity<Problem> risposta = handler.handleServizioNonDisponibile(
                new ServizioNonDisponibileException("stato DOWN"), request);
        ResponseEntity<Problem> rispostaStampe = handler.handleServizioNonDisponibile(
                new StampeNotConfiguredException(), request);

        assertThat(risposta.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(risposta.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
        assertThat(rispostaStampe.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(rispostaStampe.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
    }

    @Test
    @DisplayName("gli errori v3 dichiarano charset=UTF-8 (BP-CONFIG-3), quelli v2 restano invariati")
    void charsetDichiaratoSoloSugliErroriV3() {
        HttpServletRequest richiestaV3 = mock(HttpServletRequest.class);
        when(richiestaV3.getRequestURI()).thenReturn("/govpay/v3/pendenze/A2A-TEST/pend-1");
        when(richiestaV3.getContextPath()).thenReturn("/govpay");
        HttpServletRequest richiestaV2 = mock(HttpServletRequest.class);
        when(richiestaV2.getRequestURI()).thenReturn("/govpay/v2/pendenze/A2A-TEST/pend-1");
        when(richiestaV2.getContextPath()).thenReturn("/govpay");

        ResponseEntity<Problem> rispostaV3 = handler.handleOptimisticLockingFailure(
                new OptimisticLockingFailureException("conflitto simulato"), richiestaV3);
        ResponseEntity<Problem> rispostaV2 = handler.handleOptimisticLockingFailure(
                new OptimisticLockingFailureException("conflitto simulato"), richiestaV2);

        assertThat(rispostaV3.getHeaders().getContentType())
                .isEqualTo(MediaType.valueOf("application/problem+json;charset=UTF-8"));
        assertThat(rispostaV2.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));
    }
}
