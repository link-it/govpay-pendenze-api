package it.govpay.pendenze.avviso;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import it.govpay.common.entity.DominioEntity;
import it.govpay.common.entity.IbanAccreditoEntity;
import it.govpay.common.entity.TributoEntity;
import it.govpay.common.repository.DominioLogoRepository;
import it.govpay.common.repository.DominioRepository;
import it.govpay.common.repository.IbanAccreditoRepository;
import it.govpay.common.repository.TributoRepository;
import it.govpay.pendenze.api.model.LinguaSecondaria;
import it.govpay.pendenze.api.model.PersonalizzazioneAvviso;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.Debitore;
import it.govpay.pendenze.entity.VocePendenza;
import it.govpay.pendenze.exception.ValidazioneNonSuperataException;
import it.govpay.pendenze.model.TipologiaOpzionePagamento;
import it.govpay.stampe.client.model.Amount;
import it.govpay.stampe.client.model.CdsViolation;
import it.govpay.stampe.client.model.Creditor;
import it.govpay.stampe.client.model.Debtor;
import it.govpay.stampe.client.model.Iban;
import it.govpay.stampe.client.model.Instalment;
import it.govpay.stampe.client.model.Languages;
import it.govpay.stampe.client.model.NoticeMetadataSecondLanguage;
import it.govpay.stampe.client.model.PaymentNotice;
import it.govpay.stampe.client.model.ThresholdPayment;
import it.govpay.stampe.client.model.ThresholdType;

/**
 * Mapping {@code Pendenza} → {@link PaymentNotice} per la generazione PDF via microservizio
 * {@code govpay-stampe}, per le stampe degli avvisi di pendenze e posizioni debitorie.
 *
 * <p>Ogni metodo di costruzione riceve la {@link PersonalizzazioneAvviso} richiesta,
 * {@code null} se assente.</p>
 */
@Component
public class AvvisoPdfPayloadMapper {

    /** Limite del contratto {@code govpay-stampe.yaml} su {@code Creditor.postal_auth_message}. */
    private static final int MAX_POSTAL_AUTH_MESSAGE = 70;

    /** Limite del contratto {@code govpay-stampe.yaml} su {@code Iban.owner_business_name}. */
    private static final int MAX_OWNER_BUSINESS_NAME = 50;

    /** Limite del contratto {@code govpay-stampe.yaml} su {@code Creditor.business_name}. */
    private static final int MAX_BUSINESS_NAME = 50;

    /** Limite del contratto {@code govpay-stampe.yaml} su {@code Debtor.full_name}. */
    private static final int MAX_FULL_NAME = 70;

    /**
     * Limite del contratto {@code govpay-stampe.yaml} su {@code Debtor.address_line_1}/
     * {@code address_line_2}.
     */
    private static final int MAX_ADDRESS_LINE = 70;

    private final DominioRepository dominioRepository;
    private final IbanAccreditoRepository ibanAccreditoRepository;
    private final TributoRepository tributoRepository;
    private final DominioLogoRepository dominioLogoRepository;
    private final Integer giorniValiditaSenzaData;

    public AvvisoPdfPayloadMapper(DominioRepository dominioRepository,
            IbanAccreditoRepository ibanAccreditoRepository, TributoRepository tributoRepository,
            DominioLogoRepository dominioLogoRepository,
            @Value("${govpay.pendenze.v2.giorni-validita-pendenza-senza-data:#{null}}") Integer giorniValiditaSenzaData) {
        this.dominioRepository = dominioRepository;
        this.ibanAccreditoRepository = ibanAccreditoRepository;
        this.tributoRepository = tributoRepository;
        this.dominioLogoRepository = dominioLogoRepository;
        this.giorniValiditaSenzaData = giorniValiditaSenzaData;
    }

    public PaymentNotice toPaymentNotice(Pendenza pendenza, PersonalizzazioneAvviso personalizzazione) {
        return toPaymentNotice(pendenza, oggettoPagamentoRataUnica(pendenza), personalizzazione);
    }

