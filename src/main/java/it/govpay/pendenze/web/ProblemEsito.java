package it.govpay.pendenze.web;

import it.govpay.pendenze.api.model.Problem;

/** {@link Problem} con il codice di esito del core. */
public class ProblemEsito extends Problem {

    private static final long serialVersionUID = 1L;

    private final String codice;
    private final String categoria;
    private final String descrizione;

    public ProblemEsito(Integer status, CodiceEsito esito) {
        super(status);
        this.codice = esito.name();
        this.categoria = esito.categoria();
        this.descrizione = esito.descrizione();
    }

    public String getCodice() {
        return codice;
    }

    public String getCategoria() {
        return categoria;
    }

    public String getDescrizione() {
        return descrizione;
    }

    @Override
    public boolean equals(Object o) {
        return super.equals(o) && java.util.Objects.equals(codice, ((ProblemEsito) o).codice);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(super.hashCode(), codice);
    }
}
