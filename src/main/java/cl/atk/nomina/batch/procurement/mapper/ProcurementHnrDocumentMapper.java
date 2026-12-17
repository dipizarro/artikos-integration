package cl.atk.nomina.batch.procurement.mapper;

import cl.atk.nomina.batch.domain.DocumentoContable;
import cl.atk.nomina.batch.domain.Nomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.config.ProcurementMappingProperties;
import cl.atk.nomina.batch.procurement.domain.ProcurementDocumentFamily;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtDetRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtDetRutRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrDocumtRequest;
import cl.atk.nomina.batch.procurement.dto.ProcurementHnrRequest;
import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import cl.atk.nomina.batch.procurement.lookup.ProcurementMappingLookupService;
import cl.atk.nomina.batch.procurement.lookup.ProcurementTaxTypeResolver;
import cl.atk.nomina.batch.procurement.mapper.ProcurementDistributionResolver.ResolvedDistribution;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

@Component
public class ProcurementHnrDocumentMapper {

    private static final String ACTIVE = "V";

    private final ArtikosDocumentFamilyResolver familyResolver;
    private final ArtikosDocumentTypeMapper documentTypeMapper;
    private final ProcurementDocumentGlossMapper glossMapper;
    private final ArtikosCompanyMapper companyMapper;
    private final ProcurementDateMapper dateMapper;
    private final ProcurementDistributionResolver distributionResolver;
    private final ProcurementMappingProperties properties;
    private final ProcurementMappingLookupService lookupService;

    public ProcurementHnrDocumentMapper(
            ArtikosDocumentFamilyResolver familyResolver,
            ArtikosDocumentTypeMapper documentTypeMapper,
            ProcurementDocumentGlossMapper glossMapper,
            ArtikosCompanyMapper companyMapper,
            ProcurementDateMapper dateMapper,
            ProcurementDistributionResolver distributionResolver,
            ProcurementMappingProperties properties,
            ProcurementMappingLookupService lookupService) {
        this.familyResolver = familyResolver;
        this.documentTypeMapper = documentTypeMapper;
        this.glossMapper = glossMapper;
        this.companyMapper = companyMapper;
        this.dateMapper = dateMapper;
        this.distributionResolver = distributionResolver;
        this.properties = properties;
        this.lookupService = lookupService;
    }

    public ProcurementDocumentRequest toHnrDocumentRequest(
            ArtikosProfileType profile, Nomina nomina, DocumentoContable documento) {
        return toHnrDocumentRequest(profile, nomina, documento, this::resolveInstitutionalRate);
    }

    BigDecimal resolveInstitutionalRate() {
        return lookupService.resolveHnrRetentionRate();
    }

    ProcurementDocumentRequest toHnrDocumentRequest(
            ArtikosProfileType profile, Nomina nomina, DocumentoContable documento, Supplier<BigDecimal> institutionalRate) {
        if (familyResolver.resolve(documento) != ProcurementDocumentFamily.HNR) {
            throw new ProcurementMappingException("DocumentoContable must belong to the HNR family");
        }

        String documentType = documentTypeMapper.toProcurementHnrDocumentType(documento.tipoDocumento());
        String lineGloss = glossMapper.toLineGloss(documentType, documento);
        String codEmpres = companyMapper.resolveCodEmpres(profile, nomina);
        Long numRut = supplierRut(documento.rutProveedor());
        Long numDochon = documentNumber(documento.numeroDocumento());
        String fechaEmision = dateMapper.toProcurementDate(documento.fechaEmision());
        String codImpsto = ProcurementTaxTypeResolver.resolveHnr(documento.montoIva());
        BigDecimal pctRetn = "RET".equals(codImpsto) ? institutionalRate.get() : BigDecimal.ZERO;
        List<ResolvedDistribution> distributions = distributionResolver.resolve(codEmpres, documento, codImpsto);

        ProcurementHnrDocumtRequest header = new ProcurementHnrDocumtRequest(
                documentType,
                codEmpres,
                commonValue(distributions, source -> source.lookup().numPeriodo()),
                numRut,
                numDochon,
                properties.getHnr().getCodSistem(),
                commonValue(distributions, source -> source.lookup().codContbl()),
                null, // Header accounting company and period pending confirmation.
                null,
                textOrNull(commonValue(distributions, source -> source.distribucion().codCtaPagoProveedor())),
                null, // Header account type pending confirmation.
                fechaEmision,
                glossMapper.toDocumentGloss(documentType, documento),
                documento.montoTotal(),
                documento.montoIva(),
                documento.montoNeto(),
                ACTIVE,
                dateMapper.toProcurementDate(nomina.cabecera().fechaNomina()),
                dateMapper.toProcurementDate(documento.fechaVencimiento()));

        List<ProcurementHnrDocumtDetRequest> details = new ArrayList<>();
        for (int index = 0; index < distributions.size(); index++) {
            details.add(toDetail(index + 1, codEmpres, fechaEmision, lineGloss, pctRetn, distributions.get(index)));
        }
        return new ProcurementDocumentRequest(
                ProcurementDocumentFamily.HNR.name(), null,
                new ProcurementHnrRequest(
                        header, List.copyOf(details), new ProcurementHnrDocumtDetRutRequest(numRut, numRut, ACTIVE)));
    }

    private ProcurementHnrDocumtDetRequest toDetail(
            int line, String codEmpres, String fechaEmision, String lineGloss, BigDecimal pctRetn,
            ResolvedDistribution source) {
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
                lineGloss,
                source.conciliacion().quantity(),
                distribution.montoTotal(),
                distribution.montoTotal(),
                properties.getValTipCambio(),
                properties.getPctDscnto(),
                distribution.montoTotal(),
                pctRetn,
                distribution.montoIva(),
                ACTIVE);
    }

    private <T> T commonValue(
            List<ResolvedDistribution> distributions, Function<ResolvedDistribution, T> field) {
        T first = field.apply(distributions.get(0));
        return distributions.stream().allMatch(source -> Objects.equals(first, field.apply(source)))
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
