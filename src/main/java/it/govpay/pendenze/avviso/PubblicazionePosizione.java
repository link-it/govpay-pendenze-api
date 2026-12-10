package it.govpay.pendenze.avviso;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.PosizioneDebitoria;
import it.govpay.pendenze.service.PosizioneDebitoriaService;

/**
 * Rifiuto della stampa degli avvisi di una posizione debitoria con {@code dataPubblicazione}
 * successiva alla data odierna.
 */
public final class PubblicazionePosizione {

    private static final DateTimeFormatter FORMATO_DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private PubblicazionePosizione() {
    }

    /**
     * Data di pubblicazione della posizione della pendenza, se successiva alla data odierna;
     * vuota se la posizione e' pubblicata o se la pendenza non ha opzione di pagamento.
     */
    public static Optional<LocalDate> pubblicazioneFutura(PosizioneDebitoriaService service, Pendenza pendenza) {
        if (pendenza.getOpzionePagamento() == null) {
            return Optional.empty();
        }
        PosizioneDebitoria posizione = pendenza.getOpzionePagamento().getPosizioneDebitoria();
        return service.isPubblicata(posizione) ? Optional.empty() : Optional.of(posizione.getDataPubblicazione());
    }

    /**
     * Come {@link #verifica(PosizioneDebitoriaService, PosizioneDebitoria, String)} per la
     * posizione della pendenza; una pendenza senza opzione di pagamento non ha posizione e non
     * e' soggetta al controllo.
     */
    public static void verifica(PosizioneDebitoriaService service, Pendenza pendenza, String idA2A) {
        if (pendenza.getOpzionePagamento() == null) {
            return;
        }
        PosizioneDebitoria posizione = pendenza.getOpzionePagamento().getPosizioneDebitoria();
        verifica(service, posizione, "idA2A: " + idA2A + " | codDocumento: " + posizione.getCodDocumento());
    }

    /**
     * @param riferimento riferimento della posizione riportato nel messaggio
     * @throws AvvisoDocumentoNonDisponibileException se la posizione non e' ancora pubblicata
     */
    public static void verifica(PosizioneDebitoriaService service, PosizioneDebitoria posizione,
            String riferimento) {
        if (!service.isPubblicata(posizione)) {
            throw new AvvisoDocumentoNonDisponibileException("La posizione debitoria [" + riferimento
                    + "] non è ancora pubblicata: la pubblicazione è prevista il "
                    + FORMATO_DATA.format(posizione.getDataPubblicazione()));
        }
    }
}
