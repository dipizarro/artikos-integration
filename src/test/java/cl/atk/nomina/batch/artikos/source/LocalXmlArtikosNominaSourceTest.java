package cl.atk.nomina.batch.artikos.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cl.atk.nomina.batch.batch.reader.ArtikosNominaItemReader;
import cl.atk.nomina.batch.config.ArtikosSourceProperties;
import cl.atk.nomina.batch.domain.Nomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.service.ControlNominaCompanyResolver;
import cl.atk.nomina.batch.service.NominaXmlParserService;
import cl.atk.nomina.batch.shared.exception.NominaXmlParsingException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;

class LocalXmlArtikosNominaSourceTest {

    @TempDir
    private Path directory;

    @Test
    void readsLocalXmlOnce() {
        LocalXmlArtikosNominaSource source = source("classpath:samples/artikos/ZSVIDA_Nom15960.xml");

        Optional<Nomina> first = source.fetchNextNomina(ArtikosProfileType.VIDA);
        Optional<Nomina> second = source.fetchNextNomina(ArtikosProfileType.VIDA);

        assertThat(first).isPresent();
        assertThat(first.get().cabecera().numeroNomina()).isEqualTo(15960L);
        assertThat(second).isEmpty();
    }

    @Test
    void throwsClearErrorWhenLocalXmlDoesNotExist() {
        LocalXmlArtikosNominaSource source = source("classpath:samples/artikos/missing.xml");

        assertThatThrownBy(() -> source.fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class)
                .hasMessageContaining("No existe XML local Artikos");
    }

    @Test
    void readsDirectoryInFileNameOrderAndExhaustsItWithoutChangingFiles() throws IOException {
        String xml = sampleXml();
        Path last = Files.writeString(directory.resolve("z.xml"), xml);
        Path first = Files.writeString(directory.resolve("a.xml"), xml.replace("900042", "900043"));
        Files.writeString(directory.resolve("ignored.txt"), "not xml");
        Files.createDirectory(directory.resolve("folder.xml"));
        var source = source(directoryProperties());

        assertThat(source.fetchNextNomina(ArtikosProfileType.VIDA).orElseThrow().cabecera().numeroNomina())
                .isEqualTo(900043L);
        assertThat(source.fetchNextNomina(ArtikosProfileType.VIDA).orElseThrow().cabecera().numeroNomina())
                .isEqualTo(900042L);
        assertThat(source.fetchNextNomina(ArtikosProfileType.VIDA)).isEmpty();
        assertThat(source.fetchNextNomina(ArtikosProfileType.VIDA)).isEmpty();
        assertThat(Files.readString(first)).isEqualTo(xml.replace("900042", "900043"));
        assertThat(Files.readString(last)).isEqualTo(xml);
    }

    @Test
    void respectsPatternAndReturnsEmptyForAnEmptySelection() throws IOException {
        var properties = directoryProperties();
        assertThat(source(properties).fetchNextNomina(ArtikosProfileType.VIDA)).isEmpty();
        properties.setLocalXmlPattern("selected-*.xml");
        Files.writeString(directory.resolve("other.xml"), "not xml");
        assertThat(source(properties).fetchNextNomina(ArtikosProfileType.VIDA)).isEmpty();
        Files.writeString(directory.resolve("selected-one.xml"), sampleXml());
        assertThat(source(properties).fetchNextNomina(ArtikosProfileType.VIDA)).isPresent();
    }

    @Test
    void readerRespectsMaxNominasWithDirectorySource() throws IOException {
        Files.writeString(directory.resolve("a.xml"), sampleXml());
        Files.writeString(directory.resolve("b.xml"), sampleXml().replace("900042", "900043"));
        var properties = directoryProperties();
        var reader = new ArtikosNominaItemReader(source(properties), properties, "VIDA", 1L, "true");
        assertThat(reader.read().numeroNomina()).isEqualTo(900042L);
        assertThat(reader.read()).isNull();
    }

