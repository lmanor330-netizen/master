package com.fleetpro.gps.device;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tools.jackson.databind.json.JsonMapper;

/**
 * Supported tracker manufacturers and models, and the default device port of every Traccar protocol.
 * Both come from the Traccar server source code (see the resource files); nothing here is guessed.
 */
@Component
public class DeviceCatalog {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Manufacturer(String id, String name, String protocol, String source, List<String> models,
            String configTool) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CatalogFile(String note, List<Manufacturer> manufacturers) {
    }

    private final List<Manufacturer> manufacturers;
    private final Map<String, Integer> defaultPorts;

    public DeviceCatalog() {
        try (InputStream in = new ClassPathResource("gps/device-catalog.json").getInputStream()) {
            CatalogFile file = JsonMapper.builder().build().readValue(in, CatalogFile.class);
            manufacturers = List.copyOf(file.manufacturers());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read gps/device-catalog.json", e);
        }
        Properties ports = new Properties();
        try (InputStream in = new ClassPathResource("gps/traccar-protocol-ports.properties").getInputStream()) {
            ports.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read gps/traccar-protocol-ports.properties", e);
        }
        Map<String, Integer> map = new TreeMap<>();
        ports.forEach((k, v) -> map.put(k.toString(), Integer.parseInt(v.toString().trim())));
        defaultPorts = Collections.unmodifiableMap(map);
    }

    public List<Manufacturer> manufacturers() {
        return manufacturers;
    }

    public Optional<Manufacturer> manufacturerByName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return manufacturers.stream()
                .filter(m -> m.name().equalsIgnoreCase(name.trim()) || m.id().equalsIgnoreCase(name.trim()))
                .findFirst();
    }

    /** Protocol name to Traccar's default port, sorted by name. */
    public Map<String, Integer> defaultPorts() {
        return defaultPorts;
    }

    public boolean isKnownProtocol(String protocol) {
        return protocol != null && defaultPorts.containsKey(protocol);
    }
}
