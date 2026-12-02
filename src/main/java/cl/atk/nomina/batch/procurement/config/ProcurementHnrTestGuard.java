package cl.atk.nomina.batch.procurement.config;

import cl.atk.nomina.batch.config.ArtikosOutboundProperties;
import cl.atk.nomina.batch.config.ArtikosSourceProperties;
import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Arrays;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class ProcurementHnrTestGuard {

    private static final Set<String> TEST_PROFILES = Set.of("local", "qa");

    private final ProcurementIntegrationProperties integration;
    private final ProcurementClientProperties client;
    private final ArtikosSourceProperties source;
    private final ArtikosOutboundProperties outbound;
    private final Environment environment;
    private final HikariDataSource appDataSource;
    private final HikariDataSource batchDataSource;

    public ProcurementHnrTestGuard(
            ProcurementIntegrationProperties integration,
            ProcurementClientProperties client,
            ArtikosSourceProperties source,
            ArtikosOutboundProperties outbound,
            Environment environment,
            @Qualifier("appDataSource") HikariDataSource appDataSource,
            @Qualifier("batchDataSource") HikariDataSource batchDataSource) {
        this.integration = integration;
        this.client = client;
        this.source = source;
        this.outbound = outbound;
        this.environment = environment;
        this.appDataSource = appDataSource;
        this.batchDataSource = batchDataSource;
    }

    public void requireEnabled() {
        if (!integration.isHnrEnabled()) {
            throw new ProcurementMappingException("Procurement HNR test routing is disabled");
        }
        String[] profiles = environment.getActiveProfiles();
        if (profiles.length == 0 || !Arrays.stream(profiles).allMatch(TEST_PROFILES::contains)
                || !source.isLocalXmlMode() || outbound.isConfirmEnabled() || outbound.isResultEnabled()) {
            throw new ProcurementMappingException(
                    "Procurement HNR tests require local/qa profiles, local-xml and disabled Artikos outbound calls");
        }
        if (!matches(integration.getHnrQaProcurementBaseUrl(), client.getBaseUrl())
                || !matches(integration.getHnrQaAppJdbcUrl(), appDataSource.getJdbcUrl())
                || !matches(integration.getHnrQaBatchJdbcUrl(), batchDataSource.getJdbcUrl())) {
            throw new ProcurementMappingException(
                    "Procurement HNR tests require explicitly approved QA destinations for Procurement and both Oracle data sources");
        }
    }

    private boolean matches(String approved, String configured) {
        return approved != null && !approved.isBlank() && approved.equals(configured);
    }
}
