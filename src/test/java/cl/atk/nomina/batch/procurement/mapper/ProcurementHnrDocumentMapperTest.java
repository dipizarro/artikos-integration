package cl.atk.nomina.batch.procurement.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import cl.atk.nomina.batch.domain.Conciliacion;
import cl.atk.nomina.batch.domain.DistribucionContable;
import cl.atk.nomina.batch.domain.DocumentoContable;
import cl.atk.nomina.batch.domain.Nomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.config.ProcurementMappingProperties;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtDetRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtDetRutRequest;
import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import cl.atk.nomina.batch.procurement.lookup.ProcurementItemLookupResult;
import cl.atk.nomina.batch.procurement.lookup.ProcurementMappingLookupService;
import cl.atk.nomina.batch.procurement.lookup.ProcurementTaxTypeResolver;
import cl.atk.nomina.batch.service.NominaXmlParserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

class ProcurementHnrDocumentMapperTest {

    private static final BigDecimal INSTITUTIONAL_RATE = new BigDecimal("15.25");
    private final ProcurementMappingLookupService lookupService = mock(ProcurementMappingLookupService.class);
    private final ProcurementTaxTypeResolver taxTypeResolver = mock(ProcurementTaxTypeResolver.class);
    private final ProcurementMappingProperties properties = new ProcurementMappingProperties();
    private final ArtikosDocumentFamilyResolver familyResolver = new ArtikosDocumentFamilyResolver();
    private final ProcurementHnrDocumentMapper mapper = new ProcurementHnrDocumentMapper(
            familyResolver, new ArtikosDocumentTypeMapper(), new ProcurementDocumentGlossMapper(),
            new ArtikosCompanyMapper(), new ProcurementDateMapper(),
            new ProcurementDistributionResolver(properties, taxTypeResolver, lookupService, familyResolver),
            properties, lookupService);
    private final Nomina nomina = parse("hnr-synthetic-v2.xml");
    private final ObjectMapper objectMapper = new ObjectMapper();

