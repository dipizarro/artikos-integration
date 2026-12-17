package cl.atk.nomina.batch.procurement.lookup;

import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import java.math.BigDecimal;
import java.util.function.Supplier;

/** Lazy rate lookup for a single payroll, including the outcome of a failed lookup. */
public final class HnrRetentionRate implements Supplier<BigDecimal> {

    private final ProcurementMappingLookupService lookupService;
    private BigDecimal rate;
    private ProcurementMappingException failure;

    public HnrRetentionRate(ProcurementMappingLookupService lookupService) {
        this.lookupService = lookupService;
    }

    @Override
    public BigDecimal get() {
        if (failure != null) {
            throw failure;
        }
        if (rate == null) {
            try {
                rate = lookupService.resolveHnrRetentionRate();
            } catch (ProcurementMappingException exception) {
                failure = exception;
                throw exception;
            }
        }
        return rate;
    }
}
