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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.scanoss.api.types.model.BatchRequest;
import com.scanoss.api.types.model.ComponentsLicenseResponse;
import com.scanoss.api.types.model.CopyrightEvidenceResponse;
import com.scanoss.api.types.model.LicenseEvidenceResponse;
import com.scanoss.api.types.model.Request;
import com.scanoss.api.types.model.ScanEnvelope;
import com.scanoss.exceptions.ScanApiException;
import com.scanoss.settings.FileSnippet;
import com.scanoss.settings.ScanossSettings;
import com.scanoss.utils.JsonUtils;
import com.scanoss.utils.PackageDetails;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import static com.scanoss.ScanossConstants.DEFAULT_HTTP_RETRY_LIMIT;
import static com.scanoss.ScanossConstants.DEFAULT_TIMEOUT;

/**
 * Client for the SCANOSS v3 REST API: the batch WFP scan ({@code /v3/wfp/scan}) and the
 * per-component lookups a scan result is decorated with (declared licenses, license and
 * copyright evidence).
 * <p>
 * The scan follows the chunked async mode the other v3 clients use: a client-generated UUIDv7
 * session id, the WFP cut into blocks at file-record boundaries and uploaded concurrently with
 * {@code X-Scan-Id} and {@code Content-Range}, then the session is polled until it completes.
 * Responses are the generated models of {@code com.scanoss:scanoss-api-types}.
 * </p>
 */
@Getter
@Builder
@Slf4j
public class ScanApiV3 {
    /** Default v3 API base URL. */
    public static final String DEFAULT_BASE_URL = "https://api.scanoss.com";
    static final String SCAN_PATH = "v3/wfp/scan";
    static final String LICENSES_PATH = "v3/licenses";
    static final String LICENSE_EVIDENCE_PATH = "v3/license/evidence";
    static final String COPYRIGHT_EVIDENCE_PATH = "v3/copyright/evidence";
    static final long DEFAULT_CHUNK_BYTES = 1024L * 1024L; // 1 MiB per upload block
    static final String WFP_FILE_TAG = "file=";

    private static final MediaType OCTET = MediaType.parse("application/octet-stream");
    private static final MediaType JSON = MediaType.parse("application/json");
    private static final SecureRandom RANDOM = new SecureRandom();

    @Builder.Default
    private Duration timeout = Duration.ofSeconds(DEFAULT_TIMEOUT); // per HTTP call
    @Builder.Default
    private Integer retryLimit = DEFAULT_HTTP_RETRY_LIMIT; // retries of a call that timed out or was throttled
    private String baseUrl; // e.g. https://api.scanoss.com (no path)
    private String apiKey;
    private String customCert;
    private Proxy proxy;
    private OkHttpClient okHttpClient;
    private Map<String, String> headers;
    private ScanossSettings settings; // file_snippet settings are sent as the scanoss-settings header
    private String maxComponents; // max_components query value ("5", "all"); null = server default
    @Builder.Default
    private long chunkBytes = DEFAULT_CHUNK_BYTES;
    @Builder.Default
    private int chunkFiles = 0; // most file records per block; 0 = no file limit
    @Builder.Default
    private int workers = 5; // concurrent block uploads / lookups
    @Builder.Default
    private Duration pollInterval = Duration.ofSeconds(2);
    @Builder.Default
    private Duration maxWait = Duration.ofHours(2); // give up polling a scan after this long
    @Builder.Default
    private int lookupBatchSize = 50; // components per /v3/licenses request
    @Builder.Default
    private int evidenceBatchSize = 10; // components per evidence request (answers are per file, large)
    private Consumer<String> noticeHandler;

