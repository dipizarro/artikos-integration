package cl.atk.nomina.batch.procurement.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import cl.atk.nomina.batch.domain.artikos.ArtikosOperationConfig;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.HnrQaTestSetup;
import cl.atk.nomina.batch.procurement.config.ProcurementClientProperties;
import cl.atk.nomina.batch.procurement.mapper.ProcurementResultMapper;
import cl.atk.nomina.batch.procurement.service.ProcurementDocumentProcessingService;
import cl.atk.nomina.batch.procurement.service.ProcurementDuplicateDetector;
import cl.atk.nomina.batch.procurement.service.ProcurementIntegrationService;
import cl.atk.nomina.batch.service.ControlNominaCompanyResolver;
import cl.atk.nomina.batch.service.NominaProcessingService;
import cl.atk.nomina.batch.service.NominaResultXmlService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ProcurementHnrIntegrationTest {

    private static final String BASE_URL = "https://procurement.test";
    private static final String ENDPOINT = BASE_URL + "/api/v1/document";
    private final HnrQaTestSetup setup = new HnrQaTestSetup();
    private final ObjectMapper json = new ObjectMapper();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @BeforeEach
    void configureQa() {
        setup.configureLocalReplay();
        setup.stubHnrLookup();
    }

    @Test
    void postsAllLinesAndBuildsNomfactresWithOriginalDataAndStatuses() throws Exception {
        var nomina = setup.parser().parseFromString(setup.hnrWithExtraDistribution());
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST)).andExpect(request -> {
            var root = json.readTree(((MockClientHttpRequest) request).getBodyAsBytes());
            var hnr = root.path("HNR");
            var header = hnr.path("HNR_DOCUMT");
            var lines = hnr.path("HNR_DOCUMT_DET");
            assertThat(root.path("COD_TIP_DOCUMT").asText()).isEqualTo("HNR");
            assertThat(root.path("CMP").isNull()).isTrue();
            assertSupplierAnalysis(hnr, 10000001L);
            assertThat(header.path("COD_TIP_DOCUMT").asText()).isEqualTo("BHE");
            assertThat(header.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(header.path("GLS_DOCUMT").asText()).isEqualTo("BHE/9001 PROVEEDOR SINTETICO 1");
            assertThat(header.path("NUM_DOCHON").asInt()).isEqualTo(9001);
            assertThat(header.path("FEC_COMPRB").isNull()).isTrue();
            assertThat(header.path("MTO_TOTL_HNR").asInt()).isEqualTo(8000);
            assertThat(lines).hasSize(2);
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                assertThat(line.path("NUM_LIN_DOCHON").asInt()).isEqualTo(i + 1);
                assertThat(line.path("GLS_LINEA").asText()).isEqualTo("BHE/9001 PROVEEDOR SINTETICO 1");
                assertThat(line.path("NUM_CANTDD").isIntegralNumber()).isTrue();
                assertThat(line.path("NUM_CANTDD").asInt()).isZero();
                assertThat(line.path("MTO_TOT_ITEM").asInt()).isEqualTo(8000);
                assertThat(line.path("VAL_UNIT_MNDORG").asInt()).isEqualTo(8000);
                assertThat(line.path("VAL_TIP_CAMBIO").isNumber()).isTrue();
                assertThat(line.path("VAL_TIP_CAMBIO").asInt()).isEqualTo(1);
                assertThat(line.path("A_IND_VIGE").asText()).isEqualTo("V");
                assertThat(line.path("PCT_DSCNTO").isNumber()).isTrue();
                assertThat(line.path("PCT_DSCNTO").decimalValue()).isEqualByComparingTo("0");
                assertThat(line.path("PCT_RETN").isNull()).isTrue();
            }
        }).andRespond(withSuccess("{\"statusCode\":0,\"message\":\"OK\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ENDPOINT)).andExpect(request -> {
            var hnr = json.readTree(((MockClientHttpRequest) request).getBodyAsBytes()).path("HNR");
            var header = hnr.path("HNR_DOCUMT");
            var line = hnr.path("HNR_DOCUMT_DET").get(0);
            assertSupplierAnalysis(hnr, 10000002L);
            assertThat(header.path("NUM_DOCHON").asInt()).isEqualTo(9002);
            assertThat(header.path("COD_TIP_DOCUMT").asText()).isEqualTo("BHE");
            assertThat(header.path("GLS_DOCUMT").asText()).isEqualTo("BHE/9002 PROVEEDOR SINTETICO 2");
            assertThat(header.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(line.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(line.path("PCT_DSCNTO").isNumber()).isTrue();
            assertThat(line.path("PCT_DSCNTO").decimalValue()).isEqualByComparingTo("0");
            assertThat(line.path("GLS_LINEA").asText()).isEqualTo("BHE/9002 PROVEEDOR SINTETICO 2");
            assertThat(header.path("MTO_RETN_HNR").asInt()).isEqualTo(44985);
            assertThat(header.path("MTO_NETO_HNR").asInt()).isEqualTo(294985);
            assertThat(line.path("MTO_RETN_ITEM").isIntegralNumber()).isTrue();
            assertThat(line.path("MTO_RETN_ITEM").asInt()).isZero();
        }).andRespond(withSuccess("{\"statusCode\":42,\"error\":\"Campo pendiente\"}", MediaType.APPLICATION_JSON));
        var flow = new NominaProcessingService(documentProcessing(), null,
                new NominaResultXmlService(), new ControlNominaCompanyResolver());
        var config = new ArtikosOperationConfig();
        config.setMsgCode("NOMFACTRES");

        var result = flow.process(1L, 900042L, ArtikosProfileType.VIDA, nomina, config);

        assertThat(result.totalDistribuciones()).isEqualTo(3);
        assertThat(result.totalOk()).isEqualTo(1);
        assertThat(result.totalNok()).isEqualTo(1);
        assertThat(result.documentos().get(1).message()).contains("Campo pendiente");
        assertThat(result.nomfactresXml())
                .contains("<CantidadOK>1</CantidadOK>", "<CantidadNOK>1</CantidadNOK>", "<CantidadInformados>2</CantidadInformados>")
                .contains("<DocFolio>9000421</DocFolio><DocRutProveedor>10000001-K</DocRutProveedor>"
                        + "<DocTipoDoc>885</DocTipoDoc><Monto>8000</Monto><DocEstado>OK</DocEstado>")
                .contains("<DocFolio>9000422</DocFolio><DocRutProveedor>10000002-8</DocRutProveedor>"
                        + "<DocTipoDoc>886</DocTipoDoc><Monto>294985</Monto><DocEstado>NOK</DocEstado>");
        verify(setup.lookup, times(3)).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        server.verify();
    }

    @Test
    void keepsIdempotentDuplicateAndTechnicalErrorPolicy() {
        server.expect(requestTo(ENDPOINT)).andRespond(withSuccess(
                "{\"statusCode\":-20,\"error\":\"El documento ya existe\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ENDPOINT)).andRespond(withServerError());

        var result = documentProcessing().processDocuments(ArtikosProfileType.VIDA, setup.parser().parseSampleFile());

        assertThat(result.get(0).status()).isEqualTo("OK");
        assertThat(result.get(0).message()).isEqualTo(ProcurementResultMapper.IDEMPOTENT_OK_MESSAGE);
        assertThat(result.get(1).status()).isEqualTo("NOK");
        assertThat(result.get(1).message()).startsWith("PROCUREMENT_TECHNICAL_ERROR").contains("httpStatus=500");
        server.verify();
    }

    private void assertSupplierAnalysis(JsonNode hnr, long expectedRut) {
        var analysis = hnr.path("HNR_DOCUMT_DET_RUT");
        assertThat(analysis.isObject()).isTrue();
        assertThat(analysis.path("HNR_NUM_RUT").isIntegralNumber()).isTrue();
        assertThat(analysis.path("HNR_NUM_RUT")).isEqualTo(hnr.path("HNR_DOCUMT").path("NUM_RUT"));
        assertThat(analysis.path("NUM_RUT").isIntegralNumber()).isTrue();
        assertThat(analysis.path("NUM_RUT").longValue()).isEqualTo(expectedRut);
        assertThat(analysis.path("A_IND_VIGE").asText()).isEqualTo("V");
    }

    private ProcurementDocumentProcessingService documentProcessing() {
        var properties = new ProcurementClientProperties();
        properties.setEnabled(true);
        properties.setBaseUrl(BASE_URL);
        var client = new ProcurementClient(properties, json, builder.build());
        return new ProcurementDocumentProcessingService(new ProcurementIntegrationService(
                setup.mapper(), client, new ProcurementResultMapper(new ProcurementDuplicateDetector())));
    }
}
