package cl.atk.nomina.batch.procurement.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.ClassPathResource;

class ProcurementHnrDocumentMapperTest {

    private final ProcurementMappingLookupService lookupService = mock(ProcurementMappingLookupService.class);
    private final ProcurementTaxTypeResolver taxTypeResolver = mock(ProcurementTaxTypeResolver.class);
    private final ProcurementMappingProperties properties = new ProcurementMappingProperties();
    private final ArtikosDocumentFamilyResolver familyResolver = new ArtikosDocumentFamilyResolver();
    private final ProcurementHnrDocumentMapper mapper = new ProcurementHnrDocumentMapper(
            familyResolver, new ArtikosDocumentTypeMapper(), new ProcurementDocumentGlossMapper(),
            new ArtikosCompanyMapper(), new ProcurementDateMapper(),
            new ProcurementDistributionResolver(properties, taxTypeResolver, lookupService, familyResolver), properties);
    private final Nomina nomina = parse("hnr-synthetic-v2.xml");
    private final ObjectMapper objectMapper = new ObjectMapper();

    @ParameterizedTest
    @CsvSource({"0, 885, 8000, 0", "1, 886, 294985, 44985"})
    void mapsSyntheticXmlWithoutRecalculatingAmounts(int index, String type, long total, long retention) throws IOException {
        var document = nomina.documentos().get(index);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));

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
        assertThat(detail.mtoRetnItem()).isEqualTo(BigDecimal.ZERO);
        assertThat(detail.pctRetn()).isNull();
        verify(lookupService).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        verifyNoMoreInteractions(lookupService);
        verifyNoInteractions(taxTypeResolver);
        checkExample(type, request);
    }

    @ParameterizedTest
    @CsvSource({"0, 885", "1, 886"})
    void transmitsConfiguredWithholdingPercentageWithoutChangingAnyOtherField(int index, String tipo) throws IOException {
        var source = new ClassPathResource("samples/hnr-synthetic-v2.xml");
        var xml = source.getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("(?s)(<Distribucion>.*?</Distribucion>)", "$1$1");
        var parsed = new NominaXmlParserService(source).parseFromString(xml);
        var document = parsed.documentos().get(index);
        assertThat(document.tipoDocumento()).isEqualTo(tipo);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));

        JsonNode expected = objectMapper.valueToTree(mapper.toHnrDocumentRequest(ArtikosProfileType.VIDA, parsed, document));
        var expectedLines = expected.path("HNR").path("HNR_DOCUMT_DET");
        assertThat(expectedLines).hasSize(2);
        var configuredPercentage = new BigDecimal("12.25");
        for (JsonNode line : expectedLines) {
            assertThat(line.path("PCT_RETN").isNull()).isTrue();
            ((ObjectNode) line).put("PCT_RETN", configuredPercentage);
        }

        new Binder(new MapConfigurationPropertySource(Map.of("procurement.mapping.hnr.pct-retn", "12.25")))
                .bind("procurement.mapping", Bindable.ofInstance(properties));
        var actual = mapper.toHnrDocumentRequest(ArtikosProfileType.VIDA, parsed, document);

        assertThat(actual.hnr().hnrDocumtDet()).extracting(ProcurementHnrDocumtDetRequest::pctRetn)
                .containsExactly(configuredPercentage, configuredPercentage);
        assertThat(objectMapper.<JsonNode>valueToTree(actual)).isEqualTo(expected);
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
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));

        var request = mapper.toHnrDocumentRequest(ArtikosProfileType.VIDA, parsed, document);

        assertThat(request.hnr().hnrDocumt().glsDocumt()).isEqualTo("BHE/37503 PROVEEDOR EJEMPLO");
        assertThat(request.hnr().hnrDocumtDet()).singleElement()
                .extracting(ProcurementHnrDocumtDetRequest::glsLinea)
                .isEqualTo("BHE/37503 PROVEEDOR EJEMPLO");
    }

    @ParameterizedTest
    @CsvSource({"2, 1, 2", "1, 3, 3"})
    void emitsOneLineWithSharedConfigurationForEveryDistribution(int conciliaciones, int distributions, int expectedLines) {
        var configuredRate = new BigDecimal("7.1250");
        var configuredDiscount = new BigDecimal("12.50");
        properties.setValTipCambio(configuredRate);
        properties.setPctDscnto(configuredDiscount);
        var account = distribution("06123004000", "020001", BigDecimal.TEN, BigDecimal.ZERO);
        List<DistribucionContable> items = Collections.nCopies(distributions, account);
        var source = conciliacion(BigDecimal.ZERO, items);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));

        var lines = map(documentWith(Collections.nCopies(conciliaciones, source))).hnr().hnrDocumtDet();

        assertThat(lines).hasSize(expectedLines);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::numLinDochon)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, expectedLines).boxed().toList());
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::valTipCambio).containsOnly(configuredRate);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::pctDscnto).containsOnly(configuredDiscount);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::aIndVige).containsOnly("V");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::mtoTotItem).containsOnly(BigDecimal.TEN);
        verify(lookupService, times(expectedLines))
                .resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        verifyNoMoreInteractions(lookupService);
    }

    @Test
    void preservesOrderAndDistinctSourceAmountsAcrossTwoConciliacionesWithTwoDistributions() throws IOException {
        var first = distribution("06123004000", "020001", new BigDecimal("35.1234"), new BigDecimal("3.2100"), "02154424000");
        var second = distribution("06123005000", "020002", BigDecimal.ZERO, null, "02154424000");
        var third = distribution("06123004000", "020001", null, BigDecimal.ZERO, "02154424000");
        var fourth = distribution("06123006000", "020004", new BigDecimal("11.25"), new BigDecimal("1.50"), "02154424000");
        var firstLookup = item("ITEM_A", 2026, "1", 6123004000L);
        var secondLookup = item("ITEM_B", 2027, "2", 6123005000L);
        var fourthLookup = item("ITEM_D", 2026, "1", 6123006000L);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET")).thenReturn(firstLookup);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123005000L, "RET")).thenReturn(secondLookup);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123006000L, "RET")).thenReturn(fourthLookup);
        var document = documentWith(List.of(
                conciliacion(BigDecimal.ZERO, List.of(first, second)),
                conciliacion(null, List.of(third, fourth))));

        var request = map(document);
        var header = request.hnr().hnrDocumt();
        var lines = request.hnr().hnrDocumtDet();

        assertThat(header.fecComprb()).isEqualTo("2026-11-26");
        assertThat(header.mtoTotlHnr()).isEqualTo(new BigDecimal("17.009"));
        assertThat(header.mtoRetnHnr()).isEqualTo(new BigDecimal("42.100"));
        assertThat(header.mtoNetoHnr()).isNull();
        assertThat(request.hnr().hnrDocumtDetRut())
                .isEqualTo(new ProcurementHnrDocumtDetRutRequest(10000003L, 10000003L, "V"));
        assertThat(header.numPeriodo()).isNull();
        assertThat(header.codContbl()).isNull();
        assertThat(header.codCuenta()).isEqualTo("02154424000");
        assertThat(header.glsDocumt()).isEqualTo("BHE/9003 PROVEEDOR SINTETICO");
        assertThat(header.aIndVige()).isEqualTo("V");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::numLinDochon).containsExactly(1, 2, 3, 4);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::glsLinea)
                .containsOnly("BHE/9003 PROVEEDOR SINTETICO");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::valTipCambio).containsOnly(BigDecimal.ONE);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::pctDscnto).containsOnly(BigDecimal.ZERO);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::aIndVige).containsOnly("V");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::codCuenta)
                .containsExactly("06123004000", "06123005000", "06123004000", "06123006000");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::codCcosto)
                .containsExactly("020001", "020002", "020001", "020004");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::grlCodItem)
                .containsExactly("ITEM_A", "ITEM_B", "ITEM_A", "ITEM_D");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::grlNumPeriodo)
                .containsExactly(2026, 2027, 2026, 2026);
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::codContbl).containsExactly("1", "2", "1", "1");
        assertThat(lines).extracting(ProcurementHnrDocumtDetRequest::numCantdd)
                .containsExactly(BigDecimal.ZERO, BigDecimal.ZERO, null, null);
        var sources = List.of(first, second, third, fourth);
        for (int i = 0; i < sources.size(); i++) {
            var source = sources.get(i);
            var line = lines.get(i);
            assertThat(line.mtoTotItem()).isEqualTo(source.montoTotal());
            assertThat(line.mtoMndorg()).isEqualTo(source.montoTotal());
            assertThat(line.valUnitMndorg()).isEqualTo(source.montoTotal());
            assertThat(line.mtoRetnItem()).isEqualTo(source.montoIva());
            assertThat(line.pctRetn()).isNull();
        }
        var order = inOrder(lookupService);
        order.verify(lookupService).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        order.verify(lookupService).resolveItemForDistribution("001", "HO", 6123005000L, "RET");
        order.verify(lookupService).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        order.verify(lookupService).resolveItemForDistribution("001", "HO", 6123006000L, "RET");
        verifyNoMoreInteractions(lookupService);
        checkExample("multidistribucion", request);
    }

    @ParameterizedTest
    @CsvSource({
            "02154424000, 02154424001",
            "02154424000,",
            "02154424000, ' '",
            "'', ''"
    })
    void leavesHeaderAccountNullWhenPaymentAccountsDifferOrAreMissing(String firstPayment, String secondPayment) {
        var first = distribution("06123004000", "020001", BigDecimal.TEN, BigDecimal.ZERO, firstPayment);
        var second = distribution("06123004000", "020002", BigDecimal.TEN, BigDecimal.ZERO, secondPayment);
        when(lookupService.resolveItemForDistribution("001", "HO", 6123004000L, "RET"))
                .thenReturn(item("ITEM_HNR", 2026, "1", 6123004000L));

        var hnr = map(documentWith(List.of(conciliacion(BigDecimal.ONE, List.of(first, second))))).hnr();

        assertThat(hnr.hnrDocumt().codCuenta()).isNull();
        assertThat(hnr.hnrDocumtDet()).extracting(ProcurementHnrDocumtDetRequest::codCuenta)
                .containsExactly("06123004000", "06123004000");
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

    private DistribucionContable distribution(String account, String costCenter, BigDecimal total, BigDecimal retention) {
        return distribution(account, costCenter, total, retention, null);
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