    /**
     * Come {@link #toPaymentNotice(Pendenza, PersonalizzazioneAvviso)}, ma per la stampa
     * cumulativa del documento/posizione debitoria quando resta esattamente una rata
     * pagabile — equivalente di {@code GET /documenti/.../avvisi} ({@code fromDocumento()}),
     * anche con una sola riga: titolo sempre la descrizione della posizione, mai la causale
     * della singola pendenza. A differenza di
     * {@link #toPaymentNotice(Pendenza, PersonalizzazioneAvviso)} (identita' stampata: la
     * pendenza, per NAV), qui l'identita' stampata resta il documento/la posizione — la scelta
     * del titolo non si deduce dal numero di pendenze rimaste, la decide il chiamante.
     */
    public PaymentNotice toPaymentNoticeDocumento(Pendenza pendenza, PersonalizzazioneAvviso personalizzazione) {
        return toPaymentNotice(pendenza, descrizioneDi(pendenza), personalizzazione);
    }

    private PaymentNotice toPaymentNotice(Pendenza pendenza, String titolo,
            PersonalizzazioneAvviso personalizzazione) {
        InputDataAvviso input = inputDi(personalizzazione);
        DominioEntity dominio = dominioDi(pendenza);
        PaymentNotice notice = intestazione(pendenza, dominio, titolo);
        IbanAccreditoEntity postale = ibanPostale(pendenza);
        notice.setPostal(postale != null);
        if (isSogliaTemporale(pendenza)) {
            notice.setReducedPayments(List.of(mapReducedPayment(pendenza, dominio, postale, input)));
        } else {
            notice.setFull(mapFullAmount(pendenza, dominio, postale, input));
        }
        personalizza(notice, personalizzazione);
        return notice;
    }

    /**
     * Avviso cumulativo di piu' rate dello stesso documento ({@code PaymentNotice.instalments},
     * una {@link Instalment} per pendenza, nell'ordine ricevuto; {@code full} resta
     * {@code null}). Il chiamante passa le rate gia' filtrate e ordinate, e ha gia' verificato
     * per ciascuna i guard {@link #isPendenzaMbt}/{@link #isAnagraficaDebitoreAssente}.
     *
     * <p>Creditore, debitore, oggetto del pagamento e logo vengono dalla prima rata.
     * {@code postal} e' {@code true} solo se TUTTE le rate hanno un IBAN postale, altrimenti
     * l'intero avviso e' non postale.</p>
     *
     * @param rate pendenze da includere, non vuota
     */
    public PaymentNotice toPaymentNoticeRate(List<Pendenza> rate, PersonalizzazioneAvviso personalizzazione) {
        if (rate == null || rate.isEmpty()) {
            throw new IllegalArgumentException("almeno una rata richiesta per l'avviso cumulativo");
        }
        InputDataAvviso input = inputDi(personalizzazione);
        Pendenza prima = rate.get(0);
        DominioEntity dominio = dominioDi(prima);
        PaymentNotice notice = intestazione(prima, dominio, descrizioneDi(prima));
        notice.setPostal(rate.stream().allMatch(r -> ibanPostale(r) != null));
        notice.setFull(null);
        List<Instalment> instalments = new ArrayList<>(rate.size());
        for (Pendenza rata : rate) {
            instalments.add(mapInstalment(rata, dominio, ibanPostale(rata), input));
        }
        notice.setInstalments(instalments);
        personalizza(notice, personalizzazione);
        return notice;
    }

    /**
     * Avviso con la rata unica e il piano rateale dello stesso debito
     * ({@code PaymentNotice.full} e {@code PaymentNotice.instalments}, sulla stessa pagina
     * principale). Creditore, debitore, oggetto del pagamento, logo e bollettino postale
     * vengono dalla pendenza della rata unica.
     *
     * <p>{@code postal} e' {@code true} solo se TUTTE le pendenze hanno un IBAN postale.</p>
     *
     * @param opzioni le due opzioni pagabili, nell'ordine in cui arrivano, come verificato da
     *     {@link #sonoUnicaEPianoRateale}; le rate sono già filtrate e ordinate dal chiamante
     */
    public PaymentNotice toPaymentNoticeUnicaERate(List<List<Pendenza>> opzioni,
            PersonalizzazioneAvviso personalizzazione) {
        if (opzioni == null || !sonoUnicaEPianoRateale(opzioni)) {
            throw new IllegalArgumentException("richiesti una rata unica e un piano rateale con almeno due rate");
        }
        InputDataAvviso input = inputDi(personalizzazione);
        Pendenza unica = opzioneDiTipologia(opzioni, TipologiaOpzionePagamento.SOLUZIONE_UNICA).get(0);
        List<Pendenza> rate = opzioneDiTipologia(opzioni, TipologiaOpzionePagamento.PIANO_RATEALE);
        DominioEntity dominio = dominioDi(unica);
        PaymentNotice notice = intestazione(unica, dominio, descrizioneDi(unica));
        notice.setPostal(ibanPostale(unica) != null && rate.stream().allMatch(r -> ibanPostale(r) != null));
        notice.setFull(mapFullAmount(unica, dominio, ibanPostale(unica), input));
        List<Instalment> instalments = new ArrayList<>(rate.size());
        for (Pendenza rata : rate) {
            instalments.add(mapInstalment(rata, dominioDi(rata), ibanPostale(rata), input));
        }
        notice.setInstalments(instalments);
        personalizza(notice, personalizzazione);
        return notice;
    }

