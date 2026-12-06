package it.govpay.pendenze.avviso;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import it.govpay.pendenze.entity.OpzionePagamento;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.PosizioneDebitoria;
import it.govpay.pendenze.service.PosizioneDebitoriaService;

class PubblicazionePosizioneTest {

    private final PosizioneDebitoriaService service = mock(PosizioneDebitoriaService.class);

    @Test
    @DisplayName("pendenza senza opzione di pagamento: nessuna posizione, nessun controllo e nessun errore")
    void pendenzaSenzaPosizione() {
        Pendenza pendenza = new Pendenza();

        assertDoesNotThrow(() -> PubblicazionePosizione.verifica(service, pendenza, "A2A"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("posizione non pubblicata: 422 col riferimento e la data in formato gg/mm/aaaa")
    void posizioneNonPubblicata() {
        PosizioneDebitoria posizione = new PosizioneDebitoria();
        posizione.setCodDocumento("DOC-1");
        posizione.setDataPubblicazione(LocalDate.of(2027, 1, 5));
        OpzionePagamento opzione = new OpzionePagamento();
        opzione.setPdDebitore(new it.govpay.pendenze.entity.PdDebitore());
        opzione.getPdDebitore().setPosizioneDebitoria(posizione);
        Pendenza pendenza = new Pendenza();
        pendenza.setOpzionePagamento(opzione);
        when(service.isPubblicata(posizione)).thenReturn(false);

        var e = assertThrows(AvvisoDocumentoNonDisponibileException.class,
                () -> PubblicazionePosizione.verifica(service, pendenza, "A2A"));
        assertTrue(e.getMessage().contains("[idA2A: A2A | codDocumento: DOC-1]"));
        assertTrue(e.getMessage().endsWith("prevista il 05/01/2027"));
    }
}