    @SuppressWarnings("unused")
    private ScanApiV3(Duration timeout, Integer retryLimit, String baseUrl, String apiKey, String customCert,
                      Proxy proxy, OkHttpClient okHttpClient, Map<String, String> headers,
                      ScanossSettings settings, String maxComponents, long chunkBytes, int chunkFiles,
                      int workers, Duration pollInterval, Duration maxWait, int lookupBatchSize,
                      int evidenceBatchSize, Consumer<String> noticeHandler) {
        this.timeout = timeout;
        this.retryLimit = retryLimit;
        this.baseUrl = stripTrailingSlash(baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl);
        this.apiKey = resolveApiKey(apiKey);
        this.customCert = customCert;
        this.proxy = proxy;
        this.settings = settings;
        this.maxComponents = maxComponents;
        this.chunkBytes = chunkBytes;
        this.chunkFiles = chunkFiles;
        this.workers = Math.max(1, workers);
        this.pollInterval = pollInterval;
        this.maxWait = maxWait;
        this.lookupBatchSize = Math.max(1, lookupBatchSize);
        this.evidenceBatchSize = Math.max(1, evidenceBatchSize);
        this.noticeHandler = noticeHandler;
        this.okHttpClient = HttpClients.build(okHttpClient, timeout, customCert, proxy, noticeHandler);
        this.headers = new HashMap<>(Objects.requireNonNullElseGet(headers, HashMap::new));
        if (!this.headers.containsKey("user-agent")) {
            String version = PackageDetails.getVersion();
            this.headers.put("user-agent", String.format("scanoss-java/%s",
                    version == null || version.isEmpty() ? "0.0.0" : version));
        }
        if (!this.headers.containsKey("x-api-key") && this.apiKey != null && !this.apiKey.isEmpty()) {
            this.headers.put("x-api-key", this.apiKey);
        }
        String scanSettings = scanSettingsHeader(settings);
        if (scanSettings != null) {
            this.headers.put("scanoss-settings", scanSettings);
        }
    }

    // ---------------------------------------------------------------- scan

    /**
     * Scan a WFP: upload it in blocks to a new session and wait for the result.
     *
     * @param wfp fingerprints of one or more files (CRC64-keyed {@code file=} lines)
     * @return the completed envelope, {@code result} populated
     * @throws ScanApiException the upload or the scan failed, or the scan did not finish in time
     */
    public ScanEnvelope scan(String wfp) throws ScanApiException {
        return scan(wfp, maxComponents);
    }

    /**
     * Scan a WFP with a {@code max_components} value of its own (for a second pass that needs
     * more candidates than the configured value).
     *
     * @param wfp           fingerprints of one or more files (CRC64-keyed {@code file=} lines)
     * @param maxComponents {@code max_components} query value ({@code "all"}, a number); null = server default
     * @return the completed envelope, {@code result} populated
     * @throws ScanApiException the upload or the scan failed, or the scan did not finish in time
     */
    public ScanEnvelope scan(String wfp, String maxComponents) throws ScanApiException {
        if (wfp == null || wfp.isBlank()) {
            throw new ScanApiException("No WFP specified. Cannot scan.");
        }
        byte[] data = wfp.getBytes(StandardCharsets.UTF_8);
        String scanId = newScanId();
        List<long[]> blocks = wfpBlocks(data, chunkBytes, chunkFiles);
        log.debug("v3 scan {}: uploading {} bytes in {} block(s)", scanId, data.length, blocks.size());
        uploadBlocks(scanId, data, blocks, maxComponents);
        return waitFor(scanId);
    }

    /**
     * One status poll of a scan session.
     *
     * @param scanId session id
     * @return the session's envelope
     * @throws ScanApiException the poll failed
     */
    public ScanEnvelope status(String scanId) throws ScanApiException {
        String body = call("GET", SCAN_PATH + "/" + scanId, null, null, Map.of());
        try {
            return ScanEnvelope.fromJson(body);
        } catch (IOException | RuntimeException e) {
            throw new ScanApiException("Unreadable scan status for " + scanId, e);
        }
    }

