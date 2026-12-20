package it.govpay.pendenze.avviso;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import it.govpay.common.entity.DominioEntity;
import it.govpay.common.entity.StazioneEntity;
import it.govpay.common.utils.IuvUtils;
import it.govpay.pendenze.entity.OpzionePagamento;
import it.govpay.pendenze.entity.Pendenza;

/**
 * Qrcode/barcode e data di scadenza dell'avviso, riusati da {@link AvvisoPdfPayloadMapper} per
 * il PDF e dal wrapper v2 ({@code GET /avvisi/{idDominio}/{numeroAvviso}}) per il JSON.
 */
public final class AvvisoMapper {

    private AvvisoMapper() {
    }

    /**
     * Data di scadenza da stampare sull'avviso, vuota se l'avviso non ne riporta alcuna. Precedenza
     * di {@link DataAvvisoPagamento#risolviDataAvviso}.
     *
     * @param input dati di input della stampa, {@code null} se non ce ne sono
     * @param giorniValiditaSenzaData giorni da sommare alla data di creazione in mancanza di ogni
     *     altra data, {@code null} per non applicare il passo
     */
    public static LocalDate resolveDataScadenza(Pendenza pendenza, InputDataAvviso input,
            Integer giorniValiditaSenzaData) {
        OpzionePagamento opzione = pendenza.getOpzionePagamento();
        return DataAvvisoPagamento.risolviDataAvviso(input, pendenza.getProprieta(),
                aGiorno(pendenza.getDataValidita()), aGiorno(pendenza.getDataScadenza()),
                opzione == null ? null : opzione.getDataScadenza(), aGiorno(pendenza.getDataCreazione()),
                giorniValiditaSenzaData).orElse(null);
    }

    private static LocalDate aGiorno(OffsetDateTime data) {
        return data == null ? null : data.toLocalDate();
    }

    public static String buildQrcode(Pendenza pendenza, DominioEntity dominio) {
        return IuvUtils.buildQrCode002(dominio.getCodDominio(), dominio.getAuxDigit(), applicationCodeDi(dominio),
                pendenza.getIuv(), BigDecimal.valueOf(pendenza.getImporto()), pendenza.getNumeroAvviso());
    }

    public static String buildBarcode(Pendenza pendenza, DominioEntity dominio) {
        return IuvUtils.buildBarCode(dominio.getGln(), dominio.getAuxDigit(), applicationCodeDi(dominio),
                pendenza.getIuv(), BigDecimal.valueOf(pendenza.getImporto()), pendenza.getNumeroAvviso());
    }

    private static Integer applicationCodeDi(DominioEntity dominio) {
        StazioneEntity stazione = dominio.getStazione();
        return stazione != null ? stazione.getApplicationCode() : null;
    }
}