    @Test
    void rejectsAmbiguousOrMissingSelection() {
        var properties = directoryProperties();
        properties.setLocalXmlPath("classpath:samples/hnr-synthetic-v2.xml");
        assertThatThrownBy(() -> source(properties).fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("exactamente uno");
        properties.setLocalXmlPath("");
        properties.setLocalXmlDirectory("");
        assertThatThrownBy(() -> source(properties).fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("exactamente uno");
    }

    @Test
    void validatesAllSelectedFilesBeforeReturningTheFirst() throws IOException {
        Files.writeString(directory.resolve("a.xml"), sampleXml());
        Files.writeString(directory.resolve("b.xml"), "<broken>");
        assertThatThrownBy(() -> source(directoryProperties()).fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("b.xml");
    }

    @Test
    void rejectsDuplicatedPayrollNumbersBeforeReturningTheFirst() throws IOException {
        Files.writeString(directory.resolve("a.xml"), sampleXml());
        Files.writeString(directory.resolve("b.xml"), sampleXml());
        assertThatThrownBy(() -> source(directoryProperties()).fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("Numero_Nomina duplicado");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "-1"})
    void rejectsMissingOrNonPositivePayrollNumber(String number) throws IOException {
        Files.writeString(directory.resolve("a.xml"), sampleXml()
                .replace("<Numero_Nomina>900042</Numero_Nomina>", "<Numero_Nomina>" + number + "</Numero_Nomina>"));
        assertThatThrownBy(() -> source(directoryProperties()).fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("Numero_Nomina debe ser positivo");
    }

    @ParameterizedTest
    @ValueSource(strings = {"002", "ZSGRALES", "", "unknown"})
    void rejectsIncompatibleOrUnknownDestination(String destination) throws IOException {
        Files.writeString(directory.resolve("a.xml"), sampleXml().replace("<Msg_To>001</Msg_To>",
                "<Msg_To>" + destination + "</Msg_To>"));
        assertThatThrownBy(() -> source(directoryProperties()).fetchNextNomina(ArtikosProfileType.VIDA))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("Msg_To incompatible");
    }

    @ParameterizedTest
    @ValueSource(strings = {"001", "ZSVIDA", "ZSGVIDA"})
    void acceptsVidaRecipientAliases(String destination) throws IOException {
        Files.writeString(directory.resolve("a.xml"), sampleXml().replace("<Msg_To>001</Msg_To>",
                "<Msg_To>" + destination + "</Msg_To>"));
        assertThat(source(directoryProperties()).fetchNextNomina(ArtikosProfileType.VIDA)).isPresent();
    }

    @Test
    void rejectsSingleFileWithIncompatibleProfile() {
        assertThatThrownBy(() -> source("classpath:samples/hnr-synthetic-v2.xml")
                .fetchNextNomina(ArtikosProfileType.GENERALES))
                .isInstanceOf(NominaXmlParsingException.class).hasMessageContaining("Msg_To incompatible");
    }

    private LocalXmlArtikosNominaSource source(String path) {
        ArtikosSourceProperties properties = new ArtikosSourceProperties();
        properties.setMode(ArtikosSourceProperties.MODE_LOCAL_XML);
        properties.setLocalXmlPath(path);
        return source(properties);
    }

    private ArtikosSourceProperties directoryProperties() {
        ArtikosSourceProperties properties = new ArtikosSourceProperties();
        properties.setMode(ArtikosSourceProperties.MODE_LOCAL_XML);
        properties.setLocalXmlDirectory(directory.toUri().toString());
        return properties;
    }

    private String sampleXml() throws IOException {
        return new ClassPathResource("samples/hnr-synthetic-v2.xml").getContentAsString(StandardCharsets.UTF_8);
    }

    private LocalXmlArtikosNominaSource source(ArtikosSourceProperties properties) {
        return new LocalXmlArtikosNominaSource(
                properties,
                new DefaultResourceLoader(),
                new NominaXmlParserService(new ClassPathResource("samples/ZSVIDA_Nom15960.xml")),
                new ControlNominaCompanyResolver());
    }
}
