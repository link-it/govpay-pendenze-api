package it.govpay.pendenze.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Utenze autorizzate a operare per conto di altre applicazioni ({@code govpay.pendenze.delega.utenze}).
 *
 * <p>Ogni valore e' il principal dell'utenza autenticata, confrontato per uguaglianza esatta
 * (nessun carattere jolly): non il codice applicazione ne' l'{@code idA2A} rappresentato. Con
 * l'elenco vuoto, che e' il valore predefinito, nessuna delega e' attiva.</p>
 */
@ConfigurationProperties(prefix = "govpay.pendenze.delega")
public class DelegaProperties {

    private List<String> utenze = new ArrayList<>();

    public List<String> getUtenze() {
        return utenze;
    }

    public void setUtenze(List<String> utenze) {
        this.utenze = utenze == null ? new ArrayList<>() : utenze;
    }

    public boolean autorizza(String principal) {
        return principal != null && utenze.contains(principal);
    }
}
