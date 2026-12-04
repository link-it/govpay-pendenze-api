package it.govpay.pendenze.web;

import it.govpay.pendenze.exception.CasoRifiuto;

/** Codici di esito del core GovPay restituiti nelle risposte di errore della v2. */
public enum CodiceEsito {
    APP_000, APP_001,
    DOM_000, DOM_001,
    UOP_000, UOP_001,
    TVR_000, TVR_001,
    TVD_000, TVD_001,
    TRB_000, TRB_001,
    VER_001, VER_002, VER_003, VER_004, VER_007, VER_008, VER_009,
    VER_017, VER_020, VER_022, VER_023, VER_024, VER_025, VER_026, VER_027, VER_028,
    VER_032, VER_033, VER_034, VER_039,
    VER_040, VER_041, VER_045, VER_046, VER_047;

    private static final String CATEGORIA = "RICHIESTA";
    private static final String DESCRIZIONE = "Richiesta non valida";

    public String categoria() {
        return CATEGORIA;
    }

    public String descrizione() {
        return DESCRIZIONE;
    }

    public static CodiceEsito da(CasoRifiuto caso) {
        return switch (caso) {
            case VOCE_DUPLICATA -> VER_001;
            case IMPORTO_DIVERSO_DA_SOMMA_VOCI -> VER_002;
            case STATO_NON_AGGIORNABILE -> VER_003;
            case TRIBUTO_VOCE_MODIFICATO -> VER_007;
            case STATO_NON_ANNULLABILE -> VER_009;
            case NUMERO_AVVISO_FORMATO_NON_VALIDO -> VER_017;
            case IBAN_ACCREDITO_VOCE_MODIFICATO -> VER_023;
            case NUMERO_AVVISO_MODIFICATO -> VER_024;
            case NUMERO_AVVISO_GIA_USATO -> VER_025;
            case NUMERO_AVVISO_APPLICATION_CODE_NON_VALIDO -> VER_026;
            case NUMERO_AVVISO_SEGREGATION_CODE_NON_VALIDO -> VER_027;
            case PREFISSO_IUV_NON_NUMERICO -> VER_028;
            case NUMERO_AVVISO_AUX_DIGIT_NON_COERENTE -> VER_039;
            case NAV_SEND_SENZA_NOTIFICA -> VER_040;
            case NAV_SEND_UGUALE_A_NUMERO_AVVISO -> VER_041;
            case DATA_PUBBLICAZIONE_NON_ANTECEDENTE_SCADENZA -> VER_045;
            case DATA_PUBBLICAZIONE_OLTRE_LIMITE -> VER_046;
            case DATA_PUBBLICAZIONE_FUTURA_SU_PUBBLICATA -> VER_047;
        };
    }
}