    private void uploadBlocks(String scanId, byte[] data, List<long[]> blocks, String mc) throws ScanApiException {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(workers, blocks.size()));
        try {
            List<Future<Void>> futures = new ArrayList<>(blocks.size());
            for (long[] block : blocks) {
                futures.add(pool.submit(() -> {
                    uploadBlock(scanId, data, block[0], block[1], mc);
                    return null;
                }));
            }
            for (Future<Void> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    futures.forEach(other -> other.cancel(true));
                    Throwable cause = e.getCause();
                    if (cause instanceof ScanApiException) {
                        throw (ScanApiException) cause;
                    }
                    throw new ScanApiException("Uploading scan " + scanId + " failed", cause);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ScanApiException("Interrupted uploading scan " + scanId, e);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Upload one block. A server that refuses it for holding more files than its per-request
     * limit (413 naming {@code max_files} or {@code burst_capacity}) gets it again in pieces of
     * that size, once. The pieces cover the same bytes at the same offsets.
     */
    void uploadBlock(String scanId, byte[] data, long off, long end, String mc) throws ScanApiException {
        try {
            uploadRange(scanId, data, off, end, mc);
        } catch (HttpStatusException e) {
            int limit = e.getCode() == 413 ? serverFileLimit(e.getBody()) : 0;
            if (limit <= 0) {
                throw e;
            }
            byte[] slice = java.util.Arrays.copyOfRange(data, (int) off, (int) end + 1);
            List<long[]> pieces = wfpBlocks(slice, slice.length, limit);
            if (pieces.size() < 2) {
                throw new ScanApiException("Server refused a block already within its " + limit + "-file limit", e);
            }
            log.debug("v3 scan {}: block over the server's {}-file limit, re-split into {}", scanId, limit, pieces.size());
            for (long[] p : pieces) {
                uploadRange(scanId, data, off + p[0], off + p[1], mc);
            }
        }
    }

    private void uploadRange(String scanId, byte[] data, long off, long end, String mc) throws ScanApiException {
        Map<String, String> extra = new HashMap<>();
        extra.put("X-Scan-Id", scanId);
        extra.put("Content-Range", String.format("bytes %d-%d/%d", off, end, data.length));
        RequestBody body = RequestBody.create(data, OCTET, (int) off, (int) (end - off + 1));
        try {
            call("POST", SCAN_PATH, scanQuery(mc), body, extra);
        } catch (HttpStatusException e) {
            // 409: the server already holds this range (a retry whose first attempt landed).
            // The ranges sent are deterministic and never overlap, so it means nothing else.
            if (e.getCode() != 409) {
                throw e;
            }
            log.debug("v3 scan {}: range {}-{} already accepted", scanId, off, end);
        }
    }

    private static Map<String, String> scanQuery(String mc) {
        return mc == null || mc.isBlank() ? null : Map.of("max_components", mc);
    }

    private ScanEnvelope waitFor(String scanId) throws ScanApiException {
        long deadline = System.nanoTime() + maxWait.toNanos();
        long interval = Math.max(1L, pollInterval.toMillis());
        sleep(Math.min(1000L, interval));
        while (true) {
            ScanEnvelope env = status(scanId);
            ScanEnvelope.StatusEnum state = env.getStatus();
            if (state == ScanEnvelope.StatusEnum.COMPLETED) {
                return env;
            }
            if (state == ScanEnvelope.StatusEnum.FAILED) {
                throw new ScanApiException(String.format("Scan %s failed (phase %s): %s", scanId, env.getPhase(),
                        NoticeInterceptor.sanitize(env.getError())));
            }
            if (state == ScanEnvelope.StatusEnum.EXPIRED) {
                throw new ScanApiException("Scan " + scanId + " expired before it completed");
            }
            // uploading/queued/scanning, or a state this client predates: keep polling.
            if (System.nanoTime() > deadline) {
                throw new ScanApiException(String.format("Scan %s did not complete within %s (last state %s)",
                        scanId, maxWait, state));
            }
            sleep(interval);
        }
    }

    // ------------------------------------------------------------- lookups

    /**
     * Declared licenses of components ({@code POST /v3/licenses}), in batches.
     *
     * @param components purl + requirement (version) of each component
     * @return the merged answer of every batch
     * @throws ScanApiException a batch failed
     */
    public ComponentsLicenseResponse licenses(List<Request> components) throws ScanApiException {
        ComponentsLicenseResponse merged = new ComponentsLicenseResponse().components(new ArrayList<>());
        for (String body : lookup(LICENSES_PATH, components, lookupBatchSize)) {
            try {
                ComponentsLicenseResponse r = ComponentsLicenseResponse.fromJson(body);
                if (r.getComponents() != null) {
                    merged.getComponents().addAll(r.getComponents());
                }
            } catch (IOException | RuntimeException e) {
                throw new ScanApiException("Unreadable licenses response", e);
            }
        }
        return merged;
    }

    /**
     * Per-file license evidence of components ({@code POST /v3/license/evidence}), in batches.
     *
     * @param components purl + requirement (version) of each component
     * @return the merged answer of every batch
     * @throws ScanApiException a batch failed
     */
    public LicenseEvidenceResponse licenseEvidence(List<Request> components) throws ScanApiException {
        LicenseEvidenceResponse merged = new LicenseEvidenceResponse().components(new ArrayList<>());
        for (String body : lookup(LICENSE_EVIDENCE_PATH, components, evidenceBatchSize)) {
            try {
                LicenseEvidenceResponse r = LicenseEvidenceResponse.fromJson(body);
                if (r.getComponents() != null) {
                    merged.getComponents().addAll(r.getComponents());
                }
            } catch (IOException | RuntimeException e) {
                throw new ScanApiException("Unreadable license evidence response", e);
            }
        }
        return merged;
    }

    /**
     * Per-file copyright evidence of components ({@code POST /v3/copyright/evidence}), in batches.
     *
     * @param components purl + requirement (version) of each component
     * @return the merged answer of every batch
     * @throws ScanApiException a batch failed
     */
    public CopyrightEvidenceResponse copyrightEvidence(List<Request> components) throws ScanApiException {
        CopyrightEvidenceResponse merged = new CopyrightEvidenceResponse().components(new ArrayList<>());
        for (String body : lookup(COPYRIGHT_EVIDENCE_PATH, components, evidenceBatchSize)) {
            try {
                CopyrightEvidenceResponse r = CopyrightEvidenceResponse.fromJson(body);
                if (r.getComponents() != null) {
                    merged.getComponents().addAll(r.getComponents());
                }
            } catch (IOException | RuntimeException e) {
                throw new ScanApiException("Unreadable copyright evidence response", e);
            }
        }
        return merged;
    }

    /** POST the components to path in batches of size, concurrently; bodies in batch order. */
    private List<String> lookup(String path, List<Request> components, int size) throws ScanApiException {
        List<String> bodies = new ArrayList<>();
        if (components == null || components.isEmpty()) {
            return bodies;
        }
        List<List<Request>> batches = new ArrayList<>();
        for (int i = 0; i < components.size(); i += size) {
            batches.add(components.subList(i, Math.min(components.size(), i + size)));
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(workers, batches.size()));
        try {
            List<Future<String>> futures = new ArrayList<>(batches.size());
            for (List<Request> batch : batches) {
                String json = new BatchRequest().components(new ArrayList<>(batch)).toJson();
                futures.add(pool.submit(() -> call("POST", path, null, RequestBody.create(json, JSON), Map.of())));
            }
            for (Future<String> f : futures) {
                bodies.add(f.get());
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ScanApiException) {
                throw (ScanApiException) cause;
            }
            throw new ScanApiException("Lookup " + path + " failed", cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ScanApiException("Interrupted during lookup " + path, e);
        } finally {
            pool.shutdownNow();
        }
        return bodies;
    }

    // ---------------------------------------------------------------- http

    /**
     * One API call, retried on a timeout and on 429/502/503/504 up to {@link #retryLimit} times.
     *
     * @return response body
     * @throws HttpStatusException any other non-2xx answer (or the last throttled one)
     */
    String call(String method, String path, Map<String, String> query, RequestBody body,
                Map<String, String> extraHeaders) throws ScanApiException {
        HttpUrl parsed = HttpUrl.parse(baseUrl + "/" + path);
        if (parsed == null) {
            throw new ScanApiException("Invalid SCANOSS API URL: " + baseUrl + "/" + path);
        }
        HttpUrl.Builder url = parsed.newBuilder();
        if (query != null) {
            query.forEach(url::addQueryParameter);
        }
        okhttp3.Request.Builder rb = new okhttp3.Request.Builder().url(url.build()).method(method, body);
        headers.forEach(rb::header);
        extraHeaders.forEach(rb::header);
        rb.header("Accept", "application/json");
        rb.header("x-request-id", UUID.randomUUID().toString());
        okhttp3.Request request = rb.build();

        ScanApiException last = null;
        for (int attempt = 0; attempt <= retryLimit; attempt++) {
            if (attempt > 0) {
                sleep(Math.min(10_000L, 1000L << Math.min(attempt, 4)));
            }
            try (Response response = okHttpClient.newCall(request).execute()) {
                ResponseBody rbody = response.body();
                String text = rbody == null ? "" : rbody.string();
                if (response.isSuccessful()) {
                    return text;
                }
                HttpStatusException err = new HttpStatusException(response.code(), text,
                        String.format("SCANOSS API %s %s answered %d: %s", method, url.build().encodedPath(),
                                response.code(), NoticeInterceptor.sanitize(abbreviate(text))));
                if (!retryable(response.code())) {
                    throw err;
                }
                last = err;
            } catch (InterruptedIOException e) {
                last = new ScanApiException("SCANOSS API request timed out: " + method + " " + path, e);
            } catch (IOException e) {
                throw new ScanApiException("Problem calling SCANOSS API: " + method + " " + path, e);
            }
            log.debug("Retrying {} {} ({}/{}): {}", method, path, attempt + 1, retryLimit, last.getMessage());
        }
        throw last;
    }

    private static boolean retryable(int code) {
        return code == 429 || code == 502 || code == 503 || code == 504;
    }

    // ------------------------------------------------------------- helpers

    /**
     * Plan the upload blocks of a WFP: inclusive [off, end] byte ranges that tile it, cut only
     * where a file record ({@code file=} line) starts, each with at most maxFiles records and
     * maxBytes bytes. A record larger than maxBytes is cut by bytes alone. Non-positive limits
     * set none. Same plan as scanoss.go, so a server sees the same blocks from either client.
     *
     * @param data     WFP bytes
     * @param maxBytes most bytes per block
     * @param maxFiles most file records per block
     * @return block ranges
     */
    static List<long[]> wfpBlocks(byte[] data, long maxBytes, int maxFiles) {
        List<long[]> blocks = new ArrayList<>();
        long size = data.length;
        if (size == 0) {
            return blocks;
        }
        if (maxBytes <= 0) {
            maxBytes = size;
        }
        List<Long> bounds = new ArrayList<>();
        byte[] tag = WFP_FILE_TAG.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < data.length; i++) {
            if ((i == 0 || data[i - 1] == '\n') && startsWith(data, i, tag)) {
                bounds.add((long) i);
            }
        }
        boolean prefix = bounds.isEmpty() || bounds.get(0) > 0;
        if (prefix) {
            bounds.add(0, 0L);
        }
        bounds.add(size);
        long cur = 0;
        int files = 0;
        for (int i = 0; i < bounds.size() - 1; i++) {
            long start = bounds.get(i);
            long end = bounds.get(i + 1);
            if (start > cur && ((maxFiles > 0 && files >= maxFiles) || end - cur > maxBytes)) {
                blocks.add(new long[]{cur, start - 1});
                cur = start;
                files = 0;
            }
            if (end - cur > maxBytes) {
                for (long off = 0; off < end - start; off += maxBytes) {
                    blocks.add(new long[]{start + off, start + Math.min(end - start, off + maxBytes) - 1});
                }
                cur = end;
                files = 0;
                continue;
            }
            if (i > 0 || !prefix) {
                files++;
            }
        }
        if (cur < size) {
            blocks.add(new long[]{cur, size - 1});
        }
        return blocks;
    }

    private static boolean startsWith(byte[] data, int at, byte[] tag) {
        if (at + tag.length > data.length) {
            return false;
        }
        for (int k = 0; k < tag.length; k++) {
            if (data[at + k] != tag[k]) {
                return false;
            }
        }
        return true;
    }

    /** The per-request file limit a 413 names ({@code max_files}, else {@code burst_capacity}). */
    static int serverFileLimit(String body) {
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("max_files") && o.get("max_files").getAsInt() > 0) {
                return o.get("max_files").getAsInt();
            }
            if (o.has("burst_capacity")) {
                return Math.max(0, o.get("burst_capacity").getAsInt());
            }
        } catch (RuntimeException e) {
            // not a JSON body naming a limit
        }
        return 0;
    }

