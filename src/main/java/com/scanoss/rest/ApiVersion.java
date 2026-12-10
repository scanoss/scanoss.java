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
     * Pick from the URL and key: {@link #V3} only with an API key against the hosted SCANOSS API (no URL,
     * i.e. the default, or a {@code *.scanoss.com} host); everything else gets {@link #V2}: the free OSSKB
     * ({@code api.osskb.org}) has no v3, and a self-hosted or custom server may not have it either, so it
     * keeps the protocol it had before v3 existed unless {@link #V3} is asked for explicitly.
     */
    AUTO,
    /** {@code POST /scan/direct}: the engine resolves identify/ignore context and returns licenses. */
    V2,
    /** {@code POST /v3/wfp/scan} plus license and copyright lookups; BOM rules applied client-side. */
    V3;

    /** Host of the free OSS knowledge base, which serves v2 only. */
    public static final String OSSKB_HOST = "api.osskb.org";

    /** Domain of the hosted SCANOSS API, which serves v3. */
    public static final String SCANOSS_DOMAIN = "scanoss.com";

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
        if (apiKey == null || apiKey.isBlank()) {
            return V2;
        }
        return url == null || url.isBlank() || isScanossHosted(url) ? V3 : V2;
    }

    /**
     * Whether a URL points at the hosted SCANOSS API ({@code scanoss.com} or a subdomain of it).
     *
     * @param url API URL
     * @return {@code true} for a {@code scanoss.com} host
     */
    static boolean isScanossHosted(String url) {
        String host;
        try {
            host = java.net.URI.create(url.trim()).getHost();
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (host == null) {
            return false;
        }
        host = host.toLowerCase(java.util.Locale.ROOT);
        return host.equals(SCANOSS_DOMAIN) || host.endsWith("." + SCANOSS_DOMAIN);
    }
}
