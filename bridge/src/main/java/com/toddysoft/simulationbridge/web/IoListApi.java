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

package com.toddysoft.simulationbridge.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.config.ConfigService;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.ConnectionConfig;
import com.toddysoft.simulationbridge.model.IoList;
import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.SceneTag;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.scene.oip.IoListException;
import com.toddysoft.simulationbridge.scene.oip.IoListParser;
import com.toddysoft.simulationbridge.scene.oip.IoListWatcher;
import com.toddysoft.simulationbridge.scene.oip.Reimport;
import com.toddysoft.simulationbridge.state.StateStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code /api/io-list}: OIP's exported I/O list, imported from a file on the bridge's machine (its path is
 * kept for re-import and watched for changes) or uploaded from the browser. Importing over an earlier list
 * keeps the mappings and marks what changed ({@link Reimport}).
 */
final class IoListApi {

    /** Larger files are no I/O list. */
    private static final int MAX_BYTES = 10 * 1024 * 1024;

    private final ConfigService config;
    private final StateStore state;
    private final IoListWatcher watcher;

    IoListApi(ConfigService config, StateStore state) {
        this.config = config;
        this.state = state;
        this.watcher = new IoListWatcher(() -> config.current().ioList(), changed -> state.publish("ioList", null,
            summary(config.current())));
    }

    void register(Server server) {
        server.route("POST", "/api/io-list", this::importList);
        server.route("POST", "/api/io-list/reimport", request -> reimport());
        server.route("POST", "/api/io-list/acknowledge", this::acknowledge);
        server.route("DELETE", "/api/io-list/tags/{address}", this::removeTag);
    }

    /** What the UI shows about the I/O list, or {@code null} without one. */
    Map<String, Object> summary(Config c) {
        IoList list = c.ioList();
        if (list == null) {
            return null;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("path", list.path());
        summary.put("importedAt", list.importedAt());
        summary.put("tags", list.tags().size());
        summary.put("rejected", list.rejected());
        summary.put("markers", Reimport.markers(list.tags()));
        summary.put("changedOnDisk", watcher.changedOnDisk());
        summary.put("reimportable", list.path() != null && Path.of(list.path()).isAbsolute());
        return summary;
    }

    private Response importList(Request request) throws Exception {
        requireOip();
        String contentType = request.exchange().getRequestHeaders().getFirst("Content-Type");
        if (contentType != null && contentType.toLowerCase(java.util.Locale.ROOT).startsWith("text/csv")) {
            String name = request.exchange().getRequestHeaders().getFirst("X-File-Name");
            byte[] bytes = request.body();
            if (bytes.length > MAX_BYTES) {
                throw ApiError.badRequest("the file is larger than " + MAX_BYTES / (1024 * 1024) + " MB: not an I/O list");
            }
            return apply(bytes, name == null || name.isBlank() ? "uploaded file" : fileName(name));
        }
        JsonNode body = request.jsonTree();
        String path = ConnectionsApi.text(body, "path");
        if (path == null || path.isBlank()) {
            throw ApiError.badRequest("give the path of the exported I/O list (or upload it as text/csv)");
        }
        Path file = Path.of(path.strip());
        if (!file.isAbsolute()) {
            throw ApiError.badRequest("give the full path of the file on the bridge's machine, not " + path);
        }
        return apply(read(file), file.toString());
    }

    /** The file name of a browser's path, whichever separator its machine uses. */
    private static String fileName(String name) {
        return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1).strip();
    }

    private Response reimport() throws Exception {
        requireOip();
        IoList list = config.current().ioList();
        if (list == null) {
            throw ApiError.notFound("nothing has been imported yet");
        }
        if (list.path() == null || !Path.of(list.path()).isAbsolute()) {
            throw ApiError.conflict("the I/O list was uploaded from the browser; import the file again");
        }
        return apply(read(Path.of(list.path())), list.path());
    }