    /**
     * {@code true} se le opzioni sono esattamente due: una {@code SOLUZIONE_UNICA} con una
     * pendenza e un {@code PIANO_RATEALE} con almeno due pendenze — condizione per usare
     * {@link #toPaymentNoticeUnicaERate}.
     */
    public static boolean sonoUnicaEPianoRateale(List<List<Pendenza>> opzioni) {
        if (opzioni.size() != 2) {
            return false;
        }
        List<Pendenza> unica = opzioneDiTipologia(opzioni, TipologiaOpzionePagamento.SOLUZIONE_UNICA);
        List<Pendenza> piano = opzioneDiTipologia(opzioni, TipologiaOpzionePagamento.PIANO_RATEALE);
        return unica != null && unica.size() == 1 && piano != null && piano.size() >= 2;
    }

    /** {@code true} se le pendenze appartengono a un'opzione {@code PIANO_RATEALE}. */
    public static boolean sonoRatePianoRateale(List<Pendenza> pendenze) {
        return pendenze.get(0).getOpzionePagamento().getTipologia() == TipologiaOpzionePagamento.PIANO_RATEALE;
    }

    private static List<Pendenza> opzioneDiTipologia(List<List<Pendenza>> opzioni, TipologiaOpzionePagamento tipologia) {
        return opzioni.stream()
                .filter(o -> o.get(0).getOpzionePagamento().getTipologia() == tipologia)
                .findFirst()
                .orElse(null);
    }

    /**
     * Avviso con la coppia {@code SOLUZIONE_UNICA_ENTRO}/{@code _OLTRE} dello stesso debito,
     * su un'unica pagina ({@code PaymentNotice.reducedPayments}, un elemento per soglia,
     * ordinato per {@code giorni} crescente e, a parita', {@code ENTRO} prima di {@code OLTRE}).
     *
     * @param soglie le pendenze pagabili delle opzioni soglia, non vuota — ciascuna deve
     *     soddisfare {@link #isSogliaTemporale}
     */
    public PaymentNotice toPaymentNoticeSoglie(List<Pendenza> soglie, PersonalizzazioneAvviso personalizzazione) {
        if (soglie == null || soglie.isEmpty()) {
            throw new IllegalArgumentException("almeno una pendenza soglia richiesta");
        }
        InputDataAvviso input = inputDi(personalizzazione);
        List<Pendenza> ordinate = soglie.stream()
                .sorted(Comparator.comparingInt((Pendenza p) -> p.getOpzionePagamento().getGiorni())
                        .thenComparing(p -> p.getOpzionePagamento().getTipologia()
                                == TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO ? 0 : 1))
                .toList();
        Pendenza prima = ordinate.get(0);
        DominioEntity dominio = dominioDi(prima);
        PaymentNotice notice = intestazione(prima, dominio, descrizioneDi(prima));
        notice.setPostal(ordinate.stream().allMatch(p -> ibanPostale(p) != null));
        List<ThresholdPayment> reducedPayments = new ArrayList<>(ordinate.size());
        for (Pendenza p : ordinate) {
            reducedPayments.add(mapReducedPayment(p, dominioDi(p), ibanPostale(p), input));
        }
        notice.setReducedPayments(reducedPayments);
        personalizza(notice, personalizzazione);
        return notice;
    }

    /**
     * {@code true} se le opzioni sono esattamente due, una pendenza ciascuna, una
     * {@code SOLUZIONE_UNICA_ENTRO} e una {@code SOLUZIONE_UNICA_OLTRE} — condizione per usare
     * {@link #toPaymentNoticeSoglie}.
     */
    public static boolean sonoTutteSoglie(List<List<Pendenza>> opzioni) {
        if (opzioni.size() != 2 || opzioni.stream().anyMatch(o -> o.size() != 1)) {
            return false;
        }
        var tipologie = opzioni.stream().map(o -> o.get(0).getOpzionePagamento().getTipologia()).toList();
        return tipologie.contains(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO)
                && tipologie.contains(TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE);
    }

