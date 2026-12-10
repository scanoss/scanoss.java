// SPDX-License-Identifier: MIT
/*
 * Copyright (c) 2024, SCANOSS
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package com.scanoss;

import com.scanoss.dto.ScanFileDetails;
import com.scanoss.dto.ScanFileResult;
import com.scanoss.dto.enums.StatusType;
import com.scanoss.rest.ApiVersion;
import com.scanoss.settings.Bom;
import com.scanoss.settings.Rule;
import com.scanoss.settings.ScanossSettings;
import com.scanoss.utils.JsonUtils;
import com.scanoss.v3.V3Fixtures;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.jetbrains.annotations.NotNull;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The two places v3 needs a second request to match what v2 reported: a declared component the
 * server's candidate limit left out, and a component version the lookup services do not know.
 */
public class TestScannerV3Fallbacks {
    private MockWebServer server;
    private Path dir;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final Map<String, String> maxComponentsByScan = new ConcurrentHashMap<>();
    private final AtomicReference<String> scannedPath = new AtomicReference<>();
    private volatile boolean versionedLookupsKnown = true;

    /** The fixture without madler/zlib among the candidates, as a capped first pass may return. */
    private static String forkOnly(String path) {
        return V3Fixtures.completed(path).replaceFirst(
                ",\\s*\\{\"url_hash\":\"u-zlib\".*?\"end_line\":210\\}\\]\\}", "");
    }

    private static final String LICENSES_NOT_FOUND = "{\"status\":{\"status\":\"ERROR\",\"message\":\"x\"},"
            + "\"components\":[{\"purl\":\"pkg:github/madler/zlib\",\"requirement\":\"v1.3.1\",\"info_code\":\"VERSION_NOT_FOUND\"}]}";
    private static final String LICENSES_LATEST = "{\"status\":{\"status\":\"SUCCESS\",\"message\":\"ok\"},"
            + "\"components\":[{\"purl\":\"pkg:github/madler/zlib\",\"licenses\":[{\"id\":\"Zlib\"}]}]}";

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @NotNull
            @Override
            public MockResponse dispatch(@NotNull RecordedRequest r) {
                String path = r.getPath() == null ? "" : r.getPath();
                requests.add(r.getMethod() + " " + path);
                if (path.startsWith("/v3/wfp/scan/")) {
                    String id = path.substring("/v3/wfp/scan/".length());
                    boolean all = "all".equals(maxComponentsByScan.get(id));
                    return new MockResponse().setBody(all ? V3Fixtures.completed(scannedPath.get()) : forkOnly(scannedPath.get()));
                }
                if (path.startsWith("/v3/wfp/scan")) {
                    String wfp = r.getBody().readString(StandardCharsets.UTF_8);
                    String first = wfp.substring(0, wfp.indexOf('\n'));
                    scannedPath.set(first.split(",", 3)[2]);
                    maxComponentsByScan.put(r.getHeader("X-Scan-Id"),
                            path.contains("max_components=all") ? "all" : "capped");
                    return new MockResponse().setResponseCode(202).setBody("{}");
                }
                if (path.startsWith("/v3/licenses")) {
                    String body = r.getBody().readString(StandardCharsets.UTF_8);
                    if (!versionedLookupsKnown && body.contains("requirement")) {
                        return new MockResponse().setBody(LICENSES_NOT_FOUND);
                    }
                    return new MockResponse().setBody(versionedLookupsKnown ? V3Fixtures.LICENSES : LICENSES_LATEST);
                }
                if (path.startsWith("/v3/license/evidence")) {
                    return new MockResponse().setBody(V3Fixtures.LICENSE_EVIDENCE);
                }
                if (path.startsWith("/v3/copyright/evidence")) {
                    return new MockResponse().setBody(V3Fixtures.COPYRIGHT_EVIDENCE);
                }
                return new MockResponse().setResponseCode(404);
            }
        });
        server.start();
        dir = Files.createTempDirectory("scanoss-v3fb");
        Files.writeString(dir.resolve("inflate.c"), "int inflate(void) {\n  return 0;\n}\n");
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
        }
    }

    private List<ScanFileResult> scan(Bom bom) {
        Scanner scanner = Scanner.builder().url(server.url("/").toString()).apiKey("k").apiVersion(ApiVersion.V3)
                .settings(ScanossSettings.builder().bom(bom).build()).build();
        return JsonUtils.toScanFileResults(scanner.scanFolder(dir.toString()));
    }

    private ScanFileDetails lead(List<ScanFileResult> results) {
        return results.stream().filter(r -> r.getFilePath().equals(scannedPath.get())).findFirst().orElseThrow()
                .getFileDetails().get(0);
    }

    private static Bom includeZlib() {
        return Bom.builder().include(List.of(Rule.builder().purl("pkg:github/madler/zlib").build())).build();
    }

    @Test
    public void aDeclaredComponentCutOffByTheLimitIsFoundByARescan() {
        ScanFileDetails d = lead(scan(Bom.builder().include(List.of(
                Rule.builder().purl("pkg:github/madler/zlib").path("inflate.c").build())).build()));
        assertEquals("zlib", d.getComponent());
        assertEquals(StatusType.identified, d.getStatus());
        assertEquals(2, requests.stream().filter(p -> p.startsWith("POST /v3/wfp/scan")).count());
        assertTrue(requests.stream().anyMatch(p -> p.startsWith("POST /v3/wfp/scan?max_components=all")));
    }

    @Test
    public void aProjectWideIncludeRuleDoesNotTriggerARescan() {
        ScanFileDetails d = lead(scan(includeZlib()));
        assertEquals("zlib-fork", d.getComponent());
        assertEquals(StatusType.pending, d.getStatus());
        assertEquals(1, requests.stream().filter(p -> p.startsWith("POST /v3/wfp/scan")).count());
    }

    @Test
    public void noIncludeRulesMeansNoRescan() {
        ScanFileDetails d = lead(scan(Bom.builder().build()));
        assertEquals("zlib-fork", d.getComponent());
        assertEquals(StatusType.pending, d.getStatus());
        assertEquals(1, requests.stream().filter(p -> p.startsWith("POST /v3/wfp/scan")).count());
    }

    @Test
    public void anUnknownVersionIsLookedUpWithoutIt() {
        versionedLookupsKnown = false;
        ScanFileDetails d = lead(scan(Bom.builder().include(List.of(
                Rule.builder().purl("pkg:github/madler/zlib").path("inflate.c").build())).build()));
        assertTrue(d.getLicenseDetails().length > 0);
        assertTrue(java.util.Arrays.stream(d.getLicenseDetails())
                .anyMatch(l -> "Zlib".equals(l.getName()) && "component_declared".equals(l.getSource())));
        assertEquals(2, requests.stream().filter(p -> p.equals("POST /v3/licenses")).count());
    }

    @Test
    public void wfpPathReadsTheFileLine() {
        assertEquals("src/a,b.c", Scanner.wfpPath("file=0123456789abcdef,10,src/a,b.c\n4=aaaa\n"));
        assertEquals(null, Scanner.wfpPath("4=aaaa\n"));
    }
}
