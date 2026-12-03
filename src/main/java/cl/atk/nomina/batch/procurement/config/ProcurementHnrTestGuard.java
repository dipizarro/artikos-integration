package cl.atk.nomina.batch.procurement.config;

import cl.atk.nomina.batch.config.ArtikosOutboundProperties;
import cl.atk.nomina.batch.config.ArtikosSourceProperties;
import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import java.util.Arrays;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class ProcurementHnrTestGuard {

    private static final Set<String> TEST_PROFILES = Set.of("local", "qa");

    private final ArtikosSourceProperties source;
    private final ArtikosOutboundProperties outbound;
    private final Environment environment;

    public ProcurementHnrTestGuard(
            ArtikosSourceProperties source,
            ArtikosOutboundProperties outbound,
            Environment environment) {
        this.source = source;
        this.outbound = outbound;
        this.environment = environment;
    }

    public void requireTestEnvironment() {
        String[] profiles = environment.getActiveProfiles();
        if (profiles.length == 0 || !Arrays.stream(profiles).allMatch(TEST_PROFILES::contains)
                || !source.isLocalXmlMode() || outbound.isConfirmEnabled() || outbound.isResultEnabled()) {
            throw new ProcurementMappingException(
                    "Procurement HNR tests require local/qa profiles, local-xml and disabled Artikos outbound calls");
        }
    }
}