    /**
     * A canonical lower-case UUIDv7 (48-bit millisecond timestamp, version 7, RFC 4122 variant),
     * the session id the v3 scan expects on every block.
     *
     * @return session id
     */
    static String newScanId() {
        long ms = System.currentTimeMillis();
        byte[] r = new byte[10];
        RANDOM.nextBytes(r);
        long msb = (ms << 16) | 0x7000L | (((r[0] & 0x0FL) << 8) | (r[1] & 0xFFL));
        long lsb = 0;
        for (int i = 2; i < 10; i++) {
            lsb = (lsb << 8) | (r[i] & 0xFFL);
        }
        lsb = (lsb & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb).toString();
    }

    private static String scanSettingsHeader(ScanossSettings settings) {
        if (settings == null || settings.getSettings() == null || settings.getSettings().getFileSnippet() == null) {
            return null;
        }
        FileSnippet fs = settings.getSettings().getFileSnippet();
        Map<String, Object> m = new LinkedHashMap<>();
        if (fs.isMinSnippetHitsSet()) {
            m.put("min_snippet_hits", fs.getMinSnippetHits());
        }
        if (fs.isMinSnippetLinesSet()) {
            m.put("min_snippet_lines", fs.getMinSnippetLines());
        }
        if (fs.isHonourFileExtsSet()) {
            m.put("honour_file_exts", fs.getHonourFileExts());
        }
        if (fs.isRankingEnabledSet()) {
            m.put("ranking_enabled", fs.getRankingEnabled());
        }
        if (fs.isRankingThresholdSet()) {
            m.put("ranking_threshold", fs.getRankingThreshold());
        }
        if (m.isEmpty()) {
            return null;
        }
        return Base64.getEncoder().encodeToString(JsonUtils.toJson(m).getBytes(StandardCharsets.UTF_8));
    }

    private static String resolveApiKey(String apiKey) {
        if (apiKey != null && !apiKey.isBlank()) {
            return apiKey;
        }
        try {
            String env = System.getenv("SCANOSS_API_KEY");
            if (env != null && !env.isBlank()) {
                return env;
            }
        } catch (RuntimeException e) {
            log.warn("Unable to read SCANOSS_API_KEY from environment: {}", e.getMessage());
        }
        return apiKey;
    }

    private static String stripTrailingSlash(String url) {
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private static String abbreviate(String text) {
        return text == null || text.length() <= 300 ? text : text.substring(0, 300) + "…";
    }

    private static void sleep(long millis) throws ScanApiException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ScanApiException("Interrupted while waiting on the SCANOSS API", e);
        }
    }

    /** A non-2xx answer, with its status and body. */
    @Getter
    static class HttpStatusException extends ScanApiException {
        private final int code;
        private final String body;

        HttpStatusException(int code, String body, String message) {
            super(message);
            this.code = code;
            this.body = body;
        }
    }
}
