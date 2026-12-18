package cl.atk.nomina.batch.artikos.source;

import cl.atk.nomina.batch.config.ArtikosSourceProperties;
import cl.atk.nomina.batch.domain.Nomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.service.ControlNominaCompanyResolver;
import cl.atk.nomina.batch.service.NominaXmlParserService;
import cl.atk.nomina.batch.shared.exception.NominaXmlParsingException;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@StepScope
@ConditionalOnProperty(name = "artikos.source.mode", havingValue = "local-xml")
public class LocalXmlArtikosNominaSource implements ArtikosNominaSource {

    private static final Logger LOGGER = LoggerFactory.getLogger(LocalXmlArtikosNominaSource.class);

    private final ArtikosSourceProperties sourceProperties;
    private final ResourceLoader resourceLoader;
    private final NominaXmlParserService parserService;
    private final ControlNominaCompanyResolver companyResolver;
    private Iterator<Nomina> pending;

    public LocalXmlArtikosNominaSource(
            ArtikosSourceProperties sourceProperties,
            ResourceLoader resourceLoader,
            NominaXmlParserService parserService,
            ControlNominaCompanyResolver companyResolver) {
        this.sourceProperties = sourceProperties;
        this.resourceLoader = resourceLoader;
        this.parserService = parserService;
        this.companyResolver = companyResolver;
    }

    @Override
    public Optional<Nomina> fetchNextNomina(ArtikosProfileType profile) {
        if (pending == null) {
            pending = prepareReplay(profile).iterator();
        }
        if (!pending.hasNext()) {
            LOGGER.info("Local XML Artikos source exhausted profile={}", profile);
            return Optional.empty();
        }
        Nomina nomina = pending.next();
        LOGGER.info("Local XML Artikos nomina loaded profile={} numeroNomina={} documentos={}",
                profile, nomina.cabecera().numeroNomina(), nomina.documentos().size());
        return Optional.of(nomina);
    }

    private List<Nomina> prepareReplay(ArtikosProfileType profile) {
        List<Nomina> nominas = new ArrayList<>();
        Set<Long> seenNumbers = new HashSet<>();
        for (Resource resource : selectedResources()) {
            Nomina nomina;
            try {
                nomina = parserService.parse(resource);
            } catch (NominaXmlParsingException exception) {
                throw new NominaXmlParsingException(
                        "No fue posible parsear XML local Artikos: " + resource.getDescription(), exception);
            }
            Long numeroNomina = nomina.cabecera().numeroNomina();
            if (numeroNomina == null || numeroNomina <= 0) {
                throw new NominaXmlParsingException(
                        "Numero_Nomina debe ser positivo en XML local: " + resource.getDescription());
            }
            String destination = companyResolver.resolveFromArtikosCompanyValue(nomina.cabecera().msgTo());
            if (!companyResolver.resolveCodEmpres(profile).equals(destination)) {
                throw new NominaXmlParsingException(
                        "Msg_To incompatible con perfil " + profile + " en XML local: " + resource.getDescription());
            }
            if (!seenNumbers.add(numeroNomina)) {
                throw new NominaXmlParsingException(
                        "Numero_Nomina duplicado en replay local: " + numeroNomina + " (" + resource.getDescription() + ")");
            }
            nominas.add(nomina);
        }
        LOGGER.info("Local XML Artikos replay validated profile={} archivos={}", profile, nominas.size());
        return nominas;
    }

    private List<Resource> selectedResources() {
        String localXmlPath = sourceProperties.getLocalXmlPath();
        String directory = sourceProperties.getLocalXmlDirectory();
        boolean hasFile = StringUtils.hasText(localXmlPath);
        boolean hasDirectory = StringUtils.hasText(directory);
        if (hasFile == hasDirectory) {
            throw new NominaXmlParsingException(
                    "En modo local-xml se debe configurar exactamente uno de local-xml-path o local-xml-directory");
        }
        if (hasFile) {
            Resource resource = resourceLoader.getResource(localXmlPath);
            if (!resource.exists()) {
                throw new NominaXmlParsingException("No existe XML local Artikos: " + localXmlPath);
            }
            return List.of(resource);
        }
        return directoryResources(directory);
    }

    private List<Resource> directoryResources(String directory) {
        String pattern = sourceProperties.getLocalXmlPattern();
        if (!StringUtils.hasText(pattern)) {
            throw new NominaXmlParsingException("artikos.source.local-xml-pattern no puede estar vacio");
        }
        List<Path> paths = new ArrayList<>();
        try {
            Path root = resourceLoader.getResource(directory).getFile().toPath();
            try (var entries = Files.newDirectoryStream(root, pattern)) {
                for (Path path : entries) {
                    if (Files.isRegularFile(path)) {
                        paths.add(path);
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException | IllegalArgumentException exception) {
            throw new NominaXmlParsingException(
                    "No fue posible listar directorio XML local Artikos: " + directory + " pattern=" + pattern, exception);
        }
        paths.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return paths.stream().<Resource>map(FileSystemResource::new).toList();
    }
}
