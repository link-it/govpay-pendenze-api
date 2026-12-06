package it.govpay.pendenze.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import it.govpay.common.auth.PrincipalCaptureFilter;
import it.govpay.pendenze.gde.OperationIdHandlerInterceptor;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    private final Logger logger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level livelloPrecedente;

    @BeforeEach
    void catturaIlLog() {
        livelloPrecedente = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void ripristinaIlLog() {
        logger.detachAppender(appender);
        logger.setLevel(livelloPrecedente);
    }

    private String rigaDiLog(String idA2A, String utente) throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/posizioni-debitorie/A2A-DESTINATARIA");
        when(request.getAttribute(PrincipalCaptureFilter.REQUEST_ATTRIBUTE)).thenReturn("BATCH");
        when(request.getAttribute(OperationIdHandlerInterceptor.IDA2A_ATTRIBUTE)).thenReturn(idA2A);
        when(request.getAttribute(OperationIdHandlerInterceptor.UTENTE_ATTRIBUTE)).thenReturn(utente);
        when(response.getStatus()).thenReturn(201);

        filter.doFilterInternal(request, response, mock(FilterChain.class));

        assertThat(appender.list).hasSize(1);
        return appender.list.get(0).getFormattedMessage();
    }

    @Test
    void registraApplicazioneEOperatoreSeValorizzati() throws Exception {
        assertThat(rigaDiLog("A2A-DESTINATARIA", "mario.rossi"))
                .contains("principal=BATCH idA2A=A2A-DESTINATARIA utente=mario.rossi");
    }

    @Test
    void nonAggiungeCampiSeAttributiAssenti() throws Exception {
        assertThat(rigaDiLog(null, null)).endsWith("principal=BATCH");
    }

    @Test
    void sostituisceICaratteriDiControlloDeiValoriDelClient() throws Exception {
        String riga = rigaDiLog("A2A\nFALSA", "mario\r\nrossi");

        assertThat(riga).doesNotContain("\n").doesNotContain("\r");
        assertThat(riga).contains("idA2A=A2A_FALSA").contains("utente=mario__rossi");
    }

    @Test
    void invocaLaCatenaDeiFiltriAncheConPrincipalAssente() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/pendenze/A2A-TEST");
        when(request.getAttribute(PrincipalCaptureFilter.REQUEST_ATTRIBUTE)).thenReturn(null);
        when(response.getStatus()).thenReturn(200);

        filter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void invocaLaCatenaDeiFiltriAncheSeSollevaEccezione() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/posizioni-debitorie/A2A-TEST");
        when(response.getStatus()).thenReturn(500);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> {
            org.mockito.Mockito.doThrow(new RuntimeException("boom")).when(chain).doFilter(request, response);
            filter.doFilterInternal(request, response, chain);
        }).isInstanceOf(RuntimeException.class);
    }
}
