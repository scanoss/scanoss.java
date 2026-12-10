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
package com.scanoss.rest;

import com.scanoss.api.types.model.ScanEnvelope;
import com.scanoss.exceptions.ScanApiException;
import com.scanoss.v3.V3Fixtures;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.jetbrains.annotations.NotNull;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class TestScanApiV3 {
    private static final String WFP = "file=0000000000000001,10,a.c\n4=aaaaaaaa\n"
            + "file=0000000000000002,10,b.c\n4=bbbbbbbb\n"
            + "file=0000000000000003,10,c.c\n4=cccccccc\n";

    private MockWebServer server;
    private final List<RecordedRequest> uploads = new CopyOnWriteArrayList<>();
    private final Map<String, byte[]> received = new ConcurrentHashMap<>();

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
    }

    private ScanApiV3.ScanApiV3Builder api() {
        return ScanApiV3.builder().baseUrl(server.url("/").toString()).apiKey("test-key")
                .pollInterval(Duration.ofMillis(5)).maxWait(Duration.ofSeconds(10)).retryLimit(0);
    }

    /** Accepts uploads (optionally answering the first one with {@code firstUpload}) and polls. */
    private Dispatcher dispatcher(MockResponse firstUpload, String... states) {
        AtomicInteger uploadsSeen = new AtomicInteger();
        AtomicInteger polls = new AtomicInteger();
        return new Dispatcher() {
            @NotNull
            @Override
            public MockResponse dispatch(@NotNull RecordedRequest r) {
                String path = r.getPath() == null ? "" : r.getPath();
                if ("POST".equals(r.getMethod()) && path.startsWith("/v3/wfp/scan")) {
                    uploads.add(r);
                    if (firstUpload != null && uploadsSeen.getAndIncrement() == 0) {
                        return firstUpload;
                    }
                    received.put(r.getHeader("Content-Range"), r.getBody().readByteArray());
                    return new MockResponse().setResponseCode(202).setBody("{}");
                }
                if ("GET".equals(r.getMethod()) && path.startsWith("/v3/wfp/scan/")) {
                    int i = polls.getAndIncrement();
                    String state = i < states.length ? states[i] : "completed";
                    if ("completed".equals(state)) {
                        return new MockResponse().setBody(V3Fixtures.completed("src/zlib.c"));
                    }
                    return new MockResponse().setBody("{\"scan_id\":\"018f7b2c-9a3e-7d41-8b6a-2c1d4e5f6a7b\",\"status\":\""
                            + state + "\",\"phase\":\"engine\",\"error\":\"boom\"}");
                }
                return new MockResponse().setResponseCode(404);
            }
        };
    }

    @Test
    public void blocksAreCutAtFileRecords() {
        byte[] data = WFP.getBytes(StandardCharsets.UTF_8);
        List<long[]> blocks = ScanApiV3.wfpBlocks(data, 40, 0);
        assertEquals(3, blocks.size());
        for (long[] b : blocks) {
            String s = new String(data, (int) b[0], (int) (b[1] - b[0] + 1), StandardCharsets.UTF_8);
            assertTrue(s, s.startsWith("file="));
        }
        assertEquals(data.length - 1, blocks.get(2)[1]);
        assertEquals(2, ScanApiV3.wfpBlocks(data, 1 << 20, 2).size());
        assertEquals(1, ScanApiV3.wfpBlocks(data, 1 << 20, 0).size());
    }

    @Test
    public void serverFileLimitReadsMaxFilesThenBurstCapacity() {
        assertEquals(50, ScanApiV3.serverFileLimit("{\"max_files\":50,\"burst_capacity\":10}"));
        assertEquals(10, ScanApiV3.serverFileLimit("{\"burst_capacity\":10}"));
        assertEquals(0, ScanApiV3.serverFileLimit("not json"));
    }

    @Test
    public void scanIdIsAUuidV7() {
        String id = ScanApiV3.newScanId();
        assertEquals(36, id.length());
        assertEquals('7', id.charAt(14));
    }

    @Test
    public void scanUploadsEveryBlockWithItsRangeAndPolls() throws Exception {
        server.setDispatcher(dispatcher(null, "uploading", "scanning"));
        ScanEnvelope env = api().chunkBytes(40).maxComponents("5").build().scan(WFP);
        assertEquals(ScanEnvelope.StatusEnum.COMPLETED, env.getStatus());
        assertNotNull(env.getResult());

        assertEquals(3, uploads.size());
        String scanId = uploads.get(0).getHeader("X-Scan-Id");
        int total = WFP.getBytes(StandardCharsets.UTF_8).length;
        StringBuilder joined = new StringBuilder();
        received.entrySet().stream()
                .sorted((a, b) -> Long.compare(start(a.getKey()), start(b.getKey())))
                .forEach(e -> joined.append(new String(e.getValue(), StandardCharsets.UTF_8)));
        assertEquals(WFP, joined.toString());
        for (RecordedRequest r : uploads) {
            assertEquals(scanId, r.getHeader("X-Scan-Id"));
            assertTrue(r.getHeader("Content-Range").endsWith("/" + total));
            assertEquals("test-key", r.getHeader("x-api-key"));
            assertTrue(r.getPath().contains("max_components=5"));
        }
    }

    private static long start(String contentRange) {
        return Long.parseLong(contentRange.substring("bytes ".length(), contentRange.indexOf('-')));
    }

    @Test
    public void a409MeansTheRangeIsAlreadyThere() throws Exception {
        server.setDispatcher(dispatcher(new MockResponse().setResponseCode(409).setBody("{\"error\":\"range accepted\"}")));
        ScanEnvelope env = api().build().scan(WFP);
        assertEquals(ScanEnvelope.StatusEnum.COMPLETED, env.getStatus());
        assertEquals(1, uploads.size());
    }

    @Test
    public void a413WithAFileLimitResplitsTheBlock() throws Exception {
        server.setDispatcher(dispatcher(new MockResponse().setResponseCode(413).setBody("{\"max_files\":1}")));
        api().build().scan(WFP);
        assertEquals(4, uploads.size()); // refused whole block, then three one-file pieces
        assertEquals(3, received.size());
    }

    @Test
    public void aFailedScanReportsItsError() {
        server.setDispatcher(dispatcher(null, "queued", "failed"));
        try {
            api().build().scan(WFP);
            fail("expected a failure");
        } catch (ScanApiException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("failed") && e.getMessage().contains("boom"));
        }
    }

    @Test
    public void anExpiredScanFails() {
        server.setDispatcher(dispatcher(null, "expired"));
        try {
            api().build().scan(WFP);
            fail("expected a failure");
        } catch (ScanApiException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("expired"));
        }
    }

    @Test
    public void baseUrlDefaultsToTheScanossApi() {
        assertEquals("https://api.scanoss.com", ScanApiV3.builder().apiKey("k").build().getBaseUrl());
    }
}
