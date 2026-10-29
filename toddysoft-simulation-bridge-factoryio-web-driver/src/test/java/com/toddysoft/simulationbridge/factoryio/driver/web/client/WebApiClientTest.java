/*
 * Copyright 2026 Christofer Dutz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.toddysoft.simulationbridge.factoryio.driver.web.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.factoryio.driver.web.config.FactoryIoWebConfiguration;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Mode;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.apache.plc4x.java.spi.config.ConfigurationFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebApiClientTest {

    private final FakeFactoryIo fake = FakeFactoryIo.start();

    @AfterEach
    void stop() {
        fake.close();
    }

    private WebApiClient client(String params) throws Exception {
        FactoryIoWebConfiguration config = new ConfigurationFactory()
            .createConfiguration(FactoryIoWebConfiguration.class, params);
        return WebApiClient.create(URI.create("http://127.0.0.1:" + fake.port()), config);
    }

    @Test
    void parsesTheObservedTagList() throws Exception {
        try (WebApiClient client = client("")) {
            List<WebApiTag> tags = client.tags();
            assertEquals(21, tags.size());
            WebApiTag level = tags.stream().filter(t -> t.name().equals("Level meter")).findFirst().orElseThrow();
            assertEquals(Direction.INPUT, level.direction());
            assertEquals(TagType.FLOAT, level.type());
            assertEquals(0, level.address());
            WebApiTag camera = tags.stream().filter(t -> t.name().equals("FACTORY I/O (Camera Position)"))
                .findFirst().orElseThrow();
            assertEquals(Direction.OUTPUT, camera.direction());
            assertEquals(TagType.INT, camera.type());
            assertEquals(240, camera.address());
            assertEquals(fake.tag("Level meter").id(), level.id());
        }
    }

    @Test
    void unknownTypeIsAnErrorNamingTheField() throws Exception {
        fake.addTag("Odd", 0, "Word", "Input", 0);
        try (WebApiClient client = client("")) {
            WebApiException e = assertThrows(WebApiException.class, client::tags);
            assertEquals(WebApiException.Kind.BAD_RESPONSE, e.kind());
            assertTrue(e.getMessage().contains("type"), e.getMessage());
            assertTrue(e.getMessage().contains("Word"), e.getMessage());
        }
    }

    @Test
    void unknownKindIsAnErrorNamingTheField() throws Exception {
        fake.addTag("Odd", 0, "Bit", "Memory", false);
        try (WebApiClient client = client("")) {
            WebApiException e = assertThrows(WebApiException.class, client::tags);
            assertTrue(e.getMessage().contains("kind"), e.getMessage());
        }
    }

    @Test
    void readsValuesOfTheGivenIds() throws Exception {
        fake.setValue("Level meter", 2.5f);
        String levelId = fake.tag("Level meter").id();
        String stopId = fake.tag("Stop").id();
        try (WebApiClient client = client("")) {
            Map<String, JsonNode> values = client.values(List.of(levelId, stopId));
            assertEquals(2, values.size());
            assertEquals(2.5f, values.get(levelId).floatValue());
            assertTrue(values.get(stopId).booleanValue());
        }
        FakeFactoryIo.Request request = fake.requests().getLast();
        assertEquals("GET", request.method());
        assertEquals("/api/tag/values", request.path());
        assertTrue(request.body().contains(levelId) && request.body().contains(stopId), request.body());
    }

    @Test
    void writesInOneBatchAndSurfacesPerItemErrors() throws Exception {
        String fill = fake.tag("Fill valve").id();
        String start = fake.tag("Start").id();
        try (WebApiClient client = client("")) {
            fake.clearRequests();
            List<WebApiError> errors = client.write(Mode.NORMAL,
                List.of(new WebApiValue(fill, 4.5f), new WebApiValue(start, true)));
            assertEquals(1, errors.size());
            assertEquals(start, errors.getFirst().id());
            assertEquals(406, errors.getFirst().code());
            assertTrue(errors.getFirst().error().contains("input"), errors.getFirst().error());
        }
        assertEquals(1, fake.requests().size());
        assertEquals("PUT", fake.requests().getFirst().method());
        assertEquals(4.5f, fake.value("Fill valve"));
    }

    @Test
    void httpErrorNamesHostAndStatus() throws Exception {
        try (WebApiClient client = client("")) {
            fake.failWith(500);
            WebApiException e = assertThrows(WebApiException.class, client::tags);
            assertEquals(WebApiException.Kind.HTTP_STATUS, e.kind());
            assertTrue(e.getMessage().contains("127.0.0.1"), e.getMessage());
            assertTrue(e.getMessage().contains("500"), e.getMessage());
        }
    }

    @Test
    void invalidJsonIsABadResponse() throws Exception {
        try (WebApiClient client = client("")) {
            fake.malformedJson(true);
            WebApiException e = assertThrows(WebApiException.class, client::tags);
            assertEquals(WebApiException.Kind.BAD_RESPONSE, e.kind());
            assertTrue(e.getMessage().contains("127.0.0.1"), e.getMessage());
        }
    }

    @Test
    void timeoutWithinTheConfiguredTime() throws Exception {
        try (WebApiClient client = client("request-timeout-ms=200")) {
            fake.delay(Duration.ofSeconds(2));
            long start = System.nanoTime();
            WebApiException e = assertThrows(WebApiException.class, client::tags);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertEquals(WebApiException.Kind.TIMEOUT, e.kind());
            assertTrue(elapsedMs < 1500, "took " + elapsedMs + " ms");
            assertTrue(e.getMessage().contains("127.0.0.1"), e.getMessage());
        }
    }

    @Test
    void refusedConnectionIsUnreachable() throws Exception {
        int port = fake.port();
        fake.close();
        FactoryIoWebConfiguration config = new ConfigurationFactory()
            .createConfiguration(FactoryIoWebConfiguration.class, "");
        try (WebApiClient client = WebApiClient.create(URI.create("http://127.0.0.1:" + port), config)) {
            WebApiException e = assertThrows(WebApiException.class, client::tags);
            assertEquals(WebApiException.Kind.UNREACHABLE, e.kind());
            assertTrue(e.getMessage().contains("127.0.0.1:" + port), e.getMessage());
        }
    }
}
