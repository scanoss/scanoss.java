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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TestScannerV3 {
    private MockWebServer server;
    private Path dir;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> scannedPath = new AtomicReference<>();

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @NotNull
            @Override
            public MockResponse dispatch(@NotNull RecordedRequest r) {
                String path = r.getPath() == null ? "" : r.getPath();
                paths.add(r.getMethod() + " " + path);
                if (path.startsWith("/v3/wfp/scan/")) {
                    return new MockResponse().setBody(V3Fixtures.completed(scannedPath.get()))
                            .addHeader("SCANOSS-Notice", "Trial ends in 3 days");
                }
                if (path.startsWith("/v3/wfp/scan")) {
                    String wfp = r.getBody().readString(StandardCharsets.UTF_8);
                    String first = wfp.substring(0, wfp.indexOf('\n'));
                    scannedPath.set(first.substring(first.indexOf(',', first.indexOf(',') + 1) + 1));
                    return new MockResponse().setResponseCode(202).setBody("{}");
                }
                if (path.startsWith("/v3/licenses")) {
                    return new MockResponse().setBody(V3Fixtures.LICENSES);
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
        dir = Files.createTempDirectory("scanoss-v3");
        Files.writeString(dir.resolve("zlib.c"), "int inflate(void) {\n  return 0;\n}\n"
                + "int deflate(void) {\n  return 1;\n}\n");
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
        }
    }

    private Scanner.ScannerBuilder scanner(Bom bom, List<String> notices) {
        return Scanner.builder().url(server.url("/scan/direct").toString()).apiKey("test-key").apiVersion(ApiVersion.V3)
                .settings(ScanossSettings.builder().bom(bom).build()).noticeHandler(notices::add);
    }

    @Test
    public void autoPicksV3OnlyWithAKeyOnTheHostedApi() {
        // ApiVersion.resolve directly, so the result does not depend on SCANOSS_API_KEY in the environment.
        assertEquals(ApiVersion.V3, ApiVersion.AUTO.resolve("https://api.scanoss.com/scan/direct", "k"));
        assertEquals(ApiVersion.V3, ApiVersion.AUTO.resolve("https://uat.scanoss.com/", "k"));
        assertEquals(ApiVersion.V3, ApiVersion.AUTO.resolve(null, "k"));
        assertEquals(ApiVersion.V2, ApiVersion.AUTO.resolve("https://api.osskb.org/scan/direct", "k"));
        assertEquals(ApiVersion.V2, ApiVersion.AUTO.resolve("https://scanoss.example.com/scan/direct", "k"));
        assertEquals(ApiVersion.V2, ApiVersion.AUTO.resolve("http://localhost:8080/scan/direct", "k"));
        assertEquals(ApiVersion.V2, ApiVersion.AUTO.resolve("https://notscanoss.com/", "k"));
        assertEquals(ApiVersion.V2, ApiVersion.AUTO.resolve("https://api.scanoss.com/scan/direct", null));
        assertEquals(ApiVersion.V2, ApiVersion.AUTO.resolve(null, " "));
        assertEquals(ApiVersion.V3, ApiVersion.V3.resolve("http://localhost:8080/", null));
        assertEquals(ApiVersion.V3, Scanner.builder().url("https://api.scanoss.com/scan/direct").apiKey("k").build().getApiVersion());
        assertEquals(ApiVersion.V2, Scanner.builder().url("https://api.osskb.org/scan/direct").apiKey("k").build().getApiVersion());
        assertEquals(ApiVersion.V2, Scanner.builder().apiKey("k").apiVersion(ApiVersion.V2).build().getApiVersion());
        assertNull(Scanner.builder().apiKey("k").apiVersion(ApiVersion.V2).build().getScanApiV3());
    }

    @Test
    public void v3BaseUrlDropsTheV2ScanPath() {
        assertEquals("https://api.scanoss.com", Scanner.v3BaseUrl("https://api.scanoss.com/scan/direct/"));
        assertEquals("https://gw.example.com/scanoss", Scanner.v3BaseUrl("https://gw.example.com/scanoss/scan/direct"));
        assertNull(Scanner.v3BaseUrl(null));
    }

    @Test
    public void includeRulesDefaultMaxComponentsToFive() {
        Bom bom = Bom.builder().include(List.of(Rule.builder().purl("pkg:github/madler/zlib").build())).build();
        assertEquals("5", scanner(bom, new CopyOnWriteArrayList<>()).build().getMaxComponents());
        assertNull(scanner(Bom.builder().build(), new CopyOnWriteArrayList<>()).build().getMaxComponents());
        assertEquals("all", scanner(bom, new CopyOnWriteArrayList<>()).maxComponents("all").build().getMaxComponents());
    }

    @Test
    public void folderScanOverV3ComesBackInTheV2Shape() throws Exception {
        Bom bom = Bom.builder().include(List.of(Rule.builder().purl("pkg:github/madler/zlib").build())).build();
        List<String> notices = new CopyOnWriteArrayList<>();
        Scanner scanner = scanner(bom, notices).build();
        assertEquals(ApiVersion.V3, scanner.getApiVersion());

        List<String> raw = scanner.scanFolder(dir.toString());
        List<ScanFileResult> results = JsonUtils.toScanFileResults(raw);

        ScanFileResult zlib = results.stream().filter(r -> r.getFilePath().equals(scannedPath.get())).findFirst().orElseThrow();
        ScanFileDetails d = zlib.getFileDetails().get(0);
        assertEquals(StatusType.identified, d.getStatus());
        assertEquals("zlib", d.getComponent());
        assertEquals("Zlib", d.getLicenseDetails()[0].getName());
        assertEquals("Copyright (C) 1995-2024 Mark Adler", d.getCopyrightDetails()[0].getName());

        assertTrue(paths.toString(), paths.stream().anyMatch(p -> p.startsWith("POST /v3/wfp/scan?max_components=5")));
        assertTrue(paths.stream().anyMatch(p -> p.equals("POST /v3/licenses")));
        assertTrue(paths.stream().noneMatch(p -> p.contains("/scan/direct")));
        assertEquals(List.of("Trial ends in 3 days"), notices);
    }

    @Test
    public void v3WfpIsKeyedByCrc64() throws Exception {
        Scanner scanner = scanner(Bom.builder().build(), new CopyOnWriteArrayList<>()).build();
        String wfp = scanner.wfpFile(dir.resolve("zlib.c").toString());
        String key = wfp.substring("file=".length(), wfp.indexOf(','));
        assertEquals(16, key.length());
        assertTrue(!wfp.contains("fh2="));
    }

    @Test
    public void removeRulesStillApplyAfterV3() throws Exception {
        Bom bom = Bom.builder()
                .include(List.of(Rule.builder().purl("pkg:github/madler/zlib").build()))
                .remove(List.of(com.scanoss.settings.RemoveRule.builder().purl("pkg:github/madler/zlib").build()))
                .build();
        List<ScanFileResult> results = JsonUtils.toScanFileResults(
                scanner(bom, new CopyOnWriteArrayList<>()).build().scanFolder(dir.toString()));
        ScanFileResult zlib = results.stream().filter(r -> r.getFilePath().equals(scannedPath.get())).findFirst().orElseThrow();
        assertTrue(zlib.getFileDetails().stream().noneMatch(x -> "zlib".equals(x.getComponent())));
    }
}
