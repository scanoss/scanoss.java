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

import okhttp3.OkHttpClient;
import okhttp3.tls.Certificates;
import okhttp3.tls.HandshakeCertificates;

import java.net.Proxy;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * Builds the okhttp clients the v2 and v3 API classes share: call timeout, optional custom
 * certificate and proxy, and the {@link NoticeInterceptor}.
 */
final class HttpClients {
    private HttpClients() {
    }

    /**
     * Build a client, or add the notice interceptor to the one given.
     *
     * @param existing      caller-provided client, or {@code null} to build one
     * @param timeout       overall call timeout
     * @param customCert    PEM certificate to trust (hostname verification off), or {@code null}
     * @param proxy         proxy, or {@code null}
     * @param noticeHandler SCANOSS-Notice handler, or {@code null} to log notices
     * @return client
     */
    static OkHttpClient build(OkHttpClient existing, Duration timeout, String customCert, Proxy proxy,
                              Consumer<String> noticeHandler) {
        OkHttpClient.Builder okBuilder;
        if (existing != null) {
            okBuilder = existing.newBuilder();
        } else {
            okBuilder = new OkHttpClient.Builder();
            okBuilder.callTimeout(timeout);  // Set default timeout
            okBuilder.readTimeout(Duration.ZERO);  // No read timeout; overall request is bounded by callTimeout
            // Build the HTTP client with a custom certificate (ignoring hostname verification)
            if (customCert != null && !customCert.isEmpty()) {
                HandshakeCertificates certificates = new HandshakeCertificates.Builder()
                        .addTrustedCertificate(Certificates.decodeCertificatePem(customCert))
                        .build();
                okBuilder.hostnameVerifier((hostname, session) -> true);
                okBuilder.sslSocketFactory(certificates.sslSocketFactory(), certificates.trustManager());
            }
            if (proxy != null) {
                okBuilder.proxy(proxy);
            }
        }
        okBuilder.addInterceptor(new NoticeInterceptor(noticeHandler));
        return okBuilder.build();
    }
}