    private byte[] read(Path file) {
        try {
            if (Files.size(file) > MAX_BYTES) {
                throw ApiError.badRequest(file + " is larger than " + MAX_BYTES / (1024 * 1024) + " MB: not an I/O list");
            }
            return Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            throw ApiError.notFound(file + " does not exist (the tags are unchanged)");
        } catch (IOException e) {
            throw ApiError.badRequest("cannot read " + file + ": " + e.getMessage());
        }
    }

    private Response apply(byte[] bytes, String path) throws Exception {
        IoListParser.Result parsed;
        try {
            parsed = IoListParser.parse(bytes);
        } catch (IoListException e) {
            throw ApiError.badRequest(e.getMessage() + " (the tags are unchanged)");
        }
        Reimport.Outcome[] outcome = new Reimport.Outcome[1];
        Config next = config.change(current -> {
            String sceneId = current.scene().map(ConnectionConfig::id).orElse("");
            outcome[0] = Reimport.merge(current.ioList(), current.mappings(), sceneId, parsed, path, Instant.now());
            return current.withIoList(outcome[0].ioList()).withMappings(outcome[0].mappings());
        }, null, "I/O list imported from " + path + " (" + parsed.tags().size() + " tag(s), " + parsed.rejected().size()
            + " row(s) not imported)");
        watcher.check();
        state.publish("ioList", null, summary(next));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tags", parsed.tags().size());
        body.put("rejected", parsed.rejected());
        body.put("flagged", parsed.flagged());
        body.put("markers", outcome[0].markers());
        return Response.ok(body);
    }

    private Response acknowledge(Request request) throws Exception {
        requireOip();
        List<String> addresses = null;
        byte[] raw = request.body();
        if (raw.length > 0) {
            JsonNode list = request.jsonTree().get("addresses");
            if (list != null && list.isArray()) {
                addresses = new ArrayList<>();
                for (JsonNode a : list) {
                    addresses.add(a.asText());
                }
            }
        }
        List<String> only = addresses;
        if (config.current().ioList() == null) {
            throw ApiError.notFound("nothing has been imported yet");
        }
        Config next = config.change(current -> current.withIoList(Reimport.acknowledge(current.ioList(), only)), null,
            "I/O list changes marked as seen");
        state.publish("ioList", null, summary(next));
        return Response.ok(summary(next));
    }

    private Response removeTag(Request request) throws Exception {
        requireOip();
        String address = request.path("address");
        Config current = config.current();
        SceneTag tag = current.ioList() == null ? null : current.ioList().tag(address).orElse(null);
        if (tag == null) {
            throw ApiError.notFound("no tag " + address + " in the I/O list");
        }
        if (!tag.isRemoved()) {
            throw ApiError.conflict(address + " is still in the I/O list; only tags removed from it can be deleted");
        }
        String sceneId = current.scene().map(ConnectionConfig::id).orElse("");
        List<MappingConfig> affected = current.mappings().stream().filter(m ->
            (m.source().connectionId().equals(sceneId) && m.source().address().equals(address))
                || (m.target().connectionId().equals(sceneId) && m.target().address().equals(address))).toList();
        if (!affected.isEmpty() && !"true".equals(request.query("confirm"))) {
            throw new ApiError(409, "confirm", address + " has " + affected.size() + " mapping(s); repeat with "
                + "?confirm=true to delete them too", Map.of("mappings", affected));
        }
        Config next = config.change(c -> {
            IoList list = c.ioList();
            IoList without = new IoList(list.path(), list.importedAt(), list.fileHash(),
                list.tags().stream().filter(t -> !t.address().equals(address)).toList(), list.rejected());
            return c.withIoList(without).withMappings(c.mappings().stream().filter(m -> !affected.contains(m)).toList());
        }, null, "removed tag " + address + " deleted from the I/O list with " + affected.size() + " mapping(s)");
        state.publish("ioList", null, summary(next));
        return Response.noContent();
    }

    private void requireOip() {
        if (config.current().simulator() != SimulatorType.OIP) {
            throw ApiError.conflict("the I/O list belongs to an Open Industry Project configuration; this one drives "
                + config.current().simulator().displayName());
        }
    }
}