    @ParameterizedTest
    @CsvSource({"0, 885, 8000, 0", "1, 886, 294985, 44985"})
    void mapsSyntheticXmlWithoutRecalculatingAmounts(int index, String type, long total, long retention) throws IOException {
        var document = nomina.documentos().get(index);
        String tax = retention == 0 ? "EXE" : "RET";
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, tax))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));
        when(lookupService.resolveHnrRetentionRate()).thenReturn(INSTITUTIONAL_RATE);

        var request = map(document);
        var header = request.hnr().hnrDocumt();
        var detail = request.hnr().hnrDocumtDet().get(0);

        assertThat(document.tipoDocumento()).isEqualTo(type);
        assertThat(document.tipoErp()).isEmpty();
        assertThat(request.codTipDocumt()).isEqualTo("HNR");
        assertThat(request.cmp()).isNull();
        assertThat(request.hnr().hnrDocumtDet()).hasSize(1);
        assertThat(header.codTipDocumt()).isEqualTo("BHE");
        assertThat(header.aIndVige()).isEqualTo("V");
        String expectedGloss = "BHE/%d PROVEEDOR SINTETICO %d".formatted(9001 + index, 1 + index);
        assertThat(header.glsDocumt()).isEqualTo(expectedGloss);
        assertThat(header.codTipCuenta()).isNull();
        assertThat(header.codCuenta()).isEqualTo("2154424000");
        assertThat(header.codEmpres()).isEqualTo("001");
        assertThat(header.codSistem()).isEqualTo("HO");
        assertThat(header.numRut()).isEqualTo(10000001L + index);
        assertThat(request.hnr().hnrDocumtDetRut())
                .isEqualTo(new ProcurementHnrDocumtDetRutRequest(header.numRut(), 10000001L + index, "V"));
        assertThat(header.numDochon()).isEqualTo(9001L + index);
        assertThat(header.fecEmidcm()).isEqualTo("2026-11-25");
        assertThat(header.fecComprb()).isEqualTo("2026-11-26");
        assertThat(header.fecVnccta()).isEqualTo("2026-12-25");
        assertThat(header.mtoTotlHnr()).isEqualTo(BigDecimal.valueOf(total));
        assertThat(header.mtoNetoHnr()).isEqualTo(BigDecimal.valueOf(total));
        assertThat(header.mtoRetnHnr()).isEqualTo(BigDecimal.valueOf(retention));
        assertThat(detail.numLinDochon()).isEqualTo(1);
        assertThat(detail.glsLinea()).isEqualTo(expectedGloss);
        assertThat(detail.valTipCambio()).isEqualTo(BigDecimal.ONE);
        assertThat(detail.aIndVige()).isEqualTo("V");
        assertThat(detail.pctDscnto()).isEqualTo(BigDecimal.ZERO);
        assertThat(detail.numCantdd()).isEqualTo(BigDecimal.ZERO);
        assertThat(detail.valUnitMndorg()).isEqualTo(BigDecimal.valueOf(total));
        assertThat(detail.mtoMndorg()).isEqualTo(BigDecimal.valueOf(total));
        assertThat(detail.mtoTotItem()).isEqualTo(BigDecimal.valueOf(total));
        assertThat(document.conciliaciones().get(0).distribuciones().get(0).montoIva()).isEqualTo(BigDecimal.ZERO);
        assertThat(detail.mtoRetnItem()).isEqualTo(header.mtoRetnHnr());
        assertThat(detail.pctRetn()).isEqualTo(retention == 0 ? BigDecimal.ZERO : INSTITUTIONAL_RATE);
        verify(lookupService, times(retention == 0 ? 0 : 1)).resolveHnrRetentionRate();
        verify(lookupService).resolveItemForDistribution("001", "HO", 6123004000L, tax);
        verifyNoMoreInteractions(lookupService);
        verifyNoInteractions(taxTypeResolver);
        checkExample(type, request);
    }

    @Test
    void constructsBothGlossesWithEmptyObservationAndItemDescription() throws IOException {
        var source = new ClassPathResource("samples/hnr-synthetic-v2.xml");
        var xml = source.getContentAsString(StandardCharsets.UTF_8)
                .replace("<ItemDescription>Servicio sintetico</ItemDescription>", "<ItemDescription/>")
                .replace("<Observacion>Fixture sintetico sin datos personales</Observacion>", "<Observacion/>")
                .replace("<Numero_Documento>9001</Numero_Documento>", "<Numero_Documento>37503</Numero_Documento>")
                .replace("<Proveedor>PROVEEDOR SINTETICO 1</Proveedor>", "<Proveedor>PROVEEDOR EJEMPLO</Proveedor>");
        var parsed = new NominaXmlParserService(source).parseFromString(xml);
        var document = parsed.documentos().get(0);
        assertThat(document.observacion()).isEmpty();
        assertThat(document.conciliaciones().get(0).distribuciones().get(0).itemDescription()).isEmpty();
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "EXE"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));

        var request = mapper.toHnrDocumentRequest(ArtikosProfileType.VIDA, parsed, document);

        assertThat(request.hnr().hnrDocumt().glsDocumt()).isEqualTo("BHE/37503 PROVEEDOR EJEMPLO");
        assertThat(request.hnr().hnrDocumtDet()).singleElement()
                .extracting(ProcurementHnrDocumtDetRequest::glsLinea)
                .isEqualTo("BHE/37503 PROVEEDOR EJEMPLO");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "35.1234"})
    void mapsOneDistributionAcrossReconciliationsAndPreservesAmounts(String sourceTotal) {
        var exchangeRate = new BigDecimal("7.1250");
        var discount = new BigDecimal("12.50");
        properties.setValTipCambio(exchangeRate);
        properties.setPctDscnto(discount);
        var total = sourceTotal == null ? null : new BigDecimal(sourceTotal);
        var distribution = distribution("06123004000", "020001", total, new BigDecimal("3.2100"), "02154424000");
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_A", 2026, "1", 6123004000L));
        when(lookupService.resolveHnrRetentionRate()).thenReturn(INSTITUTIONAL_RATE);

        var hnr = map(documentWith(List.of(
                conciliacion(BigDecimal.ONE, List.of()),
                conciliacion(null, List.of(distribution))))).hnr();

        var header = hnr.hnrDocumt();
        assertThat(header.fecComprb()).isEqualTo("2026-11-26");
        assertThat(header.mtoTotlHnr()).isEqualTo(new BigDecimal("17.009"));
        assertThat(header.mtoRetnHnr()).isEqualTo(new BigDecimal("42.100"));
        assertThat(header.mtoNetoHnr()).isNull();
        assertThat(header.numPeriodo()).isEqualTo(2026);
        assertThat(header.codContbl()).isEqualTo("1");
        assertThat(header.codCuenta()).isEqualTo("02154424000");
        assertThat(hnr.hnrDocumtDetRut())
                .isEqualTo(new ProcurementHnrDocumtDetRutRequest(10000003L, 10000003L, "V"));
        assertThat(hnr.hnrDocumtDet()).singleElement().satisfies(line -> {
            assertThat(line.numLinDochon()).isEqualTo(1);
            assertThat(line.glsLinea()).isEqualTo("BHE/9003 PROVEEDOR SINTETICO");
            assertThat(line.valTipCambio()).isEqualTo(exchangeRate);
            assertThat(line.pctDscnto()).isEqualTo(discount);
            assertThat(line.aIndVige()).isEqualTo("V");
            assertThat(line.codCuenta()).isEqualTo("06123004000");
            assertThat(line.codCcosto()).isEqualTo("020001");
            assertThat(line.grlCodItem()).isEqualTo("ITEM_A");
            assertThat(line.grlNumPeriodo()).isEqualTo(2026);
            assertThat(line.numCantdd()).isNull();
            assertThat(line.mtoTotItem()).isEqualTo(total);
            assertThat(line.mtoMndorg()).isEqualTo(total);
            assertThat(line.valUnitMndorg()).isEqualTo(total);
            assertThat(line.mtoRetnItem()).isEqualTo(header.mtoRetnHnr());
            assertThat(line.pctRetn()).isEqualTo(INSTITUTIONAL_RATE);
        });
        verify(lookupService).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        verify(lookupService).resolveHnrRetentionRate();
        verifyNoMoreInteractions(lookupService);
    }

    @ParameterizedTest
    @CsvSource({"0, 0, 0", "2, 0, 0", "2, 1, 2", "1, 3, 3"})
    void rejectsInvalidDistributionCountBeforeAsiLookups(int reconciliations, int distributions, int count) {
        var distribution = distribution("06123004000", "020001", BigDecimal.TEN, BigDecimal.ZERO, null);
        var source = conciliacion(BigDecimal.ZERO, Collections.nCopies(distributions, distribution));
        var document = documentWith(Collections.nCopies(reconciliations, source));

        assertThatThrownBy(() -> map(document))
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessage("HNR document must contain exactly one accounting distribution (found %d)", count);
        verifyNoInteractions(lookupService, taxTypeResolver);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void leavesHeaderAccountNullWhenPaymentAccountIsMissing(String paymentAccount) {
        var distribution = distribution("06123004000", "020001", BigDecimal.TEN, BigDecimal.ZERO, paymentAccount);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));
        when(lookupService.resolveHnrRetentionRate()).thenReturn(INSTITUTIONAL_RATE);

        var hnr = map(documentWith(List.of(conciliacion(BigDecimal.ONE, List.of(distribution))))).hnr();

        assertThat(hnr.hnrDocumt().codCuenta()).isNull();
        assertThat(hnr.hnrDocumtDet()).singleElement()
                .extracting(ProcurementHnrDocumtDetRequest::codCuenta).isEqualTo("06123004000");
    }

    @Test
    void rejectsCmpBeforeLookingUpDistributions() {
        var cmpNomina = parse("ZSVIDA_Nom15960.xml");
        assertThatThrownBy(() -> mapper.toHnrDocumentRequest(
                ArtikosProfileType.VIDA, cmpNomina, cmpNomina.documentos().get(0)))
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessage("DocumentoContable must belong to the HNR family");
        verifyNoInteractions(lookupService);
    }

    private Nomina parse(String sample) {
        return new NominaXmlParserService(new ClassPathResource("samples/" + sample)).parseSampleFile();
    }

    private ProcurementDocumentRequest map(DocumentoContable document) {
        return mapper.toHnrDocumentRequest(ArtikosProfileType.VIDA, nomina, document);
    }

    private ProcurementItemLookupResult item(String code, int period, String ledger, long account) {
        return new ProcurementItemLookupResult(code, "UN", "2", ledger, "HO", period, "RET", "CLP", account);
    }

    private DistribucionContable distribution(
            String account, String costCenter, BigDecimal total, BigDecimal retention, String paymentAccount) {
        return new DistribucionContable(1, "Servicio sintetico", costCenter, null, account, null,
                paymentAccount, null, null, retention, total);
    }

    private Conciliacion conciliacion(BigDecimal qty, List<DistribucionContable> distributions) {
        return new Conciliacion("BH", null, "ADJ", null, null, null, qty, null, null, distributions);
    }

    private DocumentoContable documentWith(List<Conciliacion> conciliaciones) {
        return new DocumentoContable(3, "10000003-6", "PROVEEDOR SINTETICO", null, 9000423L,
                null, "9003", "886", null, "2026-11-25", null, null, null, null,
                null, "CLP", null, null, new BigDecimal("42.100"), null, null,
                new BigDecimal("17.009"), List.of(), conciliaciones);
    }

    private void checkExample(String scenario, ProcurementDocumentRequest request) throws IOException {
        var example = new ClassPathResource("samples/procurement/hnr-" + scenario + ".json");
        try (var input = example.getInputStream()) {
            var actual = objectMapper.readTree(objectMapper.writeValueAsBytes(request));
            assertThat(actual).isEqualTo(objectMapper.readTree(input));
        }
    }
}