    /**
     * {@code true} se le opzioni sono esattamente due, una pendenza ciascuna, una
     * {@code SOLUZIONE_UNICA_RIDOTTO} e una {@code SOLUZIONE_UNICA_SCONTATO} — condizione per
     * usare {@link #toCdsViolation} e l'endpoint {@code POST /cds_violation} di
     * {@code govpay-stampe}.
     */
    public static boolean sonoRidottoEScontato(List<List<Pendenza>> opzioni) {
        if (opzioni.size() != 2 || opzioni.stream().anyMatch(o -> o.size() != 1)) {
            return false;
        }
        var tipologie = opzioni.stream().map(o -> o.get(0).getOpzionePagamento().getTipologia()).toList();
        return tipologie.contains(TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO)
                && tipologie.contains(TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO);
    }

    /**
     * Violazione del Codice della Strada con importo ridotto e scontato, via
     * {@code POST /cds_violation} di {@code govpay-stampe} — vedi {@link #sonoRidottoEScontato}.
     *
     * @param opzioni le due opzioni (una pendenza ciascuna, RIDOTTO e SCONTATO in qualunque
     *     ordine), come verificato da {@link #sonoRidottoEScontato}
     * @param personalizzazione si applicano lingua secondaria e causale tradotta: la nota
     *     sull'importo di questo avviso non e' personalizzabile
     */
    public CdsViolation toCdsViolation(List<List<Pendenza>> opzioni, PersonalizzazioneAvviso personalizzazione) {
        InputDataAvviso input = inputDi(personalizzazione);
        Pendenza ridotto = null;
        Pendenza scontato = null;
        for (List<Pendenza> o : opzioni) {
            Pendenza p = o.get(0);
            if (p.getOpzionePagamento().getTipologia() == TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO) {
                ridotto = p;
            } else {
                scontato = p;
            }
        }
        DominioEntity dominio = dominioDi(ridotto);
        boolean postal = ibanPostale(ridotto) != null && ibanPostale(scontato) != null;
        CdsViolation violazione = new CdsViolation();
        violazione.setLanguage(Languages.IT);
        violazione.setCreditor(mapCreditor(dominio));
        violazione.setDebtor(mapDebtor(debitoreDellaPendenza(ridotto)));
        violazione.setTitle(descrizioneDi(ridotto));
        violazione.setFirstLogo(logoDi(dominio));
        violazione.setPostal(postal);
        violazione.setReducedAmount(mapFullAmount(ridotto, dominio, postal ? ibanPostale(ridotto) : null, input));
        violazione.setDiscountedAmount(
                mapFullAmount(scontato, dominioDi(scontato), postal ? ibanPostale(scontato) : null, input));
        violazione.setSecondLanguage(secondaLingua(personalizzazione, null));
        return violazione;
    }

    /**
     * {@code true} se la pendenza appartiene a un'opzione {@code SOLUZIONE_UNICA_ENTRO}/
     * {@code _OLTRE}.
     */
    private static boolean isSogliaTemporale(Pendenza pendenza) {
        TipologiaOpzionePagamento tipologia = pendenza.getOpzionePagamento().getTipologia();
        return tipologia == TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO
                || tipologia == TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE;
    }

    /** Stessi campi di {@link #mapFullAmount}, piu' {@code threshold_type}/{@code threshold_days} dall'opzione. */
    private ThresholdPayment mapReducedPayment(Pendenza pendenza, DominioEntity dominio,
            IbanAccreditoEntity postale, InputDataAvviso input) {
        ThresholdPayment reduced = new ThresholdPayment();
        reduced.setAmount(pendenza.getImporto());
        reduced.setNoticeNumber(pendenza.getNumeroAvviso());
        reduced.setQrcode(AvvisoMapper.buildQrcode(pendenza, dominio));
        reduced.setDueDate(AvvisoMapper.resolveDataScadenza(pendenza, input, giorniValiditaSenzaData));
        reduced.setThresholdType(pendenza.getOpzionePagamento().getTipologia() == TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO
                ? ThresholdType.ENTRO
                : ThresholdType.OLTRE);
        reduced.setThresholdDays(pendenza.getOpzionePagamento().getGiorni());
        if (postale != null) {
            reduced.setIban(mapIban(postale));
        }
        return reduced;
    }

