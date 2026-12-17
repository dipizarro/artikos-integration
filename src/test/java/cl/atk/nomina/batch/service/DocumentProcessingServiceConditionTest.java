package cl.atk.nomina.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import cl.atk.nomina.batch.batch.processor.NominaDocumentoItemProcessor;
import cl.atk.nomina.batch.domain.ResultadoDocumento;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.HnrQaTestSetup;
import cl.atk.nomina.batch.procurement.lookup.ProcurementMappingLookupService;
import cl.atk.nomina.batch.procurement.service.ProcurementDocumentProcessingService;
import cl.atk.nomina.batch.procurement.service.ProcurementIntegrationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;

class DocumentProcessingServiceConditionTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DocumentProcessingServiceConfig.class);
    private final NominaXmlParserService parser = new NominaXmlParserService(
            new ClassPathResource(HnrQaTestSetup.HNR_SAMPLE));

    @Test
    void loadsSimulatedDocumentProcessingServiceWhenProcurementIntegrationIsDisabled() {
        contextRunner
                .withPropertyValues("procurement.integration.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(DocumentProcessingService.class);
                    assertThat(context.getBean(DocumentProcessingService.class))
                            .isInstanceOf(SimulatedDocumentProcessingService.class);
                    var nomina = parser.parseSampleFile();
                    var resultados = context.getBean(DocumentProcessingService.class)
                            .processDocuments(ArtikosProfileType.VIDA, nomina);
                    assertThat(resultados).extracting(ResultadoDocumento::originalDocumento)
                            .containsExactlyElementsOf(nomina.documentos());
                    verifyNoInteractions(context.getBean(ProcurementIntegrationService.class));
                });
    }

    @Test
    void loadsProcurementDocumentProcessingServiceWhenProcurementIntegrationIsEnabled() {
        contextRunner
                .withPropertyValues("procurement.integration.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(SimulatedDocumentProcessingService.class);
                    assertThat(context).hasSingleBean(ProcurementDocumentProcessingService.class);
                    assertThat(context.getBean(DocumentProcessingService.class))
                            .isInstanceOf(ProcurementDocumentProcessingService.class);
                    var nomina = parser.parseSampleFile();
                    var integration = context.getBean(ProcurementIntegrationService.class);
                    var resultado = new ResultadoDocumento(null, "OK", "Procurement");
                    when(integration.processDocument(eq(ArtikosProfileType.VIDA), same(nomina), any(), any()))
                            .thenReturn(resultado);

                    assertThat(context.getBean(DocumentProcessingService.class)
                            .processDocuments(ArtikosProfileType.VIDA, nomina))
                            .hasSize(nomina.documentos().size()).allMatch(resultado::equals);
                    nomina.documentos().forEach(documento ->
                            verify(integration).processDocument(eq(ArtikosProfileType.VIDA), same(nomina), same(documento), any()));
                });
    }

    @Configuration
    @Import({SimulatedDocumentProcessingService.class, ProcurementDocumentProcessingService.class})
    static class DocumentProcessingServiceConfig {

        @Bean
        NominaDocumentoItemProcessor nominaDocumentoItemProcessor() {
            return new NominaDocumentoItemProcessor();
        }

        @Bean
        ProcurementMappingLookupService procurementMappingLookupService() {
            return mock(ProcurementMappingLookupService.class);
        }

        @Bean
        ProcurementIntegrationService procurementIntegrationService() {
            return mock(ProcurementIntegrationService.class);
        }
    }
}
