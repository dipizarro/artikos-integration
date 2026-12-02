package cl.atk.nomina.batch.procurement;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cl.atk.nomina.batch.config.ArtikosOutboundProperties;
import cl.atk.nomina.batch.config.ArtikosSourceProperties;
import cl.atk.nomina.batch.procurement.config.ProcurementClientProperties;
import cl.atk.nomina.batch.procurement.config.ProcurementHnrTestGuard;
import cl.atk.nomina.batch.procurement.config.ProcurementIntegrationProperties;
import cl.atk.nomina.batch.procurement.config.ProcurementMappingProperties;
import cl.atk.nomina.batch.procurement.lookup.ProcurementItemLookupResult;
import cl.atk.nomina.batch.procurement.lookup.ProcurementMappingLookupService;
import cl.atk.nomina.batch.procurement.lookup.ProcurementTaxTypeResolver;
import cl.atk.nomina.batch.procurement.mapper.ArtikosCompanyMapper;
import cl.atk.nomina.batch.procurement.mapper.ArtikosDocumentFamilyResolver;
import cl.atk.nomina.batch.procurement.mapper.ArtikosDocumentTypeMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDateMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDistributionResolver;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDocumentMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementHnrDocumentMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementMappingValidator;
import cl.atk.nomina.batch.procurement.mapper.ProcurementUsoIvaMapper;
import cl.atk.nomina.batch.service.NominaXmlParserService;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

public class HnrQaTestSetup {

    public static final String BASE_URL = "https://procurement.test";
    public static final String HNR_SAMPLE = "samples/hnr-synthetic-v2.xml";
    public final ProcurementIntegrationProperties integration = new ProcurementIntegrationProperties();
    public final ProcurementClientProperties client = new ProcurementClientProperties();
    public final ArtikosSourceProperties source = new ArtikosSourceProperties();
    public final ArtikosOutboundProperties outbound = new ArtikosOutboundProperties();
    public final MockEnvironment environment = new MockEnvironment();
    public final HikariDataSource appDataSource = mock(HikariDataSource.class);
    public final HikariDataSource batchDataSource = mock(HikariDataSource.class);
    public final ProcurementMappingLookupService lookup = mock(ProcurementMappingLookupService.class);
    public final ProcurementHnrTestGuard guard = new ProcurementHnrTestGuard(
            integration, client, source, outbound, environment, appDataSource, batchDataSource);

    public void enableHnr() {
        integration.setHnrEnabled(true);
        integration.setHnrQaProcurementBaseUrl(BASE_URL);
        integration.setHnrQaAppJdbcUrl("jdbc:oracle:thin:@asi-qa.test:1521:asiqa");
        integration.setHnrQaBatchJdbcUrl("jdbc:oracle:thin:@batch-qa.test:1521:batchqa");
        when(appDataSource.getJdbcUrl()).thenReturn(integration.getHnrQaAppJdbcUrl());
        when(batchDataSource.getJdbcUrl()).thenReturn(integration.getHnrQaBatchJdbcUrl());
        client.setEnabled(true);
        client.setBaseUrl(BASE_URL);
        source.setMode("local-xml");
        outbound.getConfirm().setEnabled(false);
        outbound.getResult().setEnabled(false);
        environment.setActiveProfiles("local");
    }

    public void stubHnrLookup() {
        when(lookup.resolveItemForDistribution("001", "HO", 6123004000L, "RET")).thenReturn(
                new ProcurementItemLookupResult("ITEM_HNR", "UN", "2", "1", "HO", 2026, "RET", "CLP", 6123004000L));
    }

    public ProcurementDocumentMapper mapper() {
        var properties = new ProcurementMappingProperties();
        var family = new ArtikosDocumentFamilyResolver();
        var company = new ArtikosCompanyMapper();
        var date = new ProcurementDateMapper();
        var distribution = new ProcurementDistributionResolver(properties, new ProcurementTaxTypeResolver(), lookup, family);
        var hnrMapper = new ProcurementHnrDocumentMapper(family, company, date, distribution, properties);
        return new ProcurementDocumentMapper(properties, new ProcurementMappingValidator(), date,
                new ArtikosDocumentTypeMapper(), company, new ProcurementUsoIvaMapper(), distribution, family, guard, hnrMapper);
    }

    public NominaXmlParserService parser() {
        return new NominaXmlParserService(new ClassPathResource(HNR_SAMPLE));
    }

    public String hnrWithExtraDistribution() throws IOException {
        return new ClassPathResource(HNR_SAMPLE).getContentAsString(StandardCharsets.UTF_8)
                .replaceFirst("(?s)(<Distribucion>.*?</Distribucion>)", "$1$1");
    }
}