    private DominioEntity dominioDi(Pendenza pendenza) {
        return dominioRepository.findById(pendenza.getIdDominio())
                .orElseThrow(() -> new IllegalStateException(
                        "idDominio [" + pendenza.getIdDominio() + "] della pendenza non risolve a nessun dominio "
                                + "censito: incoerenza del dato, il vincolo di integrita' referenziale dovrebbe "
                                + "impedirlo"));
    }

    /** Parte comune a rata unica e avviso cumulativo: lingua, creditore, debitore, oggetto, logo. */
    private PaymentNotice intestazione(Pendenza pendenza, DominioEntity dominio, String titolo) {
        PaymentNotice notice = new PaymentNotice();
        notice.setLanguage(Languages.IT);
        notice.setCreditor(mapCreditor(dominio));
        notice.setDebtor(mapDebtor(debitoreDellaPendenza(pendenza)));
        // 'title' e' l'oggetto del pagamento (oggetto_del_pagamento/XSD), non un'intestazione
        // fissa — il valore esatto varia per chiamante, vedi oggettoPagamentoRataUnica/
        // descrizioneDi.
        notice.setTitle(titolo);
        notice.setFirstLogo(logoDi(dominio));
        return notice;
    }

    /**
     * Oggetto del pagamento per l'avviso di una SINGOLA rata (equivalente di
     * {@code GET /avvisi/{idDominio}/{numeroAvviso}} del legacy, {@code
     * AvvisoPagamentoUtils.fromVersamento()}): la causale della pendenza stessa se presente,
     * altrimenti la descrizione della posizione debitoria — stesso fallback di
     * {@code PendenzaV2Mapper#risolviDescrizioneAvviso}. Non usato per gli avvisi cumulativi
     * ({@link #toPaymentNoticeRate}/{@link #toPaymentNoticeUnicaERate}/{@link #toPaymentNoticeSoglie}),
     * che restano sempre su {@link #descrizioneDi} (equivalente di {@code GET /documenti/.../avvisi},
     * {@code fromDocumento()}: un avviso che copre più pendenze non ha un'unica causale da mostrare).
     */
    private static String oggettoPagamentoRataUnica(Pendenza pendenza) {
        String causale = pendenza.getCausaleVersamento();
        return StringUtils.hasText(causale) ? causale : descrizioneDi(pendenza);
    }

    private static String descrizioneDi(Pendenza pendenza) {
        return pendenza.getOpzionePagamento().getPosizioneDebitoria().getDescrizione();
    }

    /**
     * {@link DominioLogoRepository} e' letta via {@code codDominio} (non l'id numerico): e'
     * l'unica chiave che la query JPQL di govpay-common espone, stessa entity "slim"
     * {@code DominioLogoEntity} gia' usata da govpay-portal-api per non caricare il BLOB su
     * ogni lettura di {@link DominioEntity}. Array vuoto se il dominio non ha un logo
     * caricato (colonna nulla) o se la query non trova alcuna riga — {@code govpay-stampe}
     * applica il proprio default quando riceve contenuto vuoto.
     */
    private byte[] logoDi(DominioEntity dominio) {
        byte[] logo = dominioLogoRepository.findLogoByCodDominio(dominio.getCodDominio()).orElse(null);
        return logo != null ? logo : new byte[0];
    }

