package it.govpay.pendenze.posizionedebitoria;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import it.govpay.common.entity.ApplicazioneEntity;
import it.govpay.common.metrics.ExternalCallMetricsRecorder;
import it.govpay.pendenze.api.model.DebitorePosizione;
import it.govpay.pendenze.api.model.NuovaOpzionePagamentoDebitore;
import it.govpay.pendenze.api.model.NuovoDebitorePosizione;
import it.govpay.pendenze.api.model.NuovaPendenza;
import it.govpay.pendenze.api.model.NuovaPosizioneDebitoria;
import it.govpay.pendenze.api.model.OpzionePagamento;
import it.govpay.pendenze.api.model.PatchOp;
import it.govpay.pendenze.api.model.Pagination;
import it.govpay.pendenze.api.model.PersonalizzazioneAvviso;
import it.govpay.pendenze.api.model.PosizioneDebitoriaIndex;
import it.govpay.pendenze.api.model.PosizioniDebitorie;
import it.govpay.pendenze.api.rest.PosizioniDebitorieApi;
import it.govpay.pendenze.avviso.AvvisoAnagraficaAssenteException;
import it.govpay.pendenze.avviso.AvvisoDocumentoNonDisponibileException;
import it.govpay.pendenze.avviso.AvvisoMbtException;
import it.govpay.pendenze.avviso.AvvisoPdfPayloadMapper;
import it.govpay.pendenze.avviso.PubblicazionePosizione;
import it.govpay.pendenze.avviso.StampeClient;
import it.govpay.pendenze.criteri.CriteriOrdinamento;
import it.govpay.pendenze.criteri.CursorCodec;
import it.govpay.pendenze.criteri.OffsetPageRequest;
import it.govpay.pendenze.criteri.PaginaRisultati;
import it.govpay.pendenze.criteri.PaginaSenzaConteggio;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.PosizioneDebitoria;
import it.govpay.pendenze.exception.RisorsaNonTrovataException;
import it.govpay.pendenze.exception.ValidazioneNonSuperataException;
import it.govpay.pendenze.model.StatoPendenza;
import it.govpay.pendenze.security.AutorizzazioneAmbiti;
import it.govpay.pendenze.security.AutorizzazioneApplicazione;
import it.govpay.pendenze.security.NaturaOperazione;
import it.govpay.pendenze.service.PosizioneDebitoriaService;
import it.govpay.pendenze.web.NotAcceptableMediaTypeException;
import it.govpay.pendenze.web.QueryParamUtils;
import it.govpay.pendenze.web.SelezioneCampi;
import it.govpay.stampe.client.model.PaymentNotice;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Implementa {@link PosizioniDebitorieApi}: per ora {@link #addPosizioneDebitoria},
 * {@link #getPosizioneDebitoria}, {@link #getStampaPosizioneDebitoria},
 * {@link #updatePosizioneDebitoria}, {@link #findPosizioniDebitorie},
 * {@link #addOpzionePagamento}, {@link #addPendenza} e {@link #updateOpzionePagamento}, le
 * altre operazioni restano sul default generato (501, vedi Javadoc dell'interfaccia) fino al
 * loro sviluppo.
 */
@RestController
@RequestMapping("${govpay.pendenze.api.v3.base-path:}")
public class PosizioneDebitoriaController implements PosizioniDebitorieApi {

    /** Ordinamento fisso in modalita' cursore, coerente con govpay-console-api. */
    static final String ORDINAMENTO_FISSO_CURSORE = "dataCreazione desc, id desc";

    private final PosizioneDebitoriaMapper mapper;
    private final PosizioneDebitoriaService posizioneDebitoriaService;
    private final AvvisoPdfPayloadMapper avvisoPdfPayloadMapper;
    private final StampeClient stampeClient;
    private final ExternalCallMetricsRecorder externalCallMetricsRecorder;
    private final ObjectMapper objectMapper;
    private final HttpServletRequest currentRequest;
    private final HttpServletResponse currentResponse;
    private final AutorizzazioneApplicazione autorizzazioneApplicazione;
    private final AutorizzazioneAmbiti autorizzazioneAmbiti;

    public PosizioneDebitoriaController(PosizioneDebitoriaMapper mapper,
            PosizioneDebitoriaService posizioneDebitoriaService, AvvisoPdfPayloadMapper avvisoPdfPayloadMapper,
            StampeClient stampeClient, ExternalCallMetricsRecorder externalCallMetricsRecorder,
            ObjectMapper objectMapper, HttpServletRequest currentRequest, HttpServletResponse currentResponse,
            AutorizzazioneApplicazione autorizzazioneApplicazione, AutorizzazioneAmbiti autorizzazioneAmbiti) {
        this.mapper = mapper;
        this.posizioneDebitoriaService = posizioneDebitoriaService;
        this.avvisoPdfPayloadMapper = avvisoPdfPayloadMapper;
        this.stampeClient = stampeClient;
        this.externalCallMetricsRecorder = externalCallMetricsRecorder;
        this.objectMapper = objectMapper;
        this.currentRequest = currentRequest;
        this.currentResponse = currentResponse;
        this.autorizzazioneApplicazione = autorizzazioneApplicazione;
        this.autorizzazioneAmbiti = autorizzazioneAmbiti;
    }

    @Override
    public ResponseEntity<it.govpay.pendenze.api.model.PosizioneDebitoria> addPosizioneDebitoria(String idA2A,
            NuovaPosizioneDebitoria nuovaPosizioneDebitoria) {
        autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        if (nuovaPosizioneDebitoria == null) {
            throw new ValidazioneNonSuperataException("body della richiesta mancante");
        }

        var comando = mapper.toComando(idA2A, nuovaPosizioneDebitoria);
        it.govpay.pendenze.entity.PosizioneDebitoria creata = posizioneDebitoriaService.crea(comando);
        it.govpay.pendenze.api.model.PosizioneDebitoria dto = mapper.toDto(creata);

        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path(PosizioniDebitorieApi.PATH_GET_POSIZIONE_DEBITORIA)
                .buildAndExpand(idA2A, dto.getIdPosizioneDebitoria())
                .toUri();

        return ResponseEntity.created(location).body(dto);
    }

    /**
     * {@code @Transactional} qui, non solo su {@code PosizioneDebitoriaService.trovaPerIdentificativo}:
     * quel metodo apre e chiude la propria transazione prima di
     * tornare al controller — con {@code open-in-view=false} la sessione Hibernate e' gia'
     * chiusa quando {@code mapper.toDto(...)} legge le collezioni LAZY dell'aggregato
     * ({@code debitori}/{@code opzioniPagamento}/{@code pendenze}), sollevando
     * {@code LazyInitializationException} — stessa classe di bug gia' vista su
     * {@code TipoVersamentoDominio.tipoVersamento}, ma non risolvibile con un semplice
     * {@code join fetch} sul repository: {@code pdDebitori} e le opzioni dei debitori sono
     * {@code List} (bag), e Hibernate non ammette il fetch join di piu' di una bag nella
     * stessa query ({@code MultipleBagFetchException}). Estendere qui il confine
     * transazionale, cosi' che copra anche la mappatura, e' la soluzione piu' semplice che non
     * tocca la forma delle collezioni della libreria.
     */
    @Override
    @Transactional(readOnly = true)
    public ResponseEntity<it.govpay.pendenze.api.model.PosizioneDebitoria> getPosizioneDebitoria(String idA2A,
            String idPosizioneDebitoria) {
        autorizzazioneApplicazione.autorizzaLettura(idA2A);
        it.govpay.pendenze.entity.PosizioneDebitoria posizione = posizioneDebitoriaService
                .trovaPerIdentificativo(idA2A, idPosizioneDebitoria)
                .orElseThrow(() -> new RisorsaNonTrovataException("nessuna posizione debitoria con "
                        + "idPosizioneDebitoria [" + idPosizioneDebitoria + "] per idA2A [" + idA2A + "]"));

        return ResponseEntity.ok(mapper.toDto(posizione));
    }

    /**
     * Avviso PDF della posizione debitoria. Copre l'intera {@code PosizioneDebitoria}, incluse
     * le eventuali {@code OpzionePagamento} alternative.
     *
     * <p><b>Opzioni considerate</b>: si stampano solo le pendenze ancora {@code NON_ESEGUITO}
     * (vedi {@link #opzioniStampabili}). Nessuna opzione stampabile: 422
     * ({@link AvvisoDocumentoNonDisponibileException}).</p>
     *
     * <p><b>Layout</b>: esattamente un'opzione stampabile produce lo stesso avviso di
     * {@code getStampaPendenza}/{@code getAvvisiDocumento} (rata unica se l'opzione ha una sola
     * pendenza pagabile, cumulativo se e' un piano rateale con piu' di una pendenza pagabile;
     * una {@code SOLUZIONE_UNICA} con piu' pendenze e' rifiutata). Se le opzioni stampabili sono
     * esattamente la coppia {@code SOLUZIONE_UNICA_RIDOTTO}/{@code _SCONTATO} (violazione del
     * Codice della Strada), un PDF prodotto da {@code POST /cds_violation} di
     * {@code govpay-stampe} — vedi {@link AvvisoPdfPayloadMapper#toCdsViolation}. Se sono
     * esattamente la coppia {@code SOLUZIONE_UNICA_ENTRO}/{@code _OLTRE}, un solo PDF con
     * {@code PaymentNotice.reducedPayments} a due elementi, stessa pagina — vedi
     * {@link AvvisoPdfPayloadMapper#toPaymentNoticeSoglie}. Se sono una {@code SOLUZIONE_UNICA} e
     * un {@code PIANO_RATEALE} con almeno due rate, un solo PDF con {@code PaymentNotice.full} e
     * {@code PaymentNotice.instalments} — vedi
     * {@link AvvisoPdfPayloadMapper#toPaymentNoticeUnicaERate}. Ogni altra combinazione con piu'
     * di un'opzione stampabile e' rifiutata con {@link AvvisoDocumentoNonDisponibileException}.
     * Marca da Bollo Telematica o
     * anagrafica debitore assente su QUALUNQUE pendenza stampabile di QUALUNQUE opzione fa
     * fallire l'intera stampa con 422.</p>
     *
     * <p>Un'opzione {@code SOLUZIONE_UNICA_ENTRO}/{@code _OLTRE} produce {@code reduced_payments}
     * invece di {@code full}. {@code postal} e' {@code true} solo se TUTTE le pendenze di TUTTE
     * le opzioni stampabili hanno un IBAN postale.</p>
     *
     * <p>La {@link PersonalizzazioneAvviso} nel corpo, facoltativa, vale per ogni layout;
     * {@code causaleTradotta} traduce la descrizione della posizione ed e' obbligatoria con
     * {@code linguaSecondaria} (400). La nota sull'importo dell'avviso di violazione del Codice
     * della Strada non e' personalizzabile. {@code dataScadenzaAvviso} non e' ammessa (400).
     * Nome del file: {@code <idPosizioneDebitoria>.pdf}.</p>
     */
    @Override
    @Transactional(readOnly = true)
    public ResponseEntity<Resource> getStampaPosizioneDebitoria(String idA2A, String idPosizioneDebitoria,
            String idDebitore, PersonalizzazioneAvviso personalizzazioneAvviso) {
        autorizzazioneApplicazione.autorizzaLettura(idA2A);
        verificaAcceptCompatibileConPdf();

        it.govpay.pendenze.entity.PosizioneDebitoria posizione = posizioneDebitoriaService
                .trovaPerIdentificativo(idA2A, idPosizioneDebitoria)
                .orElseThrow(() -> new RisorsaNonTrovataException("nessuna posizione debitoria con "
                        + "idPosizioneDebitoria [" + idPosizioneDebitoria + "] per idA2A [" + idA2A + "]"));

        PubblicazionePosizione.verifica(posizioneDebitoriaService, posizione,
                "idA2A: " + idA2A + " | idPosizioneDebitoria: " + idPosizioneDebitoria);
        var debitore = debitoreDaStampare(posizione, idDebitore);
        AvvisoPdfPayloadMapper.verificaCausaleTradotta(personalizzazioneAvviso);
        AvvisoPdfPayloadMapper.verificaDataScadenzaAvvisoNonIndicata(personalizzazioneAvviso);
        List<List<Pendenza>> opzioni = opzioniStampabili(debitore);
        if (opzioni.isEmpty()) {
            throw new AvvisoDocumentoNonDisponibileException("Non sono state trovate opzioni di pagamento con rate "
                    + "pagabili da includere nella stampa della posizione debitoria [idA2A: " + idA2A
                    + " | idPosizioneDebitoria: " + idPosizioneDebitoria + "].");
        }
        for (List<Pendenza> pendenzeOpzione : opzioni) {
            for (Pendenza pendenza : pendenzeOpzione) {
                if (AvvisoPdfPayloadMapper.isPendenzaMbt(pendenza)) {
                    throw new AvvisoMbtException(
                            "Stampa posizione debitoria non disponibile: sono presenti dei pagamenti di Marca da Bollo");
                }
                if (AvvisoPdfPayloadMapper.isAnagraficaDebitoreAssente(pendenza)) {
                    throw new AvvisoAnagraficaAssenteException(
                            "Avviso PDF non disponibile: anagrafica del debitore assente.");
                }
            }
        }

        java.util.function.Consumer<java.io.OutputStream> chiamataStampe;
        if (opzioni.size() == 1) {
            List<Pendenza> pendenzeOpzione = opzioni.get(0);
            if (pendenzeOpzione.size() > 1 && !AvvisoPdfPayloadMapper.sonoRatePianoRateale(pendenzeOpzione)) {
                throw new AvvisoDocumentoNonDisponibileException("Avviso non disponibile per la posizione "
                        + "debitoria [idA2A: " + idA2A + " | idPosizioneDebitoria: " + idPosizioneDebitoria
                        + "]: l'opzione di pagamento ha più pendenze ma non è un piano rateale.");
            }
            PaymentNotice payload = pendenzeOpzione.size() == 1
                    ? avvisoPdfPayloadMapper.toPaymentNoticeDocumento(pendenzeOpzione.get(0), personalizzazioneAvviso)
                    : avvisoPdfPayloadMapper.toPaymentNoticeRate(pendenzeOpzione, personalizzazioneAvviso);
            chiamataStampe = output -> stampeClient.streamPaymentNotice(payload, output);
        } else if (AvvisoPdfPayloadMapper.sonoRidottoEScontato(opzioni)) {
            var payload = avvisoPdfPayloadMapper.toCdsViolation(opzioni, personalizzazioneAvviso);
            chiamataStampe = output -> stampeClient.streamCdsViolation(payload, output);
        } else if (AvvisoPdfPayloadMapper.sonoTutteSoglie(opzioni)) {
            PaymentNotice payload = avvisoPdfPayloadMapper
                    .toPaymentNoticeSoglie(opzioni.stream().map(o -> o.get(0)).toList(), personalizzazioneAvviso);
            chiamataStampe = output -> stampeClient.streamPaymentNotice(payload, output);
        } else if (AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(opzioni)) {
            PaymentNotice payload = avvisoPdfPayloadMapper.toPaymentNoticeUnicaERate(opzioni,
                    personalizzazioneAvviso);
            chiamataStampe = output -> stampeClient.streamPaymentNotice(payload, output);
        } else {
            throw new AvvisoDocumentoNonDisponibileException("Avviso non disponibile per la posizione debitoria "
                    + "[idA2A: " + idA2A + " | idPosizioneDebitoria: " + idPosizioneDebitoria + "]: con più opzioni "
                    + "di pagamento pagabili la stampa è prevista solo per rata unica e piano rateale con almeno due "
                    + "rate, ridotto e scontato, entro e oltre.");
        }

        currentResponse.setContentType(MediaType.APPLICATION_PDF_VALUE);
        currentResponse.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + idPosizioneDebitoria + ".pdf\"");
        try {
            var output = currentResponse.getOutputStream();
            externalCallMetricsRecorder.record("stampe", "payment_notice", () -> chiamataStampe.accept(output));
            currentResponse.flushBuffer();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return ResponseEntity.ok().build();
    }

    /**
     * Il debitore di cui si stampa l'avviso: quello indicato da {@code idDebitore}, oppure l'unico
     * della posizione. Con piu' debitori l'indicazione e' obbligatoria: ognuno ha i propri
     * numeri avviso, e un solo PDF non puo' mescolare quelli di persone diverse.
     */
    private static it.govpay.pendenze.entity.PdDebitore debitoreDaStampare(
            it.govpay.pendenze.entity.PosizioneDebitoria posizione, String idDebitore) {
        List<it.govpay.pendenze.entity.PdDebitore> debitori = posizione.getPdDebitori();
        if (idDebitore == null || idDebitore.isBlank()) {
            if (debitori.size() > 1) {
                throw new ValidazioneNonSuperataException("la posizione debitoria ha " + debitori.size()
                        + " debitori: 'idDebitore' e' obbligatorio");
            }
            return debitori.get(0);
        }
        return debitori.stream()
                .filter(d -> d.getDebitore().getIdentificativo().equalsIgnoreCase(idDebitore))
                .findFirst()
                .orElseThrow(() -> new RisorsaNonTrovataException("nessun debitore [" + idDebitore
                        + "] nella posizione debitoria"));
    }

    /**
     * Le pendenze pagabili ({@link StatoPendenza#NON_ESEGUITO}, ordinate per
     * {@code numeroRata}) di ciascuna opzione di pagamento della posizione — un elemento di
     * lista per opzione del debitore, con le opzioni senza alcuna pendenza pagabile escluse.
     */
    private static List<List<Pendenza>> opzioniStampabili(it.govpay.pendenze.entity.PdDebitore debitore) {
        List<List<Pendenza>> risultato = new ArrayList<>();
        for (it.govpay.pendenze.entity.OpzionePagamento opzione : debitore.getOpzioniPagamento()) {
            List<Pendenza> pagabili = opzione.getPendenze().stream()
                    .filter(p -> p.getStato() == StatoPendenza.NON_ESEGUITO)
                    .sorted(Comparator.comparingInt(Pendenza::getNumeroRata))
                    .toList();
            if (!pagabili.isEmpty()) {
                risultato.add(pagabili);
            }
        }
        return risultato;
    }

    /**
     * Verifica che l'Accept richiesto non escluda {@code application/pdf}, l'unico
     * content-type prodotto da questo endpoint.
     */
    private void verificaAcceptCompatibileConPdf() {
        String accept = currentRequest.getHeader("Accept");
        if (accept == null || accept.isBlank()) {
            return;
        }
        List<MediaType> richiesti = MediaType.parseMediaTypes(accept);
        if (qualitaPiuSpecifica(MediaType.APPLICATION_PDF, richiesti) <= 0) {
            throw new NotAcceptableMediaTypeException(
                    "Accept header non compatibile: questo endpoint produce solo application/pdf.");
        }
    }

    private static double qualitaPiuSpecifica(MediaType tipo, List<MediaType> richiesti) {
        return richiesti.stream()
                .filter(mt -> mt.isCompatibleWith(tipo))
                .max(Comparator.comparingInt(PosizioneDebitoriaController::specificita))
                .map(MediaType::getQualityValue)
                .orElse(0.0);
    }

    /** Match esatto (2) prevale su sottotipo wildcard, es. {@code application/*} (1), su {@code *}/{@code *} (0). */
    private static int specificita(MediaType mt) {
        if (!mt.isWildcardType() && !mt.isWildcardSubtype()) {
            return 2;
        }
        return mt.isWildcardType() ? 0 : 1;
    }

    /**
     * Applica un JSON Patch (RFC 6902, sottoinsieme add/remove/replace) alla posizione
     * debitoria — vedi Javadoc di {@link PosizioneDebitoriaMapper#toAggiornamentoPosizione} per i path
     * supportati e di {@link PosizioneDebitoriaService#aggiorna} per la rivalidazione e la
     * marcatura ACA applicate dopo il patch. Le opzioni di pagamento non si toccano qui
     * (vedi descrizione dell'operazione nello YAML).
     */
    @Override
    @Transactional
    public ResponseEntity<Void> updatePosizioneDebitoria(String idA2A, String idPosizioneDebitoria,
            List<PatchOp> patchOp) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        if (patchOp == null) {
            throw new ValidazioneNonSuperataException("body della richiesta mancante");
        }
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        var comando = mapper.toAggiornamentoPosizione(patchOp);
        PosizioneDebitoria posizione = posizioneAutorizzata(applicazione, idA2A, idPosizioneDebitoria);
        autorizzazioneAmbiti.verificaPendenze(applicazione, pendenze(posizione.getPdDebitoriInclusiRimossi().stream()
                .flatMap(d -> d.getOpzioniPagamento().stream())), NaturaOperazione.CREAZIONE_O_AGGIORNAMENTO_DATI);
        posizioneDebitoriaService.aggiorna(idA2A, idPosizioneDebitoria, comando);
        return ResponseEntity.ok().build();
    }

    /**
     * Aggiunge una nuova opzione di pagamento a ciascun debitore di una posizione debitoria
     * esistente, abbinata per identificativo — vedi
     * Javadoc di {@link PosizioneDebitoriaService#aggiungiOpzionePagamento} per l'ordine non
     * banale con cui l'opzione viene costruita/validata prima di essere collegata
     * all'aggregato gestito. {@code @Transactional} per lo stesso motivo di
     * {@link #getPosizioneDebitoria}: {@link PosizioneDebitoriaMapper#toOpzionePagamentoDto}
     * legge {@code entity.getPendenze()} sull'opzione appena creata — non un problema di per
     * se' (e' un oggetto costruito in memoria da questo stesso mapper, non un proxy LAZY
     * caricato dal DB), ma l'aggiunta e' avvenuta dentro la transazione del servizio: estendere
     * il confine qui evita comunque ogni rischio se la forma dell'aggregato cambiasse in
     * futuro. Nessun header {@code Location}: lo YAML non espone un GET per la singola
     * opzione di pagamento.
     */
    @Override
    @Transactional
    public ResponseEntity<List<OpzionePagamento>> addOpzionePagamento(String idA2A, String idPosizioneDebitoria,
            List<NuovaOpzionePagamentoDebitore> nuovaOpzionePagamentoDebitore) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        if (nuovaOpzionePagamentoDebitore == null) {
            throw new ValidazioneNonSuperataException("body della richiesta mancante");
        }
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        Long idDominio = posizioneAutorizzata(applicazione, idA2A, idPosizioneDebitoria).getIdDominio();
        List<it.govpay.pendenze.entity.OpzionePagamento> create = posizioneDebitoriaService
                .aggiungiOpzionePagamento(idA2A, idPosizioneDebitoria,
                        mapper.toOpzioniPerDebitore(idA2A, idDominio, nuovaOpzionePagamentoDebitore));
        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
                .body(create.stream().map(mapper::toOpzionePagamentoDto).toList());
    }

    /**
     * Aggiunge un debitore, con le sue opzioni, a una posizione esistente. {@code @Transactional}
     * perche' la risposta legge le collezioni LAZY del debitore appena creato.
     */
    @Override
    @Transactional
    public ResponseEntity<DebitorePosizione> addDebitore(String idA2A, String idPosizioneDebitoria,
            NuovoDebitorePosizione nuovoDebitorePosizione) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        if (nuovoDebitorePosizione == null) {
            throw new ValidazioneNonSuperataException("body della richiesta mancante");
        }
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        Long idDominio = posizioneAutorizzata(applicazione, idA2A, idPosizioneDebitoria).getIdDominio();
        it.govpay.pendenze.entity.PdDebitore creato = posizioneDebitoriaService.aggiungiDebitore(idA2A,
                idPosizioneDebitoria, mapper.toDatiPdDebitore(idA2A, idDominio, nuovoDebitorePosizione));
        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
                .body(mapper.toDebitorePosizioneDto(creato));
    }

    /** Aggiorna anagrafica e notifica SEND di un debitore (JSON Patch), vedi {@link PosizioneDebitoriaMapper#toAggiornamentoDebitore}. */
    @Override
    @Transactional
    public ResponseEntity<DebitorePosizione> updateDebitore(String idA2A, String idPosizioneDebitoria,
            String identificativoDebitore, List<PatchOp> patchOp) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        if (patchOp == null) {
            throw new ValidazioneNonSuperataException("body della richiesta mancante");
        }
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        var comando = mapper.toAggiornamentoDebitore(patchOp);
        verificaDebitore(applicazione, idA2A, idPosizioneDebitoria, identificativoDebitore,
                NaturaOperazione.CREAZIONE_O_AGGIORNAMENTO_DATI);
        it.govpay.pendenze.entity.PdDebitore aggiornato = posizioneDebitoriaService.aggiornaDebitore(idA2A,
                idPosizioneDebitoria, identificativoDebitore, comando);
        return ResponseEntity.ok(mapper.toDebitorePosizioneDto(aggiornato));
    }

    /** Rimozione logica di un debitore, vedi {@link PosizioneDebitoriaService#rimuoviDebitore}. */
    @Override
    @Transactional
    public ResponseEntity<Void> deleteDebitore(String idA2A, String idPosizioneDebitoria,
            String identificativoDebitore) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        verificaDebitore(applicazione, idA2A, idPosizioneDebitoria, identificativoDebitore,
                NaturaOperazione.CAMBIO_DI_STATO);
        posizioneDebitoriaService.rimuoviDebitore(idA2A, idPosizioneDebitoria, identificativoDebitore);
        return ResponseEntity.noContent().build();
    }

    /**
     * Aggiunge una pendenza a un'opzione di pagamento ESISTENTE — vedi Javadoc di
     * {@code PosizioneDebitoriaService#aggiungiPendenza} per i vincoli (opzione
     * {@code DISPONIBILE}; la cardinalita' massima della tipologia e' verificata dal
     * validatore di libreria, non qui, perche' e' la stessa fonte unica usata in creazione).
     * L'appartenenza di {@code idOpzionePagamento} a QUESTA posizione/applicazione e'
     * verificata dal servizio, non qui — stesso principio di {@link #updateOpzionePagamento}.
     */
    @Override
    @Transactional
    public ResponseEntity<it.govpay.pendenze.api.model.Pendenza> addPendenza(String idA2A,
            String idPosizioneDebitoria, java.util.UUID idOpzionePagamento, NuovaPendenza nuovaPendenza) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        if (nuovaPendenza == null) {
            throw new ValidazioneNonSuperataException("body della richiesta mancante");
        }
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        PosizioneDebitoria posizione = posizioneAutorizzata(applicazione, idA2A, idPosizioneDebitoria);
        opzione(posizione, idPosizioneDebitoria, idOpzionePagamento);
        it.govpay.pendenze.entity.Pendenza creata = posizioneDebitoriaService.aggiungiPendenza(idA2A,
                idPosizioneDebitoria, idOpzionePagamento,
                mapper.toPendenza(idA2A, posizione.getIdDominio(), nuovaPendenza));
        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED).body(mapper.toPendenzaDto(creata));
    }

    /**
     * Aggiorna la notifica SEND di un'opzione, oppure la annulla o ripristina — le uniche due
     * transizioni di stato raggiungibili da questo endpoint (vedi Javadoc di
     * {@link PosizioneDebitoriaMapper#validaPatchStatoOpzione}: l'attivazione e' innescata da
     * un pagamento reale, mai da un PATCH del chiamante). Entrambe cascata anche su tutte le
     * pendenze dell'opzione (vedi Javadoc di {@code PosizioneDebitoriaService#annulla(UUID)}/
     * {@code #ripristina(UUID)}) — nessuna regola di transizione qui, solo smistamento verso
     * il metodo giusto in base al valore validato. L'appartenenza di {@code idOpzionePagamento}
     * a QUESTA posizione/applicazione e' verificata dal servizio (vedi Javadoc di
     * {@code PosizioneDebitoriaService#annulla(String, String, UUID)}), non qui:
     * {@code idOpzionePagamento} da solo non e' altrimenti legato a nessun controllo di
     * appartenenza.
     */
    @Override
    @Transactional
    public ResponseEntity<Void> updateOpzionePagamento(String idA2A, String idPosizioneDebitoria,
            java.util.UUID idOpzionePagamento, List<PatchOp> patchOp) {
        ApplicazioneEntity applicazione = autorizzazioneApplicazione.autorizzaScrittura(idA2A);
        posizioneDebitoriaService.bloccaPosizione(idA2A, idPosizioneDebitoria);
        PosizioneDebitoriaMapper.PatchOpzione modifica = mapper.toPatchOpzione(patchOp);
        PosizioneDebitoria posizione = posizioneAutorizzata(applicazione, idA2A, idPosizioneDebitoria);
        autorizzazioneAmbiti.verificaPendenze(applicazione,
                pendenze(Stream.of(opzione(posizione, idPosizioneDebitoria, idOpzionePagamento))),
                modifica.isTransizioneDiStato() ? NaturaOperazione.CAMBIO_DI_STATO
                        : NaturaOperazione.CREAZIONE_O_AGGIORNAMENTO_DATI);
        if (!modifica.isTransizioneDiStato()) {
            posizioneDebitoriaService.aggiornaNotificaSend(idA2A, idPosizioneDebitoria, idOpzionePagamento,
                    modifica.sendAbilitato(), modifica.sendNav());
        } else if (modifica.stato() == it.govpay.pendenze.model.StatoOpzionePagamento.ANNULLATA) {
            posizioneDebitoriaService.annulla(idA2A, idPosizioneDebitoria, idOpzionePagamento);
        } else {
            posizioneDebitoriaService.ripristina(idA2A, idPosizioneDebitoria, idOpzionePagamento);
        }
        return ResponseEntity.ok().build();
    }

    /**
     * Nessun campo ordinabile per default (vedi Javadoc di {@link CriteriOrdinamento}):
     * questo endpoint ne espone solo tre, ragionevoli per un elenco di posizioni e tutti
     * colonne dirette di {@code documenti} — nessuna indicazione esplicita nello YAML su
     * quali offrire. Ignorati in modalita' cursore, dove l'ordinamento e' fisso (vedi
     * {@link #ORDINAMENTO_FISSO_CURSORE}).
     */
    private static final Map<String, String> CAMPI_ORDINABILI = Map.of(
            "dataCreazione", "dataCreazione",
            "dataPubblicazione", "dataPubblicazione",
            // idPosizioneDebitoria (nome esterno, l'IUPD) non e' una colonna: si ordina sulla
            // sua parte persistita, codDocumento (vedi Javadoc di PosizioneDebitoria).
            "idPosizioneDebitoria", "codDocumento");

    /**
     * {@code @Transactional} qui per lo stesso motivo di {@link #getPosizioneDebitoria}:
     * {@code toIndexDto} legge i dati della posizione, anche essi LAZY.
     *
     * <p>Due modalita' di paginazione mutuamente esclusive (standard condiviso con
     * govpay-console-api): a offset ({@code offset}/{@code limit}, ordinamento libero via
     * {@code sort}, conteggio opzionale via {@code total}) o a cursore ({@code cursor},
     * ordinamento fisso {@link #ORDINAMENTO_FISSO_CURSORE}, nessun conteggio). La modalita'
     * cursore e' attiva se {@code cursor} e' presente nella richiesta, anche vuoto (prima
     * pagina cursore); in tal caso {@code offset}/{@code sort} espliciti e {@code total=true}
     * sono rifiutati con 400 ({@link #rifiutaSeIncompatibiliConCursore}).</p>
     */
    @Override
    @Transactional(readOnly = true)
    public ResponseEntity<PosizioniDebitorie> findPosizioniDebitorie(String idA2A, String idDebitore, Integer offset,
            String cursor, Integer limit, String sort, String fields, Boolean total) {
        autorizzazioneApplicazione.autorizzaLettura(idA2A);
        boolean modalitaCursore = cursor != null;
        if (modalitaCursore) {
            rifiutaSeIncompatibiliConCursore(sort, total);
        }

        PosizioniDebitorie dto = new PosizioniDebitorie();
        List<PosizioneDebitoriaIndex> risultati;

        if (modalitaCursore) {
            CursorCodec.Cursore decodificato = cursor.isBlank() ? null : CursorCodec.decode(cursor);
            PaginaSenzaConteggio<PosizioneDebitoria> pagina = posizioneDebitoriaService.cercaPerDebitoreDaCursore(
                    idA2A, idDebitore, decodificato == null ? null : decodificato.dataCreazione(),
                    decodificato == null ? null : decodificato.id(), limit);
            risultati = pagina.risultati().stream().map(mapper::toIndexDto).toList();
            if (pagina.haAltriRisultati() && !pagina.risultati().isEmpty()) {
                PosizioneDebitoria ultima = pagina.risultati().get(pagina.risultati().size() - 1);
                dto.setNextCursor(CursorCodec.encode(ultima.getDataCreazione(), ultima.getId()));
            }
        } else {
            int offsetEffettivo = QueryParamUtils.isExplicit(currentRequest, "offset") ? offset : 0;
            Sort ordinamento = CriteriOrdinamento.parse(sort, CAMPI_ORDINABILI);
            Pageable pageable = OffsetPageRequest.of(offsetEffettivo, limit, ordinamento);

            Pagination pagination = new Pagination(offsetEffettivo, limit, false);
            if (Boolean.TRUE.equals(total)) {
                PaginaRisultati<PosizioneDebitoria> pagina = posizioneDebitoriaService.cercaPerDebitore(idA2A,
                        idDebitore, pageable);
                risultati = pagina.risultati().stream().map(mapper::toIndexDto).toList();
                pagination.setHasNextPage(pagina.haAltriRisultati());
                pagination.setTotalResults(Math.toIntExact(pagina.numeroRisultatiTotali()));
                pagination.setTotalPages(
                        (int) Math.ceil(pagina.numeroRisultatiTotali() / (double) limit));
            } else {
                PaginaSenzaConteggio<PosizioneDebitoria> pagina = posizioneDebitoriaService
                        .cercaPerDebitoreSenzaConteggio(idA2A, idDebitore, pageable);
                risultati = pagina.risultati().stream().map(mapper::toIndexDto).toList();
                pagination.setHasNextPage(pagina.haAltriRisultati());
            }
            dto.setPagination(pagination);
        }

        dto.setResults(SelezioneCampi.applica(risultati, fields, objectMapper));
        return ResponseEntity.ok(dto);
    }

    /**
     * In modalita' cursore sono incompatibili {@code offset}/{@code sort} espliciti e
     * {@code total=true} (stessa regola di govpay-console-api,
     * {@code ListQueryValidator#rejectCursorIncompatible}). {@code offset} richiede
     * l'ispezione della query string grezza ({@link QueryParamUtils#isExplicit}) perche' lo
     * YAML gli assegna un default (0): l'argomento del metodo generato vale sempre 0 se
     * assente, indistinguibile da un {@code ?offset=0} esplicito. {@code sort}/{@code total}
     * non hanno questo problema ({@code sort} non ha default, {@code total} ha default
     * {@code false}: solo un valore esplicito {@code true} e' possibile).
     */
    private void rifiutaSeIncompatibiliConCursore(String sort, Boolean total) {
        if (QueryParamUtils.isExplicit(currentRequest, "offset")) {
            throw new ValidazioneNonSuperataException(
                    "parametri 'offset' e 'cursor' mutuamente esclusivi: usare solo uno dei due "
                            + "(cursor per paginazione keyset, offset per paginazione a offset)");
        }
        if (sort != null && !sort.isBlank()) {
            throw new ValidazioneNonSuperataException(
                    "in modalita' cursore (?cursor=...) l'ordinamento e' fisso (" + ORDINAMENTO_FISSO_CURSORE
                            + "): non specificare 'sort'");
        }
        if (Boolean.TRUE.equals(total)) {
            throw new ValidazioneNonSuperataException(
                    "in modalita' cursore (?cursor=...) il conteggio totale non e' disponibile: "
                            + "'total=true' non e' compatibile. Usa la presenza di 'nextCursor' in "
                            + "risposta per sapere se ci sono altre pagine");
        }
    }

    /**
     * Posizione dell'applicazione, con l'autorizzazione sul suo dominio e sulla sua unita'
     * operativa gia' verificata.
     */
    private PosizioneDebitoria posizioneAutorizzata(ApplicazioneEntity applicazione, String idA2A,
            String idPosizioneDebitoria) {
        PosizioneDebitoria posizione = posizioneDebitoriaService.trovaPerIdentificativo(idA2A, idPosizioneDebitoria)
                .orElseThrow(() -> new RisorsaNonTrovataException("nessuna posizione debitoria con idPosizioneDebitoria ["
                        + idPosizioneDebitoria + "] per idA2A [" + idA2A + "]"));
        autorizzazioneAmbiti.verificaDominioEUnitaOperativa(applicazione, posizione.getIdDominio(),
                posizione.getIdUnitaOperativa());
        return posizione;
    }

    /** Autorizzazione sulla posizione e sulle pendenze di un suo debitore non rimosso. */
    private void verificaDebitore(ApplicazioneEntity applicazione, String idA2A, String idPosizioneDebitoria,
            String identificativoDebitore, NaturaOperazione natura) {
        PosizioneDebitoria posizione = posizioneAutorizzata(applicazione, idA2A, idPosizioneDebitoria);
        var pdDebitore = posizione.getPdDebitori().stream()
                .filter(d -> d.getDebitore().getIdentificativo().equals(identificativoDebitore))
                .findFirst()
                .orElseThrow(() -> new RisorsaNonTrovataException("nessun debitore [" + identificativoDebitore
                        + "] nella posizione debitoria [" + idPosizioneDebitoria + "]"));
        autorizzazioneAmbiti.verificaPendenze(applicazione, pendenze(pdDebitore.getOpzioniPagamento().stream()),
                natura);
    }

    /** Opzione appartenente alla posizione, anche se di un debitore rimosso. */
    private static it.govpay.pendenze.entity.OpzionePagamento opzione(PosizioneDebitoria posizione,
            String idPosizioneDebitoria, UUID idOpzionePagamento) {
        return posizione.getPdDebitoriInclusiRimossi().stream()
                .flatMap(d -> d.getOpzioniPagamento().stream())
                .filter(o -> o.getIdOpzionePagamento().equals(idOpzionePagamento))
                .findFirst()
                .orElseThrow(() -> new RisorsaNonTrovataException("nessuna opzione di pagamento ["
                        + idOpzionePagamento + "] per idPosizioneDebitoria [" + idPosizioneDebitoria + "]"));
    }

    private static List<Pendenza> pendenze(Stream<it.govpay.pendenze.entity.OpzionePagamento> opzioni) {
        return opzioni.flatMap(o -> o.getPendenze().stream()).toList();
    }
}
