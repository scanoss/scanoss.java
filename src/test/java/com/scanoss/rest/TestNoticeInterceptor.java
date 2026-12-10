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

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TestNoticeInterceptor {
    private MockWebServer server;

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
    }

    @Test
    public void sanitizeStripsControlAndFormatCharacters() {
        assertEquals("Plan ends soon", NoticeInterceptor.sanitize("  Plan\u0007 ends​ soon \u001B "));
        assertEquals("a b", NoticeInterceptor.sanitize("a\tb"));
        assertEquals("one\ntwo", NoticeInterceptor.sanitize("one \n\n  two  "));
        assertEquals("", NoticeInterceptor.sanitize(null));
    }

    @Test
    public void sanitizeCapsLinesAndLength() {
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 15; i++) {
            many.append("line ").append(i).append('\n');
        }
        String lines = NoticeInterceptor.sanitize(many.toString());
        assertEquals(NoticeInterceptor.MAX_LINES, lines.split("\n").length);
        assertTrue(lines.endsWith("…"));

        String longText = NoticeInterceptor.sanitize("x".repeat(5000));
        assertTrue(longText.codePointCount(0, longText.length()) <= NoticeInterceptor.MAX_CHARS + 1);
        assertTrue(longText.endsWith("…"));
    }

    @Test
    public void handlerGetsEachDistinctNoticeOnce() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        OkHttpClient client = HttpClients.build(null, Duration.ofSeconds(5), null, null, seen::add);
        server.enqueue(new MockResponse().setBody("{}").addHeader("SCANOSS-Notice", "Your trial ends in 3 days"));
        server.enqueue(new MockResponse().setBody("{}").addHeader("SCANOSS-Notice", "Your trial ends in 3 days"));
        server.enqueue(new MockResponse().setBody("{}").addHeader("X-SCANOSS-Notice", "Maintenance at 02:00 UTC"));
        server.enqueue(new MockResponse().setBody("{}"));
        for (int i = 0; i < 4; i++) {
            try (Response r = client.newCall(new Request.Builder().url(server.url("/x")).build()).execute()) {
                assertEquals(200, r.code());
            }
        }
        assertEquals(List.of("Your trial ends in 3 days", "Maintenance at 02:00 UTC"), seen);
    }
}
