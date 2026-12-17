package cl.atk.nomina.batch.procurement;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cl.atk.nomina.batch.config.ArtikosOutboundProperties;
import cl.atk.nomina.batch.config.ArtikosSourceProperties;
import cl.atk.nomina.batch.procurement.config.ProcurementHnrTestGuard;
import cl.atk.nomina.batch.procurement.config.ProcurementMappingProperties;
import cl.atk.nomina.batch.procurement.lookup.ProcurementItemLookupResult;
import cl.atk.nomina.batch.procurement.lookup.ProcurementMappingLookupService;
import cl.atk.nomina.batch.procurement.lookup.ProcurementTaxTypeResolver;
import cl.atk.nomina.batch.procurement.mapper.ArtikosCompanyMapper;
import cl.atk.nomina.batch.procurement.mapper.ArtikosDocumentFamilyResolver;
import cl.atk.nomina.batch.procurement.mapper.ArtikosDocumentTypeMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDateMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDistributionResolver;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDocumentGlossMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDocumentMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementHnrDocumentMapper;
import cl.atk.nomina.batch.procurement.mapper.ProcurementMappingValidator;
import cl.atk.nomina.batch.procurement.mapper.ProcurementUsoIvaMapper;
import cl.atk.nomina.batch.service.NominaXmlParserService;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

public class HnrQaTestSetup {

    public static final String HNR_SAMPLE = "samples/hnr-synthetic-v2.xml";
    public final ArtikosSourceProperties source = new ArtikosSourceProperties();
    public final ArtikosOutboundProperties outbound = new ArtikosOutboundProperties();
    public final MockEnvironment environment = new MockEnvironment();
    public final ProcurementMappingLookupService lookup = mock(ProcurementMappingLookupService.class);
    public final ProcurementHnrTestGuard guard = new ProcurementHnrTestGuard(source, outbound, environment);

    public void configureLocalReplay() {
        source.setMode("local-xml");
        outbound.getConfirm().setEnabled(false);
        outbound.getResult().setEnabled(false);
        environment.setActiveProfiles("local");
    }

    public void stubHnrLookup() {
        when(lookup.resolveHnrRetentionRate()).thenReturn(new BigDecimal("15.25"));
        when(lookup.resolveItemForDistribution("001", "HO", 6123004000L, "EXE")).thenReturn(
                new ProcurementItemLookupResult("ITEM_HNR_EXE", "UN", "2", "1", "HO", 2026, "EXE", "CLP", 6123004000L));
        when(lookup.resolveItemForDistribution("001", "HO", 6123004000L, "RET")).thenReturn(
                new ProcurementItemLookupResult("ITEM_HNR", "UN", "2", "1", "HO", 2026, "RET", "CLP", 6123004000L));
    }

    public ProcurementDocumentMapper mapper() {
        var properties = new ProcurementMappingProperties();
        var family = new ArtikosDocumentFamilyResolver();
        var company = new ArtikosCompanyMapper();
        var date = new ProcurementDateMapper();
        var distribution = new ProcurementDistributionResolver(properties, new ProcurementTaxTypeResolver(), lookup, family);
        var typeMapper = new ArtikosDocumentTypeMapper();
        var glossMapper = new ProcurementDocumentGlossMapper();
        var hnrMapper = new ProcurementHnrDocumentMapper(
                family, typeMapper, glossMapper, company, date, distribution, properties, lookup);
        return new ProcurementDocumentMapper(properties, new ProcurementMappingValidator(), date,
                typeMapper, glossMapper, company, new ProcurementUsoIvaMapper(), distribution, family, guard, hnrMapper);
    }

    public NominaXmlParserService parser() {
        return new NominaXmlParserService(new ClassPathResource(HNR_SAMPLE));
    }

    public String hnrWithExtraDistribution() throws IOException {
        return new ClassPathResource(HNR_SAMPLE).getContentAsString(StandardCharsets.UTF_8)
                .replaceFirst("(?s)(<Distribucion>.*?</Distribucion>)", "$1$1");
    }
}
