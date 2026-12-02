package cl.atk.nomina.batch.procurement.mapper;

import cl.atk.nomina.batch.domain.DocumentoContable;
import cl.atk.nomina.batch.domain.Nomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.config.ProcurementMappingProperties;
import cl.atk.nomina.batch.procurement.domain.ProcurementDocumentFamily;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtDetRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrRequest;
import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import cl.atk.nomina.batch.procurement.lookup.ProcurementItemLookupResult;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDistributionResolver.ResolvedDistribution;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.stereotype.Component;

@Component
public class ProcurementHnrDocumentMapper {

    private final ArtikosDocumentFamilyResolver familyResolver;
    private final ArtikosCompanyMapper companyMapper;
    private final ProcurementDateMapper dateMapper;
    private final ProcurementDistributionResolver distributionResolver;
    private final ProcurementMappingProperties properties;

    public ProcurementHnrDocumentMapper(
            ArtikosDocumentFamilyResolver familyResolver,
            ArtikosCompanyMapper companyMapper,
            ProcurementDateMapper dateMapper,
            ProcurementDistributionResolver distributionResolver,
            ProcurementMappingProperties properties) {
        this.familyResolver = familyResolver;
        this.companyMapper = companyMapper;
        this.dateMapper = dateMapper;
        this.distributionResolver = distributionResolver;
        this.properties = properties;
    }

    public ProcurementDocumentRequest toHnrDocumentRequest(
            ArtikosProfileType profile, Nomina nomina, DocumentoContable documento) {
        if (familyResolver.resolve(documento) != ProcurementDocumentFamily.HNR) {
            throw new ProcurementMappingException("DocumentoContable must belong to the HNR family");
        }

        String codEmpres = companyMapper.resolveCodEmpres(profile, nomina);
        Long numRut = supplierRut(documento.rutProveedor());
        Long numDochon = documentNumber(documento.numeroDocumento());
        String fechaEmision = dateMapper.toProcurementDate(documento.fechaEmision());
        List<ResolvedDistribution> distributions = distributionResolver.resolve(codEmpres, documento);

        ProcurementHnrDocumtRequest header = new ProcurementHnrDocumtRequest(
                null, // Internal BH/BHE code pending confirmation.
                codEmpres,
                commonLookupValue(distributions, ProcurementItemLookupResult::numPeriodo),
                numRut,
                numDochon,
                properties.getHnr().getCodSistem(),
                commonLookupValue(distributions, ProcurementItemLookupResult::codContbl),
                null, // Header accounting company, period, account and account type pending confirmation.
                null,
                null,
                null,
                fechaEmision,
                textOrNull(documento.observacion()),
                documento.montoTotal(),
                documento.montoIva(),
                documento.montoNeto(),
                null, // Validity indicator and accounting date pending confirmation.
                null,
                dateMapper.toProcurementDate(documento.fechaVencimiento()));

        List<ProcurementHnrDocumtDetRequest> details = new ArrayList<>();
        for (int index = 0; index < distributions.size(); index++) {
            details.add(toDetail(index + 1, codEmpres, fechaEmision, distributions.get(index)));
        }
        return new ProcurementDocumentRequest(
                ProcurementDocumentFamily.HNR.name(), null,
                new ProcurementHnrRequest(header, List.copyOf(details), null));
    }

    private ProcurementHnrDocumtDetRequest toDetail(
            int line, String codEmpres, String fechaEmision, ResolvedDistribution source) {
        var distribution = source.distribucion();
        var lookup = source.lookup();
        return new ProcurementHnrDocumtDetRequest(
                line,
                codEmpres,
                lookup.numPeriodo(),
                lookup.grlCodItem(),
                lookup.codSistem(),
                null, // Cost center company and period pending confirmation.
                null,
                textOrNull(distribution.codCentroCosto()),
                null, // Line accounting company and period pending confirmation.
                null,
                distribution.codCuentaContable(),
                lookup.codTipCuenta(),
                lookup.codContbl(),
                lookup.codMoneda(),
                lookup.codTipUnid(),
                fechaEmision,
                textOrNull(distribution.itemDescription()),
                source.conciliacion().quantity(),
                distribution.montoTotal(),
                distribution.montoTotal(),
                null, // Exchange rate and discount percentage have no confirmed source.
                null,
                distribution.montoTotal(),
                null, // Withholding percentage is not reported by Artikos.
                distribution.montoIva(),
                null);
    }

    private <T> T commonLookupValue(
            List<ResolvedDistribution> distributions, Function<ProcurementItemLookupResult, T> field) {
        T first = field.apply(distributions.get(0).lookup());
        return distributions.stream().allMatch(source -> Objects.equals(first, field.apply(source.lookup())))
                ? first : null;
    }

    private Long supplierRut(String value) {
        try {
            return RutUtils.extractRutNumber(value);
        } catch (NumberFormatException exception) {
            throw new ProcurementMappingException("Rut proveedor must be numeric for Procurement HNR mapping");
        }
    }

    private Long documentNumber(String value) {
        if (value == null || value.isBlank()) {
            throw new ProcurementMappingException("Numero_Documento is required for Procurement HNR mapping");
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException exception) {
            throw new ProcurementMappingException("Numero_Documento must be numeric for Procurement HNR mapping");
        }
    }

    private String textOrNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
