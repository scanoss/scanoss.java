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

/**
 * Which scan protocol a {@link com.scanoss.Scanner} speaks.
 */
public enum ApiVersion {
    /**
     * Pick from the URL and key: the free OSSKB ({@code api.osskb.org}) has no v3, so it gets
     * {@link #V2}; any other server with an API key gets {@link #V3}; no key gets {@link #V2}.
     */
    AUTO,
    /** {@code POST /scan/direct}: the engine resolves identify/ignore context and returns licenses. */
    V2,
    /** {@code POST /v3/wfp/scan} plus license and copyright lookups; BOM rules applied client-side. */
    V3;

    /** Host of the free OSS knowledge base, which serves v2 only. */
    public static final String OSSKB_HOST = "api.osskb.org";

    /**
     * Resolve {@link #AUTO} for a URL and key; other values are returned as they are.
     *
     * @param url    configured API URL (may be {@code null})
     * @param apiKey configured API key (may be {@code null})
     * @return {@link #V2} or {@link #V3}
     */
    public ApiVersion resolve(String url, String apiKey) {
        if (this != AUTO) {
            return this;
        }
        if (url != null && url.contains(OSSKB_HOST)) {
            return V2;
        }
        return apiKey != null && !apiKey.isBlank() ? V3 : V2;
    }
}
