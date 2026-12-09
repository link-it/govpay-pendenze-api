package it.govpay.pendenze.web;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import it.govpay.common.auth.PrincipalCaptureFilter;
import it.govpay.pendenze.gde.OperationIdHandlerInterceptor;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Logga ogni richiesta HTTP a livello INFO con metodo, path, status,
 * principal (se autenticato) e durata; se presenti, anche l'applicazione indicata da
 * {@code idA2A} nel path e l'operatore dichiarato da un'utenza delegata, letti dagli attributi
 * valorizzati da {@link OperationIdHandlerInterceptor} (mai direttamente dall'header, cosi'
 * l'operatore compare solo se a dichiararlo e' un'utenza delegata). Il {@code transactionId} e il
 * {@code correlationId} in MDC sono settati dal {@code TransactionIdFilter} di
 * govpay-common, quindi appaiono automaticamente nel formato di log.
 *
 * <p>L'ordine deve essere numericamente MAGGIORE dell'ordine di
 * {@code TransactionIdFilter} (default {@code HIGHEST_PRECEDENCE + 100}), non
 * minore: un filtro con ordine piu' basso avvolge quelli con ordine piu' alto
 * dall'esterno, quindi il suo blocco {@code finally} viene eseguito DOPO che
 * il filtro interno ha gia' ripulito il proprio contesto — qui l'MDC
 * risulterebbe gia' vuoto al momento del log.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 110)
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    private static final String ANONYMOUS = "<anonymous>";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long duration = System.currentTimeMillis() - start;
            if (log.isInfoEnabled()) {
                log.info("{} {} status={} duration={}ms principal={}{}{}",
                        request.getMethod(),
                        request.getRequestURI(),
                        response.getStatus(),
                        duration,
                        resolvePrincipal(request),
                        campo("idA2A", request, OperationIdHandlerInterceptor.IDA2A_ATTRIBUTE),
                        campo("utente", request, OperationIdHandlerInterceptor.UTENTE_ATTRIBUTE));
            }
        }
    }

    /**
     * {@code " nome=valore"}, o stringa vuota se l'attributo manca. Il valore e' fornito dal
     * client: i caratteri di controllo sono sostituiti perche' non possano spezzare la riga.
     */
    static String campo(String nome, HttpServletRequest request, String attributo) {
        Object valore = request.getAttribute(attributo);
        if (!(valore instanceof String s) || s.isBlank()) {
            return "";
        }
        return " " + nome + "=" + s.replaceAll("\\p{Cntrl}", "_");
    }

    private static String resolvePrincipal(HttpServletRequest request) {
        Object captured = request.getAttribute(PrincipalCaptureFilter.REQUEST_ATTRIBUTE);
        if (captured instanceof String s && !s.isBlank()) {
            return s;
        }
        return ANONYMOUS;
    }
}
