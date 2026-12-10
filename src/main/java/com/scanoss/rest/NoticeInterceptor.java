// SPDX-License-Identifier: MIT
/*
 * Copyright (c) 2026, SCANOSS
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

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Interceptor;
import okhttp3.Response;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Reads the {@code SCANOSS-Notice} response header the SCANOSS API uses to tell the user something
 * without failing the request (a coming end of support, a degraded service, ...).
 * <p>
 * Every response of the client it is installed on goes through it, v2 and v3 alike. Each distinct
 * notice text is passed once, sanitized (see {@link #sanitize(String)}), to the handler; with no
 * handler it is logged once at WARN. The deprecated {@code X-SCANOSS-Notice} spelling is read
 * when the new one is absent.
 * </p>
 */
@Slf4j
public class NoticeInterceptor implements Interceptor {
    /** Response header carrying the notice. */
    public static final String HEADER = "SCANOSS-Notice";
    /** Deprecated spelling, read only when {@link #HEADER} is absent. */
    public static final String LEGACY_HEADER = "X-SCANOSS-Notice";

    static final int MAX_LINES = 10;
    static final int MAX_CHARS = 1000;
    static final String TRUNCATED = "…";

    private final Consumer<String> handler;
    private final Set<String> seen = ConcurrentHashMap.newKeySet();

    /**
     * Create an interceptor.
     *
     * @param handler receives each distinct sanitized notice once; {@code null} logs it at WARN instead
     */
    public NoticeInterceptor(Consumer<String> handler) {
        this.handler = handler;
    }

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Response response = chain.proceed(chain.request());
        String raw = response.header(HEADER);
        if (raw == null) {
            raw = response.header(LEGACY_HEADER);
        }
        report(raw);
        return response;
    }

    void report(String raw) {
        String text = sanitize(raw);
        if (text.isEmpty() || !seen.add(text)) {
            return;
        }
        if (handler != null) {
            try {
                handler.accept(text);
            } catch (RuntimeException e) {
                log.debug("SCANOSS notice handler failed: {}", e.getMessage());
            }
        } else {
            log.warn("SCANOSS notice: {}", text);
        }
    }

    /**
     * Make server-provided text safe to show: drop control and invisible format characters, turn
     * tabs into spaces, trim each line, drop empty lines, and keep at most {@value #MAX_LINES}
     * lines and {@value #MAX_CHARS} characters, ending with "…" when cut. Same rules as the Go
     * clients, so a notice reads the same everywhere.
     *
     * @param text raw header value (may be {@code null})
     * @return sanitized text, empty when nothing is left
     */
    public static String sanitize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int lines = 0;
        boolean truncated = false;
        for (String line : text.split("\n", -1)) {
            StringBuilder clean = new StringBuilder(line.length());
            line.codePoints().forEach(cp -> {
                if (cp == '\t') {
                    clean.append(' ');
                } else if (!Character.isISOControl(cp) && cp != 0x2028 && cp != 0x2029
                        && Character.getType(cp) != Character.FORMAT) {
                    clean.appendCodePoint(cp);
                }
            });
            String trimmed = clean.toString().trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (lines == MAX_LINES) {
                truncated = true;
                break;
            }
            if (lines > 0) {
                out.append('\n');
            }
            out.append(trimmed);
            lines++;
        }
        String result = out.toString();
        if (result.codePointCount(0, result.length()) > MAX_CHARS) {
            result = result.substring(0, result.offsetByCodePoints(0, MAX_CHARS)).trim();
            truncated = true;
        }
        if (truncated && !result.isEmpty()) {
            result += TRUNCATED;
        }
        return result;
    }
}
