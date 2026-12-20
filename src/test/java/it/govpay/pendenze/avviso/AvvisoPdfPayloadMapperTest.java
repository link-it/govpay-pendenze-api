package it.govpay.pendenze.avviso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import it.govpay.common.entity.DominioEntity;
import it.govpay.common.entity.IbanAccreditoEntity;
import it.govpay.common.entity.StazioneEntity;
import it.govpay.common.entity.TributoEntity;
import it.govpay.common.repository.DominioLogoRepository;
import it.govpay.common.repository.DominioRepository;
import it.govpay.common.repository.IbanAccreditoRepository;
import it.govpay.common.repository.TributoRepository;
import it.govpay.pendenze.api.model.LinguaSecondaria;
import it.govpay.pendenze.api.model.PersonalizzazioneAvviso;
import it.govpay.pendenze.entity.OpzionePagamento;
import it.govpay.pendenze.entity.Pendenza;
import it.govpay.pendenze.entity.PosizioneDebitoria;
import it.govpay.pendenze.entity.Debitore;
import it.govpay.pendenze.entity.PdDebitore;
import it.govpay.pendenze.entity.VocePendenza;
import it.govpay.pendenze.model.TipoSoggetto;
import it.govpay.pendenze.model.TipologiaOpzionePagamento;
import it.govpay.stampe.client.model.CdsViolation;
import it.govpay.stampe.client.model.Languages;
import it.govpay.stampe.client.model.PaymentNotice;
import it.govpay.stampe.client.model.ThresholdType;

class AvvisoPdfPayloadMapperTest {

    private static final long ID_DOMINIO = 1L;

    private final DominioRepository dominioRepository = mock(DominioRepository.class);
    private final IbanAccreditoRepository ibanAccreditoRepository = mock(IbanAccreditoRepository.class);
    private final TributoRepository tributoRepository = mock(TributoRepository.class);
    private final DominioLogoRepository dominioLogoRepository = mock(DominioLogoRepository.class);
    private final AvvisoPdfPayloadMapper mapper = new AvvisoPdfPayloadMapper(dominioRepository,
            ibanAccreditoRepository, tributoRepository, dominioLogoRepository, null);

    private DominioEntity dominio() {
        StazioneEntity stazione = new StazioneEntity();
        stazione.setApplicationCode(1);
        return DominioEntity.builder()
                .codDominio("12345678901")
                .ragioneSociale("Comune di Test")
                .auxDigit(0)
                .stazione(stazione)
                .build();
    }

    private Pendenza pendenza(DominioEntity dominio, String indirizzo) {
        Debitore soggetto = new Debitore();
        soggetto.setTipo(TipoSoggetto.F);
        soggetto.setIdentificativo("RSSMRA80A01H501U");
        soggetto.setAnagrafica("Mario Rossi");
        soggetto.setIndirizzo(indirizzo);
        soggetto.setCivico("10");
        soggetto.setCap("00100");
        soggetto.setLocalita("Roma");
        soggetto.setProvincia("RM");
        return pendenzaConSoggetto(dominio, soggetto);
    }

    private Pendenza pendenzaConSoggetto(DominioEntity dominio, Debitore soggetto) {
        PosizioneDebitoria posizioneDebitoria = new PosizioneDebitoria();
        posizioneDebitoria.setDescrizione("Diritti di segreteria");
        PdDebitore pdDebitore = new PdDebitore();
        pdDebitore.setDebitore(soggetto);
        posizioneDebitoria.addPdDebitore(pdDebitore);

        OpzionePagamento opzionePagamento = new OpzionePagamento();
        pdDebitore.addOpzionePagamento(opzionePagamento);
        opzionePagamento.setDataScadenza(LocalDate.of(2026, 12, 31));

        Pendenza pendenza = new Pendenza();
        pendenza.setOpzionePagamento(opzionePagamento);
        pendenza.setIdDominio(ID_DOMINIO);
        pendenza.setImporto(100.0);
        pendenza.setIuv("123456789012345");
        pendenza.setNumeroAvviso("001123456789012345");

        when(dominioRepository.findById(eq(ID_DOMINIO))).thenReturn(Optional.of(dominio));
        return pendenza;
    }