    /**
     * La pendenza e' una Marca da Bollo Telematica se almeno una voce ha
     * {@code tipoBollo}/{@code hashDocumento}/{@code provinciaResidenza} tutti valorizzati —
     * porto di {@code VersamentoUtils.isPendenzaMBT} (v2), stessi nomi di colonna su
     * {@link VocePendenza}. L'avviso PDF non le si applica: il chiamante deve verificarlo
     * PRIMA di costruire il payload (422, non una 4xx generica sulla chiamata a govpay-stampe).
     */
    public static boolean isPendenzaMbt(Pendenza pendenza) {
        for (VocePendenza voce : pendenza.getVoci()) {
            if (voce.getTipoBollo() != null && voce.getHashDocumento() != null
                    && voce.getProvinciaResidenza() != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Un {@code Debitore} v3 puo' avere solo {@code tipo}+{@code identificativo} —
     * {@code anagrafica} non e' {@code required} nello schema {@code Soggetto}. Lo schema di
     * govpay-stampe-api invece richiede {@code Debtor.full_name}: senza questo controllo a
     * monte govpay-stampe risponderebbe 400, tradotto poi in 502 generico dal client HTTP.
     * Stesso stile del controllo MBT qui sopra — 422 esplicito prima di costruire il payload,
     * invece di un fallback silenzioso nel mapper (nessun precedente legacy per questo caso,
     * scelta di prodotto nuova per la v3).
     */
    public static boolean isAnagraficaDebitoreAssente(Pendenza pendenza) {
        return !StringUtils.hasText(debitoreDellaPendenza(pendenza).getAnagrafica());
    }

    /**
     * Per una pendenza v3 il debitore reale e' quello della sua opzione di pagamento — vedi
     * Javadoc di campo su {@code Pendenza}: {@code debitoreIdentificativo}/
     * {@code debitoreAnagrafica} sono placeholder fissi, mai il debitore reale.
     */
    private static Debitore debitoreDellaPendenza(Pendenza pendenza) {
        return pendenza.getOpzionePagamento().getPdDebitore().getDebitore();
    }

    /**
     * Replica {@code console-api.AvvisoPdfPayloadMapper.ibanPostale}: il bollettino postale e'
     * attivo se la prima voce della pendenza ({@code voci.get(0)}, lista gia' ordinata per
     * {@code indice}, stesso principio di {@link #debitoreDellaPendenza}) ha un IBAN postale, di
     * accredito o (in subordine) di appoggio. A differenza di console-api (dove
     * {@code SingoloVersamento} porta gia' le relazioni JPA risolte), {@link VocePendenza} porta
     * solo le FK piatte ({@code idIbanAccredito}/{@code idIbanAppoggio}/{@code idTributo}): vanno
     * risolte qui tramite {@link #ibanAccreditoRepository}/{@link #tributoRepository}.
     */
    private IbanAccreditoEntity ibanPostale(Pendenza pendenza) {
        if (pendenza.getVoci() == null || pendenza.getVoci().isEmpty()) {
            return null;
        }
        VocePendenza prima = pendenza.getVoci().get(0);
        IbanAccreditoEntity accredito = ibanAccreditoDi(prima);
        if (isPostale(accredito)) {
            return accredito;
        }
        IbanAccreditoEntity appoggio = ibanAppoggioDi(prima);
        return isPostale(appoggio) ? appoggio : null;
    }

    private IbanAccreditoEntity ibanAccreditoDi(VocePendenza voce) {
        if (voce.getIdIbanAccredito() != null) {
            return ibanAccreditoRepository.findById(voce.getIdIbanAccredito()).orElse(null);
        }
        return voce.getIdTributo() != null
                ? tributoRepository.findById(voce.getIdTributo()).map(TributoEntity::getIbanAccredito).orElse(null)
                : null;
    }

    private IbanAccreditoEntity ibanAppoggioDi(VocePendenza voce) {
        if (voce.getIdIbanAppoggio() != null) {
            return ibanAccreditoRepository.findById(voce.getIdIbanAppoggio()).orElse(null);
        }
        return voce.getIdTributo() != null
                ? tributoRepository.findById(voce.getIdTributo()).map(TributoEntity::getIbanAppoggio).orElse(null)
                : null;
    }

    private static boolean isPostale(IbanAccreditoEntity iban) {
        return iban != null && Boolean.TRUE.equals(iban.getPostale());
    }

    private static Creditor mapCreditor(DominioEntity dominio) {
        Creditor c = new Creditor();
        c.setFiscalCode(dominio.getCodDominio());
        c.setBusinessName(tronca(dominio.getRagioneSociale(), MAX_BUSINESS_NAME));
        c.setCbillCode(dominio.getCbill());
        c.setPostalAuthMessage(tronca(dominio.getAutStampaPoste(), MAX_POSTAL_AUTH_MESSAGE));
        // Colonna domini.pagamento_sito: se l'ente consente il pagamento dal proprio sito,
        // la stampa riporta "oppure sul sito di <ente>" tra i canali di pagamento.
        c.setPayOnWebsite(Boolean.TRUE.equals(dominio.getPagamentoSito()));
        return c;
    }

    /**
     * {@code addressLine1}/{@code addressLine2} troncano DOPO la concatenazione: i limiti dello
     * schema (50/70 caratteri) sono quelli imposti da pagoPA sul singolo campo del bollettino,
     * non sulle singole colonne DB che li compongono (es. {@code indirizzo varchar(70)} +
     * {@code civico varchar(16)} possono insieme superare 70) — troncare le colonne
     * singolarmente prima di concatenarle non basterebbe a garantire il rispetto del limite.
     */
    private static Debtor mapDebtor(Debitore soggetto) {
        Debtor d = new Debtor();
        d.setFiscalCode(soggetto.getIdentificativo());
        d.setFullName(tronca(soggetto.getAnagrafica(), MAX_FULL_NAME));
        if (StringUtils.hasText(soggetto.getIndirizzo())) {
            StringBuilder line1 = new StringBuilder(soggetto.getIndirizzo());
            if (StringUtils.hasText(soggetto.getCivico())) {
                line1.append(", ").append(soggetto.getCivico());
            }
            d.setAddressLine1(tronca(line1.toString(), MAX_ADDRESS_LINE));
        }
        StringBuilder line2 = new StringBuilder();
        if (StringUtils.hasText(soggetto.getCap())) {
            line2.append(soggetto.getCap()).append(' ');
        }
        if (StringUtils.hasText(soggetto.getLocalita())) {
            line2.append(soggetto.getLocalita());
        }
        if (StringUtils.hasText(soggetto.getProvincia())) {
            line2.append(" (").append(soggetto.getProvincia()).append(')');
        }
        if (!line2.isEmpty()) {
            d.setAddressLine2(tronca(line2.toString().trim(), MAX_ADDRESS_LINE));
        }
        return d;
    }

    private Amount mapFullAmount(Pendenza pendenza, DominioEntity dominio, IbanAccreditoEntity postale,
            InputDataAvviso input) {
        Amount amount = new Amount();
        amount.setAmount(pendenza.getImporto());
        amount.setNoticeNumber(pendenza.getNumeroAvviso());
        amount.setQrcode(AvvisoMapper.buildQrcode(pendenza, dominio));
        amount.setDueDate(AvvisoMapper.resolveDataScadenza(pendenza, input, giorniValiditaSenzaData));
        if (postale != null) {
            amount.setIban(mapIban(postale));
        }
        return amount;
    }

    /** Stessi campi di {@link #mapFullAmount}, piu' {@code instalment_number} dalla rata. */
    private Instalment mapInstalment(Pendenza pendenza, DominioEntity dominio, IbanAccreditoEntity postale,
            InputDataAvviso input) {
        Instalment instalment = new Instalment();
        instalment.setAmount(pendenza.getImporto());
        instalment.setNoticeNumber(pendenza.getNumeroAvviso());
        instalment.setQrcode(AvvisoMapper.buildQrcode(pendenza, dominio));
        instalment.setDueDate(AvvisoMapper.resolveDataScadenza(pendenza, input, giorniValiditaSenzaData));
        instalment.setInstalmentNumber(pendenza.getNumeroRata());
        if (postale != null) {
            instalment.setIban(mapIban(postale));
        }
        return instalment;
    }

    /**
     * Dati del conto corrente postale. Si inviano i valori grezzi: numero di CC, datamatrix e i
     * fallback (intestatario assente → ente creditore, autorizzazione dell'IBAN che prevale su
     * quella del dominio) sono derivati da {@code govpay-stampe}
     * ({@code BaseAvvisoMapper.impostaDatiPostaliNellaRata}, {@code getAutorizzazionePostale}),
     * che replica V1 — stesso pattern di {@code console-api.AvvisoPdfPayloadMapper.mapIban}.
     */
    private static Iban mapIban(IbanAccreditoEntity postale) {
        Iban iban = new Iban();
        iban.setIbanCode(postale.getCodIban());
        iban.setOwnerBusinessName(tronca(postale.getIntestatario(), MAX_OWNER_BUSINESS_NAME));
        iban.setPostalAuthMessage(tronca(postale.getAutStampaPoste(), MAX_POSTAL_AUTH_MESSAGE));
        return iban;
    }

    /**
     * {@code null} (nessuna lingua secondaria) se {@code linguaSecondaria} e' assente. Non-private:
     * testata direttamente (stesso pattern di {@code console-api.AvvisoPdfPayloadMapper}).
     */
    static Languages toClientLanguage(LinguaSecondaria input) {
        if (input == null) {
            return null;
        }
        return switch (input) {
            case DE -> Languages.DE;
            case EN -> Languages.EN;
            case FR -> Languages.FR;
            case SL -> Languages.SL;
        };
    }

    /**
     * Un avviso bilingue richiede la causale tradotta, non vuota.
     *
     * @throws ValidazioneNonSuperataException se e' indicata la lingua secondaria con la
     *     causale tradotta assente, vuota o di soli spazi
     */
    public static void verificaCausaleTradotta(PersonalizzazioneAvviso personalizzazione) {
        if (personalizzazione != null && personalizzazione.getLinguaSecondaria() != null
                && !StringUtils.hasText(personalizzazione.getCausaleTradotta())) {
            throw new ValidazioneNonSuperataException(
                    "il parametro 'causaleTradotta' e' obbligatorio quando 'linguaSecondaria' e' specificato: "
                            + "un avviso bilingue senza causale tradotta non e' un documento valido.");
        }
    }

    /**
     * Nella stampa di una posizione debitoria {@code dataScadenzaAvviso} non e' ammessa.
     *
     * @throws ValidazioneNonSuperataException se {@code dataScadenzaAvviso} e' indicata
     */
    public static void verificaDataScadenzaAvvisoNonIndicata(PersonalizzazioneAvviso personalizzazione) {
        if (personalizzazione != null && personalizzazione.getDataScadenzaAvviso() != null) {
            throw new ValidazioneNonSuperataException(
                    "il parametro 'dataScadenzaAvviso' non e' ammesso nella stampa di una posizione debitoria: "
                            + "l'avviso riporta piu' scadenze.");
        }
    }

    private static InputDataAvviso inputDi(PersonalizzazioneAvviso personalizzazione) {
        return personalizzazione == null ? null
                : new InputDataAvviso(personalizzazione.getNascondiDataScadenzaAvviso(),
                        personalizzazione.getDataScadenzaAvviso());
    }

    /** Nota sull'importo e lingua secondaria dell'avviso. */
    private static void personalizza(PaymentNotice notice, PersonalizzazioneAvviso personalizzazione) {
        if (personalizzazione == null) {
            return;
        }
        notice.setInformativaImporto(personalizzazione.getInformativaImporto());
        notice.setSecondLanguage(secondaLingua(personalizzazione, personalizzazione.getInformativaImportoTradotta()));
    }

    /** {@code null} se non e' richiesta una lingua secondaria. */
    private static NoticeMetadataSecondLanguage secondaLingua(PersonalizzazioneAvviso personalizzazione,
            String informativaImportoTradotta) {
        if (personalizzazione == null) {
            return null;
        }
        Languages lingua = toClientLanguage(personalizzazione.getLinguaSecondaria());
        return lingua == null ? null
                : buildSecondLanguage(lingua, personalizzazione.getCausaleTradotta(), informativaImportoTradotta);
    }

    /**
     * {@code causaleTradotta}/{@code informativaImportoTradotta} (parametri di richiesta) vanno
     * rispettivamente in {@code title}/{@code informativaImporto}: se assenti restano
     * {@code null} — nessun fallback sul testo italiano, per non mostrare testo non tradotto
     * etichettato come lingua secondaria (stessa scelta di govpay-console-api per i suoi
     * equivalenti).
     *
     * <p>{@code informativaImportoTradotta} viene sempre passato cosi' com'e': e'
     * govpay-stampe-api (non questo mapper) a leggerlo solo se
     * {@code PaymentNotice.informativaImporto} e' valorizzato, stesso vincolo del legacy.</p>
     */
    private static NoticeMetadataSecondLanguage buildSecondLanguage(Languages lang, String causaleTradotta,
            String informativaImportoTradotta) {
        NoticeMetadataSecondLanguage sl = new NoticeMetadataSecondLanguage();
        sl.setBilinguism(Boolean.TRUE);
        sl.setLanguage(lang);
        sl.setTitle(causaleTradotta);
        sl.setInformativaImporto(informativaImportoTradotta);
        return sl;
    }

    /**
     * Le colonne di {@code domini} sono {@code varchar(255)}, il campo corrispondente del
     * contratto stampe ha un {@code maxLength} piu' stretto e {@code govpay-stampe} lo valida
     * ({@code @Size}): troncare un campo di sola resa grafica stampa un avviso con
     * l'intestazione accorciata, non troncarlo farebbe fallire l'intero PDF con un 400.
     */
    private static String tronca(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