    @Test
    void mappaCreditoreDebitoreETitolo() {
        DominioEntity dominio = dominio();
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio, "Via Roma"), null);

        assertThat(notice.getLanguage()).isEqualTo(Languages.IT);
        assertThat(notice.getTitle()).isEqualTo("Diritti di segreteria");
        assertThat(notice.getCreditor().getFiscalCode()).isEqualTo("12345678901");
        assertThat(notice.getCreditor().getBusinessName()).isEqualTo("Comune di Test");
        assertThat(notice.getDebtor().getFiscalCode()).isEqualTo("RSSMRA80A01H501U");
        assertThat(notice.getDebtor().getFullName()).isEqualTo("Mario Rossi");
        assertThat(notice.getDebtor().getAddressLine1()).isEqualTo("Via Roma, 10");
        assertThat(notice.getDebtor().getAddressLine2()).isEqualTo("00100 Roma (RM)");
    }

    @Test
    void cbillCodeLettoDalDominio() {
        DominioEntity dominio = DominioEntity.builder()
                .codDominio("12345678901")
                .ragioneSociale("Comune di Test")
                .auxDigit(0)
                .cbill(("ABCDE"))
                .stazione(new StazioneEntity())
                .build();

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio, "Via Roma"), null);

        assertThat(notice.getCreditor().getCbillCode()).isEqualTo("ABCDE");
    }

    @Test
    void payOnWebsiteTrueSeIlDominioConsenteIlPagamentoDalSito() {
        DominioEntity dominio = dominio();
        dominio.setPagamentoSito(true);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio, "Via Roma"), null);

        assertThat(notice.getCreditor().getPayOnWebsite()).isTrue();
    }

    @Test
    void payOnWebsiteFalseSeIlDominioNonConsenteIlPagamentoDalSito() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getCreditor().getPayOnWebsite()).isFalse();
    }

    /** Dominio letto senza la colonna valorizzata (es. entity costruita a mano): vale false. */
    @Test
    void payOnWebsiteFalseSePagamentoSitoNullo() {
        DominioEntity dominio = dominio();
        dominio.setPagamentoSito(null);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio, "Via Roma"), null);

        assertThat(notice.getCreditor().getPayOnWebsite()).isFalse();
    }

    @Test
    void cbillCodeAssenteSeDominioNonLoHaConfigurato() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getCreditor().getCbillCode()).isNull();
    }

    @Test
    void indirizzoAssenteNonValorizzaAddressLine1() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), null), null);

        assertThat(notice.getDebtor().getAddressLine1()).isNull();
    }

    // --- first_logo: letto da DominioLogoRepository (govpay-common), per codDominio ---

    @Test
    void firstLogoVuotoSeIlDominioNonHaUnLogoCaricato() {
        when(dominioLogoRepository.findLogoByCodDominio("12345678901")).thenReturn(Optional.empty());

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getFirstLogo()).isEmpty();
    }

    /** Colonna {@code logo} presente ma nulla: la query JPQL puo' restituire un Optional non
     * vuoto con contenuto nullo (vedi {@code DominioLogoRepositoryTest} in govpay-common). */
    @Test
    void firstLogoVuotoSeLaColonnaLogoENulla() {
        when(dominioLogoRepository.findLogoByCodDominio("12345678901")).thenReturn(Optional.ofNullable(null));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getFirstLogo()).isEmpty();
    }

    @Test
    void firstLogoLettoDalDominio() {
        byte[] logo = { 1, 2, 3 };
        when(dominioLogoRepository.findLogoByCodDominio("12345678901")).thenReturn(Optional.of(logo));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getFirstLogo()).isEqualTo(logo);
    }

    @Test
    void fullQrcodeENoticeNumberDallaPendenza() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getFull().getNoticeNumber()).isEqualTo("001123456789012345");
        assertThat(notice.getFull().getQrcode())
                .isEqualTo("PAGOPA|002|001123456789012345|12345678901|10000");
        assertThat(notice.getFull().getDueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    private static OffsetDateTime giorno(int anno, int mese, int giorno) {
        return OffsetDateTime.of(anno, mese, giorno, 0, 0, 0, 0, java.time.ZoneOffset.UTC);
    }

    @Test
    void dataStampataSenzaAltreDateEQuellaDellOpzione() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getFull().getDueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void dataStampataDellaPendenzaPrevaleSuQuellaDellOpzione() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setDataScadenza(giorno(2026, 11, 30));

        assertThat(mapper.toPaymentNotice(pendenza, null).getFull().getDueDate())
                .isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void dataStampataDataValiditaPrevaleSuScadenzaPendenzaEOpzione() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setDataScadenza(giorno(2026, 11, 30));
        pendenza.setDataValidita(giorno(2026, 12, 10));

        assertThat(mapper.toPaymentNotice(pendenza, null).getFull().getDueDate())
                .isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void dataStampataDallaProprietaPrevaleSuDataValidita() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setDataValidita(giorno(2026, 12, 10));
        pendenza.setProprieta("{\"dataScandenzaAvviso\":[2027,3,31]}");

        assertThat(mapper.toPaymentNotice(pendenza, null).getFull().getDueDate())
                .isEqualTo(LocalDate.of(2027, 3, 31));
    }

    @Test
    void dataStampataIndicataNellaRichiestaPrevaleSuTuttoIlRegistrato() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setProprieta("{\"dataScandenzaAvviso\":[2027,3,31]}");

        PaymentNotice notice = mapper.toPaymentNotice(pendenza,
                new PersonalizzazioneAvviso().dataScadenzaAvviso(LocalDate.of(2027, 6, 30)));

        assertThat(notice.getFull().getDueDate()).isEqualTo(LocalDate.of(2027, 6, 30));
    }

    @Test
    void flagNellaProprietaNascondeLaDataStampata() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setProprieta("{\"nascondiDataScadenzaAvviso\":true}");

        assertThat(mapper.toPaymentNotice(pendenza, null).getFull().getDueDate()).isNull();
    }

    @Test
    void flagNellaRichiestaNascondeLaDataStampataAncheSeIndicataUnaData() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"),
                new PersonalizzazioneAvviso().nascondiDataScadenzaAvviso(true)
                        .dataScadenzaAvviso(LocalDate.of(2027, 6, 30)));

        assertThat(notice.getFull().getDueDate()).isNull();
    }

    @Test
    void flagFalsoNellaRichiestaMostraLaDataAncheSeLaProprietaLaNasconde() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setProprieta("{\"nascondiDataScadenzaAvviso\":true}");

        PaymentNotice notice = mapper.toPaymentNotice(pendenza,
                new PersonalizzazioneAvviso().nascondiDataScadenzaAvviso(false));

        assertThat(notice.getFull().getDueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void flagNascondeLaDataSuTuttiIPuntiDellAvvisoDiUnaRata() {
        PaymentNotice notice = mapper.toPaymentNoticeRate(
                List.of(pendenza(dominio(), "Via Roma")),
                new PersonalizzazioneAvviso().nascondiDataScadenzaAvviso(true));

        assertThat(notice.getInstalments().get(0).getDueDate()).isNull();
    }

    @Test
    void giorniDiValiditaConfiguratiSiApplicanoSoloSenzaAltreDate() {
        AvvisoPdfPayloadMapper conGiorni = new AvvisoPdfPayloadMapper(dominioRepository, ibanAccreditoRepository,
                tributoRepository, dominioLogoRepository, 10);
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.getOpzionePagamento().setDataScadenza(null);
        pendenza.setDataCreazione(giorno(2026, 12, 1));

        assertThat(conGiorni.toPaymentNotice(pendenza, null).getFull().getDueDate())
                .isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(mapper.toPaymentNotice(pendenza, null).getFull().getDueDate()).isNull();
    }

    @Test
    void nessunaLinguaSecondariaSeAssente() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getSecondLanguage()).isNull();
    }

    @Test
    void linguaSecondariaValorizzataImpostaBilinguismo() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(LinguaSecondaria.EN, null, null, null));

        assertThat(notice.getSecondLanguage().getBilinguism()).isTrue();
        assertThat(notice.getSecondLanguage().getLanguage()).isEqualTo(Languages.EN);
    }

    @Test
    void deMapsToClientDE() {
        assertThat(AvvisoPdfPayloadMapper.toClientLanguage(LinguaSecondaria.DE)).isEqualTo(Languages.DE);
    }

    @Test
    void frMapsToClientFR() {
        assertThat(AvvisoPdfPayloadMapper.toClientLanguage(LinguaSecondaria.FR)).isEqualTo(Languages.FR);
    }

    @Test
    void slMapsToClientSL() {
        assertThat(AvvisoPdfPayloadMapper.toClientLanguage(LinguaSecondaria.SL)).isEqualTo(Languages.SL);
    }

    @Test
    void nullMapsToNull() {
        assertThat(AvvisoPdfPayloadMapper.toClientLanguage(null)).isNull();
    }

    // --- title ('oggetto del pagamento'): causale della pendenza se presente, altrimenti la
    //     descrizione della posizione debitoria (fallback) ---

    @Test
    void titleEhLaDescrizioneDellaPosizioneDebitoria() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getTitle()).isEqualTo("Diritti di segreteria");
    }

    /**
     * {@code toPaymentNoticeDocumento} e' usato quando l'identita' stampata e' il
     * documento/la posizione (collassato a una sola pendenza da {@code getAvvisiDocumento}/
     * {@code getStampaPosizioneDebitoria}), non la pendenza stessa: a differenza di
     * {@code toPaymentNotice}, ignora sempre la causale della pendenza, anche se presente.
     */
    @Test
    void toPaymentNoticeDocumentoIgnoraLaCausaleUsaSempreLaDescrizioneAncheConUnaSolaPendenza() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setCausaleVersamento("Causale specifica della rata");

        PaymentNotice notice = mapper.toPaymentNoticeDocumento(pendenza, null);

        assertThat(notice.getTitle()).isEqualTo("Diritti di segreteria");
    }

    @Test
    void titleEhLaCausaleDellaPendenzaSePresenteInvecePrecedenzaSullaDescrizione() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setCausaleVersamento("Causale specifica della rata");

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getTitle()).isEqualTo("Causale specifica della rata");
    }

    /** La causale e' testo in chiaro: esce invariata, anche se somiglia al vecchio formato "01 <base64>". */
    @ParameterizedTest
    @ValueSource(strings = { "Più però perché città", "Diritti € 10,00 «saldo»", "01 VEFSSSAyMDI2" })
    void titleEhLaCausaleInChiaroInvariata(String causale) {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setCausaleVersamento(causale);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getTitle()).isEqualTo(causale);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   " })
    void titleEhLaDescrizioneDellaPosizioneDebitoriaSeCausaleVuota(String causale) {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.setCausaleVersamento(causale);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getTitle()).isEqualTo("Diritti di segreteria");
    }

    @Test
    void secondLanguageTitleEhCausaleTradottaSeValorizzata() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(LinguaSecondaria.EN, "Secretarial fees", null, null));

        assertThat(notice.getSecondLanguage().getTitle()).isEqualTo("Secretarial fees");
    }

    @Test
    void secondLanguageTitleAssenteSeCausaleTradottaNonValorizzata() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(LinguaSecondaria.EN, null, null, null));

        assertThat(notice.getSecondLanguage().getTitle()).isNull();
    }

    // --- informativaImporto: inoltrata cosi' com'e' a govpay-stampe ---

    @Test
    void informativaImportoAssenteDiDefault() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getInformativaImporto()).isNull();
    }

    @Test
    void informativaImportoValorizzataInoltrataAGovpayStampe() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(null, null, "Testo personalizzato", null));

        assertThat(notice.getInformativaImporto()).isEqualTo("Testo personalizzato");
    }

    @Test
    void informativaImportoVuotaInoltrataCosiComE() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(null, null, "", null));

        assertThat(notice.getInformativaImporto()).isEmpty();
    }

    // --- second_language.informativaImporto: inoltrata cosi' com'e' a govpay-stampe ---

    @Test
    void secondLanguageInformativaImportoAssenteSeNonValorizzata() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(LinguaSecondaria.EN, null, null, null));

        assertThat(notice.getSecondLanguage().getInformativaImporto()).isNull();
    }

    @Test
    void secondLanguageInformativaImportoInoltrataAGovpayStampe() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), personalizzazione(LinguaSecondaria.EN, null, "Testo personalizzato", "Custom text"));

        assertThat(notice.getSecondLanguage().getInformativaImporto()).isEqualTo("Custom text");
    }

    private static PersonalizzazioneAvviso personalizzazione(LinguaSecondaria lingua, String causaleTradotta,
            String informativaImporto, String informativaImportoTradotta) {
        return new PersonalizzazioneAvviso().linguaSecondaria(lingua).causaleTradotta(causaleTradotta)
                .informativaImporto(informativaImporto).informativaImportoTradotta(informativaImportoTradotta);
    }

    // --- bollettino postale: valorizzazione dell'IBAN (govpay-stampe lo esige con postal=true) ---

    private static IbanAccreditoEntity iban(String codIban, boolean postale) {
        IbanAccreditoEntity entity = new IbanAccreditoEntity();
        entity.setCodIban(codIban);
        entity.setPostale(postale);
        return entity;
    }

    private static VocePendenza primaVoce(Pendenza pendenza) {
        VocePendenza voce = new VocePendenza();
        pendenza.getVoci().add(voce);
        return voce;
    }

    @Test
    void pendenzaSenzaVociNonEPostale() {
        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio(), "Via Roma"), null);

        assertThat(notice.getPostal()).isFalse();
        assertThat(notice.getFull().getIban()).isNull();
    }

    @Test
    void ibanAccreditoSullaPrimaVocePostaleAttivaIlBollettino() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        primaVoce(pendenza).setIdIbanAccredito(10L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getPostal()).isTrue();
        assertThat(notice.getFull().getIban().getIbanCode()).isEqualTo("IT60X0542811101000000123456");
    }

    /**
     * Pendenza a riferimento: la voce non ha {@code idIbanAccredito} valorizzato e l'IBAN va
     * ereditato dal tipo entrata del dominio ({@code tributi}), come fa console-api.
     */
    @Test
    void pendenzaARiferimentoEreditaLIbanPostaleDalTributo() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        primaVoce(pendenza).setIdTributo(20L);
        TributoEntity tributo = new TributoEntity();
        tributo.setIbanAccredito(iban("IT60X0542811101000000999999", true));
        when(tributoRepository.findById(20L)).thenReturn(Optional.of(tributo));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getPostal()).isTrue();
        assertThat(notice.getFull().getIban().getIbanCode()).isEqualTo("IT60X0542811101000000999999");
    }

    @Test
    void ibanSullaVocePrevaleSuQuelloDelTributo() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        VocePendenza voce = primaVoce(pendenza);
        voce.setIdIbanAccredito(10L);
        voce.setIdTributo(20L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getFull().getIban().getIbanCode()).isEqualTo("IT60X0542811101000000123456");
    }

    /** Stesso vincolo del legacy: l'appoggio si guarda solo se l'accredito non e' postale. */
    @Test
    void ibanDiAppoggioUsatoQuandoLAccreditoNonEPostale() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        VocePendenza voce = primaVoce(pendenza);
        voce.setIdIbanAccredito(10L);
        voce.setIdIbanAppoggio(11L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", false)));
        when(ibanAccreditoRepository.findById(11L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000777777", true)));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getPostal()).isTrue();
        assertThat(notice.getFull().getIban().getIbanCode()).isEqualTo("IT60X0542811101000000777777");
    }

    @Test
    void nessunIbanPostaleNessunBollettinoPostale() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        primaVoce(pendenza).setIdIbanAccredito(10L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", false)));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getPostal()).isFalse();
        assertThat(notice.getFull().getIban()).isNull();
    }

    /** Intestatario e autorizzazione si inviano grezzi: i fallback li applica govpay-stampe. */
    @Test
    void intestatarioEAutorizzazioneInoltratiGrezzi() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        primaVoce(pendenza).setIdIbanAccredito(10L);
        IbanAccreditoEntity accredito = iban("IT60X0542811101000000123456", true);
        accredito.setIntestatario("Comune di Test");
        accredito.setAutStampaPoste("AUT. 123/2026");
        when(ibanAccreditoRepository.findById(10L)).thenReturn(Optional.of(accredito));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getFull().getIban().getOwnerBusinessName()).isEqualTo("Comune di Test");
        assertThat(notice.getFull().getIban().getPostalAuthMessage()).isEqualTo("AUT. 123/2026");
    }

    @Test
    void ownerBusinessNameTroncatoA50Caratteri() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        primaVoce(pendenza).setIdIbanAccredito(10L);
        IbanAccreditoEntity accredito = iban("IT60X0542811101000000123456", true);
        accredito.setIntestatario("A".repeat(60));
        when(ibanAccreditoRepository.findById(10L)).thenReturn(Optional.of(accredito));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getFull().getIban().getOwnerBusinessName()).hasSize(50);
    }

    // --- troncamento: i limiti dello schema (pagoPA) si applicano DOPO la concatenazione ---

    private static Debitore soggettoCon(String anagrafica, String indirizzo, String civico, String cap,
            String localita, String provincia) {
        Debitore soggetto = new Debitore();
        soggetto.setTipo(TipoSoggetto.F);
        soggetto.setIdentificativo("RSSMRA80A01H501U");
        soggetto.setAnagrafica(anagrafica);
        soggetto.setIndirizzo(indirizzo);
        soggetto.setCivico(civico);
        soggetto.setCap(cap);
        soggetto.setLocalita(localita);
        soggetto.setProvincia(provincia);
        return soggetto;
    }

    @Test
    void businessNameTroncatoA50Caratteri() {
        DominioEntity dominio = DominioEntity.builder()
                .codDominio("12345678901")
                .ragioneSociale("A".repeat(60))
                .auxDigit(0)
                .stazione(new StazioneEntity())
                .build();

        PaymentNotice notice = mapper.toPaymentNotice(pendenza(dominio, "Via Roma"), null);

        assertThat(notice.getCreditor().getBusinessName()).hasSize(50);
    }

    @Test
    void fullNameTroncatoA70Caratteri() {
        Debitore soggetto = soggettoCon("B".repeat(80), "Via Roma", "10", "00100", "Roma", "RM");
        Pendenza pendenza = pendenzaConSoggetto(dominio(), soggetto);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getDebtor().getFullName()).hasSize(70);
    }

    /** indirizzo (70) + ", " + civico (16) puo' superare 70: il limite va sul risultato finale. */
    @Test
    void addressLine1TroncatoA70CaratteriDopoLaConcatenazione() {
        Debitore soggetto = soggettoCon("Mario Rossi", "C".repeat(70), "1234567890123456", "00100", "Roma",
                "RM");
        Pendenza pendenza = pendenzaConSoggetto(dominio(), soggetto);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getDebtor().getAddressLine1()).hasSize(70);
    }

    /** cap (16) + localita (35) + " (" + provincia (35) + ")" puo' superare 70. */
    @Test
    void addressLine2TroncatoA70CaratteriDopoLaConcatenazione() {
        Debitore soggetto = soggettoCon("Mario Rossi", "Via Roma", "10", "0000000000000000",
                "D".repeat(35), "E".repeat(35));
        Pendenza pendenza = pendenzaConSoggetto(dominio(), soggetto);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getDebtor().getAddressLine2()).hasSize(70);
    }

    @Test
    void isPendenzaMbtFalseSenzaVoci() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");

        assertThat(AvvisoPdfPayloadMapper.isPendenzaMbt(pendenza)).isFalse();
    }

    @Test
    void isPendenzaMbtVeroSoloConTuttiETreICampiValorizzati() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        VocePendenza voceParziale = new VocePendenza();
        voceParziale.setTipoBollo("01");
        voceParziale.setHashDocumento("hash");
        // provinciaResidenza mancante: non basta
        pendenza.getVoci().add(voceParziale);

        assertThat(AvvisoPdfPayloadMapper.isPendenzaMbt(pendenza)).isFalse();

        voceParziale.setProvinciaResidenza("RM");

        assertThat(AvvisoPdfPayloadMapper.isPendenzaMbt(pendenza)).isTrue();
    }

    @Test
    void isAnagraficaDebitoreAssenteFalseSeValorizzata() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");

        assertThat(AvvisoPdfPayloadMapper.isAnagraficaDebitoreAssente(pendenza)).isFalse();
    }

    @Test
    void isAnagraficaDebitoreAssenteVeroSeAnagraficaNulla() {
        Debitore soggetto = soggettoCon(null, "Via Roma", "10", "00100", "Roma", "RM");
        Pendenza pendenza = pendenzaConSoggetto(dominio(), soggetto);

        assertThat(AvvisoPdfPayloadMapper.isAnagraficaDebitoreAssente(pendenza)).isTrue();
    }

    @Test
    void isAnagraficaDebitoreAssenteVeroSeAnagraficaVuota() {
        Debitore soggetto = soggettoCon("   ", "Via Roma", "10", "00100", "Roma", "RM");
        Pendenza pendenza = pendenzaConSoggetto(dominio(), soggetto);

        assertThat(AvvisoPdfPayloadMapper.isAnagraficaDebitoreAssente(pendenza)).isTrue();
    }

    private Pendenza unicaPagabile(DominioEntity dominio, String indirizzo) {
        Pendenza unica = pendenza(dominio, indirizzo);
        unica.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA);
        return unica;
    }

    private List<Pendenza> pianoRateale(DominioEntity dominio, String indirizzo, int numeroRate) {
        List<Pendenza> rate = new ArrayList<>();
        for (int numeroRata = 1; numeroRata <= numeroRate; numeroRata++) {
            Pendenza rata = pendenza(dominio, indirizzo);
            rata.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.PIANO_RATEALE);
            rata.setNumeroRata(numeroRata);
            rate.add(rata);
        }
        return rate;
    }

    @Test
    void sonoUnicaEPianoRatealeVeroInQualunqueOrdine() {
        DominioEntity dominio = dominio();
        List<Pendenza> unica = List.of(unicaPagabile(dominio, "Via Roma"));
        List<Pendenza> piano = pianoRateale(dominio, "Via Roma", 2);

        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(unica, piano))).isTrue();
        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(piano, unica))).isTrue();
    }

    @Test
    void sonoUnicaEPianoRatealeFalsoPerLeAltreCombinazioni() {
        DominioEntity dominio = dominio();
        List<Pendenza> unica = List.of(unicaPagabile(dominio, "Via Roma"));
        List<Pendenza> altraUnica = List.of(unicaPagabile(dominio, "Via Roma"));
        List<Pendenza> pianoDueRate = pianoRateale(dominio, "Via Roma", 2);
        List<Pendenza> altroPiano = pianoRateale(dominio, "Via Roma", 3);
        List<Pendenza> pianoUnaRata = pianoRateale(dominio, "Via Roma", 1);

        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(unica, altraUnica))).isFalse();
        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(pianoDueRate, altroPiano))).isFalse();
        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(unica, pianoUnaRata))).isFalse();
        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(unica, pianoDueRate, altroPiano))).isFalse();
        assertThat(AvvisoPdfPayloadMapper.sonoUnicaEPianoRateale(List.of(unica))).isFalse();
    }

    @Test
    void toPaymentNoticeUnicaERateRifiutaLeCombinazioniNonPrevisteELaListaNulla() {
        DominioEntity dominio = dominio();
        List<List<Pendenza>> dueUniche = List.of(List.of(unicaPagabile(dominio, "Via Roma")),
                List.of(unicaPagabile(dominio, "Via Roma")));

        assertThatThrownBy(() -> mapper.toPaymentNoticeUnicaERate(dueUniche, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> mapper.toPaymentNoticeUnicaERate(null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toPaymentNoticeUnicaERateProduceFullEInstalmentsNelloStessoAvviso() {
        DominioEntity dominio = dominio();
        Pendenza unica = unicaPagabile(dominio, "Via Roma");
        List<Pendenza> rate = pianoRateale(dominio, "Via Roma", 3);

        PaymentNotice notice = mapper.toPaymentNoticeUnicaERate(List.of(rate, List.of(unica)), null);

        assertThat(notice.getFull()).isNotNull();
        assertThat(notice.getInstalments()).hasSize(3);
        assertThat(notice.getReducedPayments()).isEmpty();
        assertThat(notice.getInstalments().get(0).getInstalmentNumber()).isEqualTo(1);
        assertThat(notice.getInstalments().get(2).getInstalmentNumber()).isEqualTo(3);
    }

    @Test
    void toPaymentNoticeUnicaERateIntestazioneEOggettoDallaPosizione() {
        DominioEntity dominio = dominio();
        Pendenza unica = unicaPagabile(dominio, "Via Roma");
        unica.setCausaleVersamento("Causale della rata unica");
        List<Pendenza> rate = pianoRateale(dominio, "Via Milano", 2);

        PaymentNotice notice = mapper.toPaymentNoticeUnicaERate(List.of(List.of(unica), rate), null);

        assertThat(notice.getCreditor().getFiscalCode()).isEqualTo(dominio.getCodDominio());
        assertThat(notice.getTitle()).isEqualTo("Diritti di segreteria");
        assertThat(notice.getDebtor().getAddressLine1()).isEqualTo("Via Roma, 10");
        assertThat(notice.getPostal()).isFalse();
    }

    // --- reduced_payments: SOLUZIONE_UNICA_ENTRO/OLTRE non vanno in 'full' (perdono la soglia) ---

    @Test
    void soluzioneUnicaEntroProduceReducedPaymentsConSogliaInveceDiFull() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        pendenza.getOpzionePagamento().setGiorni(5);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getFull()).isNull();
        assertThat(notice.getReducedPayments()).hasSize(1);
        assertThat(notice.getReducedPayments().get(0).getThresholdType()).isEqualTo(ThresholdType.ENTRO);
        assertThat(notice.getReducedPayments().get(0).getThresholdDays()).isEqualTo(5);
        assertThat(notice.getReducedPayments().get(0).getAmount()).isEqualTo(100.0);
        assertThat(notice.getReducedPayments().get(0).getNoticeNumber()).isEqualTo("001123456789012345");
    }

    @Test
    void soluzioneUnicaOltreProduceReducedPaymentsConSogliaOltre() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE);
        pendenza.getOpzionePagamento().setGiorni(5);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getFull()).isNull();
        assertThat(notice.getReducedPayments()).hasSize(1);
        assertThat(notice.getReducedPayments().get(0).getThresholdType()).isEqualTo(ThresholdType.OLTRE);
        assertThat(notice.getReducedPayments().get(0).getThresholdDays()).isEqualTo(5);
    }

    @Test
    void soluzioneUnicaSenzaSogliaRestaFull() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA);

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getFull()).isNotNull();
        assertThat(notice.getReducedPayments()).isEmpty();
    }

    @Test
    void ibanPostaleSuReducedPaymentQuandoLaPendenzaHaUnBollettino() {
        Pendenza pendenza = pendenza(dominio(), "Via Roma");
        pendenza.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        pendenza.getOpzionePagamento().setGiorni(5);
        primaVoce(pendenza).setIdIbanAccredito(10L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));

        PaymentNotice notice = mapper.toPaymentNotice(pendenza, null);

        assertThat(notice.getPostal()).isTrue();
        assertThat(notice.getReducedPayments().get(0).getIban().getIbanCode())
                .isEqualTo("IT60X0542811101000000123456");
    }

    // --- postal: configurazione mista fra piu' rate/opzioni dello stesso avviso ---

    @Test
    void toPaymentNoticeRatePostaleSoloSeTutteLeRateHannoUnIbanPostale() {
        DominioEntity dominio = dominio();
        Pendenza rata1 = pendenza(dominio, "Via Roma");
        rata1.setNumeroRata(1);
        primaVoce(rata1).setIdIbanAccredito(10L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));
        Pendenza rata2 = pendenza(dominio, "Via Roma");
        rata2.setNumeroRata(2);
        // rata2 senza IBAN postale: configurazione mista

        PaymentNotice notice = mapper.toPaymentNoticeRate(List.of(rata1, rata2), null);

        assertThat(notice.getPostal()).isFalse();
    }

    @Test
    void toPaymentNoticeRatePostaleSeTutteLeRateHannoUnIbanPostale() {
        DominioEntity dominio = dominio();
        Pendenza rata1 = pendenza(dominio, "Via Roma");
        rata1.setNumeroRata(1);
        primaVoce(rata1).setIdIbanAccredito(10L);
        Pendenza rata2 = pendenza(dominio, "Via Roma");
        rata2.setNumeroRata(2);
        primaVoce(rata2).setIdIbanAccredito(11L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));
        when(ibanAccreditoRepository.findById(11L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000777777", true)));

        PaymentNotice notice = mapper.toPaymentNoticeRate(List.of(rata1, rata2), null);

        assertThat(notice.getPostal()).isTrue();
    }

    @Test
    void toPaymentNoticeUnicaERatePostaleSoloSeTuttePendenzeHannoUnIbanPostale() {
        DominioEntity dominio = dominio();
        Pendenza unica = unicaPagabile(dominio, "Via Roma");
        primaVoce(unica).setIdIbanAccredito(10L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));
        List<Pendenza> rate = pianoRateale(dominio, "Via Roma", 2);
        primaVoce(rate.get(0)).setIdIbanAccredito(10L);
        // la seconda rata senza IBAN postale: configurazione mista

        PaymentNotice mista = mapper.toPaymentNoticeUnicaERate(List.of(List.of(unica), rate), null);

        assertThat(mista.getPostal()).isFalse();

        primaVoce(rate.get(1)).setIdIbanAccredito(10L);

        PaymentNotice postale = mapper.toPaymentNoticeUnicaERate(List.of(List.of(unica), rate), null);

        assertThat(postale.getPostal()).isTrue();
    }

    // --- toPaymentNoticeSoglie: coppia ENTRO/OLTRE su una sola pagina, reduced_payments a due elementi ---

    @Test
    void toPaymentNoticeSoglieRifiutaListaVuota() {
        assertThatThrownBy(() -> mapper.toPaymentNoticeSoglie(List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> mapper.toPaymentNoticeSoglie(null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toPaymentNoticeSoglieCombinaEntroEOltreInReducedPaymentsAUnicaPagina() {
        DominioEntity dominio = dominio();
        Pendenza oltre = pendenza(dominio, "Via Roma");
        oltre.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE);
        oltre.getOpzionePagamento().setGiorni(5);
        Pendenza entro = pendenza(dominio, "Via Roma");
        entro.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        entro.getOpzionePagamento().setGiorni(5);

        PaymentNotice notice = mapper.toPaymentNoticeSoglie(List.of(oltre, entro), null);

        assertThat(notice.getFull()).isNull();
        assertThat(notice.getInstalments()).isEmpty();
        assertThat(notice.getReducedPayments()).hasSize(2);
        assertThat(notice.getReducedPayments().get(0).getThresholdType()).isEqualTo(ThresholdType.ENTRO);
        assertThat(notice.getReducedPayments().get(1).getThresholdType()).isEqualTo(ThresholdType.OLTRE);
    }

    @Test
    void toPaymentNoticeSoglieOrdinaPerGiorniCrescenteAncheConTipologieInvertite() {
        DominioEntity dominio = dominio();
        Pendenza entro10 = pendenza(dominio, "Via Roma");
        entro10.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        entro10.getOpzionePagamento().setGiorni(10);
        Pendenza oltre5 = pendenza(dominio, "Via Roma");
        oltre5.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE);
        oltre5.getOpzionePagamento().setGiorni(5);

        PaymentNotice notice = mapper.toPaymentNoticeSoglie(List.of(entro10, oltre5), null);

        assertThat(notice.getReducedPayments().get(0).getThresholdType()).isEqualTo(ThresholdType.OLTRE);
        assertThat(notice.getReducedPayments().get(0).getThresholdDays()).isEqualTo(5);
        assertThat(notice.getReducedPayments().get(1).getThresholdType()).isEqualTo(ThresholdType.ENTRO);
        assertThat(notice.getReducedPayments().get(1).getThresholdDays()).isEqualTo(10);
    }

    @Test
    void sonoTutteSoglieVeroSoloSeOgniOpzioneHaUnaSolaPendenzaSoglia() {
        DominioEntity dominio = dominio();
        Pendenza entro = pendenza(dominio, "Via Roma");
        entro.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        entro.getOpzionePagamento().setGiorni(5);
        Pendenza oltre = pendenza(dominio, "Via Roma");
        oltre.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE);
        oltre.getOpzionePagamento().setGiorni(5);
        Pendenza unicaNonSoglia = pendenza(dominio, "Via Roma");

        assertThat(AvvisoPdfPayloadMapper.sonoTutteSoglie(List.of(List.of(entro), List.of(oltre)))).isTrue();
        assertThat(AvvisoPdfPayloadMapper.sonoTutteSoglie(List.of(List.of(entro), List.of(unicaNonSoglia))))
                .isFalse();

        Pendenza rata2 = pendenza(dominio, "Via Roma");
        rata2.setNumeroRata(2);
        assertThat(AvvisoPdfPayloadMapper.sonoTutteSoglie(List.of(List.of(entro, rata2)))).isFalse();
    }

    // --- CdsViolation: coppia SOLUZIONE_UNICA_RIDOTTO/SCONTATO -> POST /cds_violation ---

    @Test
    void sonoRidottoEScontatoVeroSoloConLaCoppiaCompleta() {
        DominioEntity dominio = dominio();
        Pendenza ridotto = pendenza(dominio, "Via Roma");
        ridotto.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO);
        Pendenza scontato = pendenza(dominio, "Via Roma");
        scontato.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO);
        Pendenza entro = pendenza(dominio, "Via Roma");
        entro.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO);
        entro.getOpzionePagamento().setGiorni(5);

        assertThat(AvvisoPdfPayloadMapper.sonoRidottoEScontato(List.of(List.of(ridotto), List.of(scontato))))
                .isTrue();
        assertThat(AvvisoPdfPayloadMapper.sonoRidottoEScontato(List.of(List.of(ridotto), List.of(entro))))
                .isFalse();
        assertThat(AvvisoPdfPayloadMapper.sonoRidottoEScontato(List.of(List.of(ridotto)))).isFalse();

        Pendenza rata2 = pendenza(dominio, "Via Roma");
        rata2.setOpzionePagamento(scontato.getOpzionePagamento());
        rata2.setNumeroRata(2);
        assertThat(AvvisoPdfPayloadMapper
                .sonoRidottoEScontato(List.of(List.of(ridotto), List.of(scontato, rata2)))).isFalse();
    }

    @Test
    void toCdsViolationMappaRidottoEScontatoSuDiscountedEReduced() {
        DominioEntity dominio = dominio();
        Pendenza ridotto = pendenza(dominio, "Via Roma");
        ridotto.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO);
        ridotto.setImporto(70.0);
        Pendenza scontato = pendenza(dominio, "Via Roma");
        scontato.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO);
        scontato.setImporto(100.0);

        CdsViolation violazione = mapper.toCdsViolation(List.of(List.of(ridotto), List.of(scontato)), null);

        assertThat(violazione.getReducedAmount().getAmount()).isEqualTo(70.0);
        assertThat(violazione.getDiscountedAmount().getAmount()).isEqualTo(100.0);
        assertThat(violazione.getCreditor().getFiscalCode()).isEqualTo(dominio.getCodDominio());
        assertThat(violazione.getCreditor().getPayOnWebsite()).isFalse();
        assertThat(violazione.getTitle()).isEqualTo("Diritti di segreteria");
    }

    @Test
    void toCdsViolationPostaleSoloSeEntrambeLePendenzeHannoUnIbanPostale() {
        DominioEntity dominio = dominio();
        Pendenza ridotto = pendenza(dominio, "Via Roma");
        ridotto.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO);
        primaVoce(ridotto).setIdIbanAccredito(10L);
        when(ibanAccreditoRepository.findById(10L))
                .thenReturn(Optional.of(iban("IT60X0542811101000000123456", true)));
        Pendenza scontato = pendenza(dominio, "Via Roma");
        scontato.getOpzionePagamento().setTipologia(TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO);
        // scontato senza IBAN postale: configurazione mista

        CdsViolation violazione = mapper.toCdsViolation(List.of(List.of(ridotto), List.of(scontato)), null);

        assertThat(violazione.getPostal()).isFalse();
    }

    // --- la personalizzazione vale per ogni tipo di avviso ---

    private static PersonalizzazioneAvviso personalizzazioneCompleta() {
        return personalizzazione(LinguaSecondaria.DE, "Titel", "Testo italiano", "Deutscher Text");
    }

    private static void verificaPersonalizzazioneCompleta(PaymentNotice notice) {
        assertThat(notice.getInformativaImporto()).isEqualTo("Testo italiano");
        assertThat(notice.getSecondLanguage().getBilinguism()).isTrue();
        assertThat(notice.getSecondLanguage().getLanguage()).isEqualTo(Languages.DE);
        assertThat(notice.getSecondLanguage().getTitle()).isEqualTo("Titel");
        assertThat(notice.getSecondLanguage().getInformativaImporto()).isEqualTo("Deutscher Text");
    }

    private Pendenza soglia(DominioEntity dominio, TipologiaOpzionePagamento tipologia) {
        Pendenza pendenza = pendenza(dominio, "Via Roma");
        pendenza.getOpzionePagamento().setTipologia(tipologia);
        pendenza.getOpzionePagamento().setGiorni(5);
        return pendenza;
    }

    @Test
    void personalizzazioneApplicataAllAvvisoDelDocumentoConUnaSolaRata() {
        verificaPersonalizzazioneCompleta(
                mapper.toPaymentNoticeDocumento(pendenza(dominio(), "Via Roma"), personalizzazioneCompleta()));
    }

    @Test
    void personalizzazioneApplicataAllAvvisoARate() {
        DominioEntity dominio = dominio();
        List<Pendenza> rate = List.of(pendenza(dominio, "Via Roma"), pendenza(dominio, "Via Roma"));

        verificaPersonalizzazioneCompleta(mapper.toPaymentNoticeRate(rate, personalizzazioneCompleta()));
    }

    @Test
    void personalizzazioneApplicataAllAvvisoConUnicaERate() {
        DominioEntity dominio = dominio();
        List<List<Pendenza>> opzioni = List.of(List.of(unicaPagabile(dominio, "Via Roma")),
                pianoRateale(dominio, "Via Roma", 2));

        verificaPersonalizzazioneCompleta(mapper.toPaymentNoticeUnicaERate(opzioni, personalizzazioneCompleta()));
    }

    @Test
    void personalizzazioneApplicataAllAvvisoConSoglie() {
        DominioEntity dominio = dominio();
        List<Pendenza> soglie = List.of(soglia(dominio, TipologiaOpzionePagamento.SOLUZIONE_UNICA_ENTRO),
                soglia(dominio, TipologiaOpzionePagamento.SOLUZIONE_UNICA_OLTRE));

        verificaPersonalizzazioneCompleta(mapper.toPaymentNoticeSoglie(soglie, personalizzazioneCompleta()));
    }

    @Test
    void toCdsViolationApplicaLinguaECausaleMaNonLaNotaSullImporto() {
        DominioEntity dominio = dominio();
        List<List<Pendenza>> opzioni = List.of(
                List.of(soglia(dominio, TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO)),
                List.of(soglia(dominio, TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO)));

        CdsViolation violazione = mapper.toCdsViolation(opzioni, personalizzazioneCompleta());

        assertThat(violazione.getSecondLanguage().getLanguage()).isEqualTo(Languages.DE);
        assertThat(violazione.getSecondLanguage().getTitle()).isEqualTo("Titel");
        assertThat(violazione.getSecondLanguage().getInformativaImporto()).isNull();
    }

    @Test
    void toCdsViolationSenzaLinguaSecondariaResaSoloInItaliano() {
        DominioEntity dominio = dominio();
        List<List<Pendenza>> opzioni = List.of(
                List.of(soglia(dominio, TipologiaOpzionePagamento.SOLUZIONE_UNICA_RIDOTTO)),
                List.of(soglia(dominio, TipologiaOpzionePagamento.SOLUZIONE_UNICA_SCONTATO)));

        CdsViolation violazione = mapper.toCdsViolation(opzioni,
                personalizzazione(null, "Titel", "Testo italiano", null));

        assertThat(violazione.getSecondLanguage()).isNull();
    }
}
